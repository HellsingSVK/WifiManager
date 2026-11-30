package com.example.wifimanager.analysis

import com.example.wifimanager.data.OuiDb
import kotlin.math.abs

/** Pasívna analýza siete – pracuje iba so ScanResult dátami (bez hesla, bez pripojenia). */
object NetworkAnalyzer {

    // ---------------------------------------------------------------- zabezpečenie
    class Parsed(
        val label: String, val rank: Int, val risk: RiskLevel, val issues: List<SecurityIssue>
    )

    fun parseSecurity(capabilities: String): Parsed {
        val up = capabilities.uppercase()
        val tokens = Regex("\\[([^\\]]+)\\]").findAll(up).map { it.groupValues[1] }.toList()
        val wpa3 = "SAE" in up
        val wpa2 = tokens.any { it.startsWith("WPA2") || it.startsWith("RSN") }
        val wpa1 = tokens.any { it.startsWith("WPA-") || it == "WPA" }
        val eap = "EAP" in up
        val wep = "WEP" in up
        val owe = "OWE" in up
        val tkip = "TKIP" in up
        val ccmp = "CCMP" in up || "GCMP" in up
        val wps = "WPS" in up
        val open = !wpa3 && !wpa2 && !wpa1 && !eap && !wep && !owe

        val issues = mutableListOf<SecurityIssue>()
        if (open) issues += SecurityIssue(RiskLevel.CRITICAL, "Otvorená sieť – komunikácia nie je šifrovaná, kto je v dosahu, ju môže odpočúvať.")
        if (wep) issues += SecurityIssue(RiskLevel.CRITICAL, "WEP – zastaraná ochrana, prelomí sa za pár minút.")
        if (tkip) issues += SecurityIssue(RiskLevel.MEDIUM, "TKIP – zastaraný šifrovací protokol (odporúča sa AES/CCMP).")
        if (wps) issues += SecurityIssue(RiskLevel.MEDIUM, "WPS je zapnuté – zraniteľné voči PIN útoku (brute-force). Vypni ho v routeri.")
        if (wpa1 && !wpa2 && !wpa3) issues += SecurityIssue(RiskLevel.MEDIUM, "Iba WPA (v1) – zastarané, bez moderného AES.")
        if (owe) issues += SecurityIssue(RiskLevel.MEDIUM, "OWE – prenos je šifrovaný, ale sieť nemá heslo ani overenie zariadení.")
        if (wpa3 && wpa2) issues += SecurityIssue(RiskLevel.SECURE, "Prechodný režim WPA2/WPA3 – staršie zariadenia sa môžu pripojiť cez WPA2.")
        if (wpa3) issues += SecurityIssue(RiskLevel.SECURE, "WPA3 (SAE) – moderné šifrovanie odolné voči slovníkovým útokom.")
        if (wpa2 && ccmp && !tkip) issues += SecurityIssue(RiskLevel.SECURE, "WPA2 s CCMP (AES) – bezpečné pri silnom hesle.")
        if (eap) issues += SecurityIssue(RiskLevel.SECURE, "Enterprise (802.1X) – prihlasovanie individuálnymi účtami.")

        val risk = when {
            issues.any { it.risk == RiskLevel.CRITICAL } -> RiskLevel.CRITICAL
            issues.any { it.risk == RiskLevel.MEDIUM } -> RiskLevel.MEDIUM
            else -> RiskLevel.SECURE
        }
        val label = when {
            open -> "Open"
            wep -> "WEP"
            wpa3 && wpa2 -> "WPA2/WPA3"
            wpa3 -> "WPA3"
            eap -> "WPA2-Enterprise"
            wpa2 -> "WPA2"
            wpa1 -> "WPA"
            owe -> "OWE"
            else -> "Neznáme"
        }
        val rank = when {
            open -> 0
            wep -> 1
            wpa3 && !wpa2 -> 4
            wpa2 || eap -> 3
            else -> 2                       // WPA1 / OWE
        }
        if (issues.isEmpty()) issues += SecurityIssue(RiskLevel.MEDIUM, "Zabezpečenie sa nepodarilo jednoznačne určiť.")
        return Parsed(label, rank, risk, issues)
    }

    // ---------------------------------------------------------------- Evil Twin
    private fun oui(bssid: String): String =
        bssid.replace(":", "").uppercase().take(6).let { s ->
            if (s.length < 6) s else ((s.take(2).toInt(16) and 0x02.inv()).toString(16).padStart(2, '0').uppercase() + s.drop(2))
        }

    fun detectEvilTwin(target: ApInfo, all: List<ApInfo>): EvilTwinWarning? {
        if (target.hidden) return null
        val same = all.filter { it.ssid == target.ssid }
        if (same.size < 2) return null
        val ranked = same.map { it to parseSecurity(it.capabilities).rank }
        val weak = ranked.filter { it.second <= 1 }.map { it.first }          // otvorené / WEP
        val strong = ranked.filter { it.second >= 3 }.map { it.first }        // WPA2+ / WPA3
        if (weak.isEmpty() || strong.isEmpty()) return null
        val targetWeak = weak.any { it.bssid == target.bssid }
        val strongest = strong.maxOf { it.level }
        val legitOui = strong.map { oui(it.bssid) }.toSet()
        val suspects = if (targetWeak) listOf(target) else weak
        return EvilTwinWarning(
            targetIsSuspect = targetWeak,
            suspectBssids = suspects.map { it.bssid },
            legitBssids = strong.map { it.bssid },
            strongSignal = suspects.any { it.level >= strongest - 5 },
            ouiMismatch = suspects.any { oui(it.bssid) !in legitOui }
        )
    }

