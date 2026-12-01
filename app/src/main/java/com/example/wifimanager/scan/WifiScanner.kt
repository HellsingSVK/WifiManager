package com.example.wifimanager.scan

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import android.os.Build
import com.example.wifimanager.analysis.ApInfo
import com.example.wifimanager.model.ConnectedWifi
import com.example.wifimanager.model.SecurityLevel
import com.example.wifimanager.model.WifiNet

class WifiScanner(context: Context) {
    private val app = context.applicationContext
    private val wm = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var receiver: BroadcastReceiver? = null

    fun isWifiEnabled() = wm.isWifiEnabled

    /** Spustí skenovanie; výsledok sa doručí cez [onResult] (aj opakovane). */
    @SuppressLint("MissingPermission")
    fun start(onResult: (List<WifiNet>) -> Unit) {
        stop()
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) = onResult(read())
        }
        ContextCompat.registerReceiver(
            app, r, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiver = r
        onResult(read()) // posledné známe výsledky hneď
        @Suppress("DEPRECATION")
        runCatching { wm.startScan() }
    }

    fun stop() {
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
    }

    @SuppressLint("MissingPermission")
    private fun read(): List<WifiNet> = try {
        wm.scanResults
            .map { it.toNet() }
            .groupBy { it.ssid + it.securityLabel }          // zlúči opakované AP
            .map { (_, v) -> v.maxBy { it.signalDbm } }
            .sortedByDescending { it.signalDbm }
    } catch (e: SecurityException) {
        emptyList()
    }

    @Suppress("DEPRECATION")
    private fun ScanResult.toNet(): WifiNet {
        val name = SSID.ifBlank { "(skrytá sieť)" }
        val (label, level) = classify(capabilities)
        return WifiNet(
            ssid = name,
            bssid = BSSID ?: "",
            signalDbm = this.level,
            frequencyMhz = frequency,
            securityLabel = label,
            securityLevel = level,
            isHotspot = looksLikeHotspot(name),
            capabilities = capabilities
        )
    }

    /** Surové záznamy všetkých BSSID (pre pasívnu analýzu detailu siete). */
    @SuppressLint("MissingPermission")
    fun readRaw(): List<ApInfo> = try {
        wm.scanResults.map { it.toAp() }
    } catch (e: SecurityException) { emptyList() }

    @Suppress("DEPRECATION")
    private fun ScanResult.toAp(): ApInfo {
        val w = if (Build.VERSION.SDK_INT >= 23) channelWidth else 0
        val width = when (w) { 1 -> 40; 2 -> 80; 3, 4 -> 160; 5 -> 320; else -> 20 }
        val c0 = if (Build.VERSION.SDK_INT >= 23) centerFreq0 else 0
        val std = if (Build.VERSION.SDK_INT >= 30) wifiStandard else 0
        return ApInfo(
            ssid = SSID.ifBlank { "(skrytá sieť)" }, bssid = BSSID ?: "", level = level, freq = frequency,
            centerFreq = if (width > 20 && c0 > 0) c0 else frequency, widthMhz = width,
            wifiStandard = std, capabilities = capabilities, timestampUs = timestamp
        )
    }

    /** Požiada Android o nový sken (systém môže požiadavku obmedziť). */
    @Suppress("DEPRECATION")
    fun requestScan() { runCatching { wm.startScan() } }

    /** (BSSID, RSSI) práve pripojenej siete – živé meranie. */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun connectedSample(): Pair<String, Int>? = try {
        val i = wm.connectionInfo
        val b = i?.bssid
        if (i == null || b == null || b == "02:00:00:00:00:00") null else b to i.rssi
    } catch (e: SecurityException) { null }

    /** SSID, BSSID, RSSI a frekvencia aktuálneho pripojenia (na sledovanie roamingu). */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun connectedDetail(): com.example.wifimanager.analysis.ConnDetail? = try {
        val i = wm.connectionInfo
        val ssid = i?.ssid?.trim('"')
        val b = i?.bssid
        if (i == null || i.networkId == -1 || ssid.isNullOrBlank() || ssid == "<unknown ssid>" ||
            b.isNullOrBlank() || b == "02:00:00:00:00:00") null
        else com.example.wifimanager.analysis.ConnDetail(ssid, b, i.rssi, i.frequency)
    } catch (e: SecurityException) { null }

    /** Informácie o sieti, ku ktorej je telefón práve pripojený. */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun connected(): ConnectedWifi? = try {
        val i = wm.connectionInfo
        val name = i?.ssid?.trim('"')
        if (i == null || i.networkId == -1 || name.isNullOrBlank() || name == "<unknown ssid>") null
        else {
            val ip = i.ipAddress
            ConnectedWifi(
                name, i.linkSpeed, i.rssi,
                if (ip == 0) "" else "${ip and 0xff}.${ip shr 8 and 0xff}.${ip shr 16 and 0xff}.${ip shr 24 and 0xff}"
            )
        }
    } catch (e: SecurityException) { null }

    companion object {
        /** Určí typ zabezpečenia z reťazca capabilities (napr. "[WPA2-PSK-CCMP][ESS]"). */
        fun classify(cap: String): Pair<String, SecurityLevel> = when {
            cap.contains("SAE") -> "WPA3" to SecurityLevel.SECURE
            cap.contains("EAP") -> "WPA2/3 Enterprise" to SecurityLevel.SECURE
            cap.contains("WPA2") || cap.contains("RSN") -> "WPA2" to SecurityLevel.SECURE
            cap.contains("WEP") -> "WEP" to SecurityLevel.WEAK
            cap.contains("WPA") -> "WPA" to SecurityLevel.WEAK
            cap.contains("OWE") -> "Otvorená (OWE)" to SecurityLevel.OPEN
            else -> "Bez hesla" to SecurityLevel.OPEN
        }

        private val HOTSPOT_HINTS = listOf(
            "iphone", "ipad", "galaxy", "androidap", "android ap", "hotspot", "pixel",
            "redmi", "xiaomi", "huawei", "oneplus", "oppo", "realme", "vivo", "motorola",
            "nokia", "sony xperia", "poco", "honor", "samsung", "mobile ap", "'s phone"
        )

        /** Odhad podľa názvu siete – Android nevie o hotspote nič iné. */
        fun looksLikeHotspot(ssid: String): Boolean {
            val s = ssid.lowercase()
            return HOTSPOT_HINTS.any { s.contains(it) }
        }
    }
}