    // ---------------------------------------------------------------- kanály
    fun channelNumber(freq: Int): Int = when {
        freq in 2412..2472 -> (freq - 2412) / 5 + 1
        freq == 2484 -> 14
        freq in 5000..5895 -> (freq - 5000) / 5
        freq >= 5955 -> (freq - 5950) / 5
        else -> 0
    }

    fun band(freq: Int) = when {
        freq < 3000 -> "2.4 GHz"
        freq < 5925 -> "5 GHz"
        else -> "6 GHz"
    }

    private fun overlaps(a: ApInfo, centerA: Int, widthA: Int, b: ApInfo): Boolean =
        abs(centerA - b.centerFreq) < (widthA + b.widthMhz) / 2.0

    fun channelLoad(target: ApInfo, all: List<ApInfo>): ChannelLoad {
        val others = all.filter { it.bssid != target.bssid }
        val same = others.filter { it.freq == target.freq }
        val overlapping = others.filter { it.freq != target.freq && overlaps(target, target.centerFreq, target.widthMhz, it) }
        val total = same.size + overlapping.size
        val level = when {
            total <= 2 -> LoadLevel.LOW
            total <= 5 -> LoadLevel.MEDIUM
            else -> LoadLevel.HIGH
        }
        var suggestion: String? = null
        if (target.freq < 3000 && total >= 3) {
            val candidates = listOf(1 to 2412, 6 to 2437, 11 to 2462).map { (ch, f) ->
                val pseudo = target.copy(freq = f, centerFreq = f, widthMhz = 20)
                ch to others.count { it.freq == f || overlaps(pseudo, f, 20, it) }
            }
            val best = candidates.minByOrNull { it.second }
            if (best != null && best.first != channelNumber(target.freq) && best.second + 2 <= total) {
                suggestion = "V routeri skús kanál ${best.first} (okolo ${best.second} AP namiesto $total)."
            }
        }
        return ChannelLoad(channelNumber(target.freq), same.size, overlapping.size, level, suggestion)
    }

    fun wifiStandardLabel(std: Int, freq: Int, widthMhz: Int): String = when (std) {
        8 -> "Wi-Fi 7 (802.11be)"
        6 -> if (freq >= 5925) "Wi-Fi 6E (802.11ax)" else "Wi-Fi 6 (802.11ax)"
        5 -> "Wi-Fi 5 (802.11ac)"
        4 -> "Wi-Fi 4 (802.11n)"
        7 -> "802.11ad (60 GHz)"
        1 -> "Staršie (802.11a/b/g)"
        else -> when {
            widthMhz >= 80 -> "Wi-Fi 5 alebo novší (odhad)"
            widthMhz == 40 -> "Wi-Fi 4 alebo novší (odhad)"
            else -> "Nezistené (vyžaduje Android 11+)"
        }
    }

    // ---------------------------------------------------------------- mesh
    private fun nodeKey(bssid: String): String =
        oui(bssid) + bssid.replace(":", "").uppercase().drop(6).dropLast(2)

    fun detectMesh(target: ApInfo, all: List<ApInfo>): MeshInfo? {
        if (target.hidden) return null
        val peers = all.filter { it.ssid == target.ssid && oui(it.bssid) == oui(target.bssid) }
        val nodes = peers.map { nodeKey(it.bssid) }.distinct().size
        return if (nodes >= 2) MeshInfo(nodes, peers.size) else null
    }

    // ---------------------------------------------------------------- celkový report
    fun analyze(target: ApInfo, all: List<ApInfo>): NetworkSecurityReport {
        val sec = parseSecurity(target.capabilities)
        return NetworkSecurityReport(
            ssid = target.ssid,
            bssid = target.bssid,
            signalDbm = target.level,
            band = band(target.freq),
            risk = sec.risk,
            securityLabel = sec.label,
            issues = sec.issues,
            evilTwin = detectEvilTwin(target, all),
            channel = channelLoad(target, all),
            channelWidthMhz = target.widthMhz,
            wifiStandard = wifiStandardLabel(target.wifiStandard, target.freq, target.widthMhz),
            vendor = OuiDb.vendor(target.bssid, true),
            mesh = detectMesh(target, all),
            bssidCountForSsid = all.count { it.ssid == target.ssid }
        )
    }

    /** Rozptyl RSSI za posledných 30 s (dBm), alebo null ak je meraní málo. */
    fun spread30s(samples: List<RssiSample>, nowMs: Long): Int? {
        val recent = samples.filter { it.timeMs >= nowMs - 30_000 }
        if (recent.size < 3) return null
        return recent.maxOf { it.dbm } - recent.minOf { it.dbm }
    }
}
