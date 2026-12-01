package com.example.wifimanager.scan

import android.net.Network
import com.example.wifimanager.analysis.RiskLevel
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.net.*
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class PortResult(val port: Int, val service: String, val risk: RiskLevel, val note: String)
data class Hop(val ttl: Int, val ip: String?, val rttMs: Double?, val reached: Boolean)

object Toolbox {
    /** Port scanner a WoL sa povoľujú len v lokálnej sieti (aby sa nedal zneužiť na cudzie servery). */
    fun isPrivate(ip: String): Boolean = runCatching {
        if (!ip.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))) return false
        val a = InetAddress.getByName(ip)
        a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress
    }.getOrDefault(false)

    fun parseMac(s: String): ByteArray? {
        val parts = s.trim().split(':', '-')
        if (parts.size != 6) return null
        return runCatching { ByteArray(6) { parts[it].toInt(16).toByte() } }.getOrNull()
    }

    /** Magic packet: 6× 0xFF a 16× MAC; odoslaný broadcastom na UDP porty 9 a 7. */
    suspend fun wake(mac: ByteArray, broadcast: String, network: Network?): Unit = withContext(Dispatchers.IO) {
        val payload = ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * 6) { mac[it % 6] }
        DatagramSocket().use { s ->
            s.broadcast = true
            network?.let { runCatching { it.bindSocket(s) } }
            val targets = listOf(broadcast, "255.255.255.255").distinct()
            for (t in targets) for (port in intArrayOf(9, 7)) {
                runCatching { s.send(DatagramPacket(payload, payload.size, InetAddress.getByName(t), port)) }
            }
        }
    }
}

object PortScanner {
    private val INFO: Map<Int, Triple<String, RiskLevel, String>> = mapOf(
        21 to Triple("FTP", RiskLevel.CRITICAL, "Nešifrované prihlásenie – heslá idú čistým textom."),
        23 to Triple("Telnet", RiskLevel.CRITICAL, "Nešifrovaný vzdialený prístup – vypni ho."),
        25 to Triple("SMTP", RiskLevel.MEDIUM, "Poštový server – zvyčajne nemá byť v domácej sieti."),
        53 to Triple("DNS", RiskLevel.SECURE, "Bežné u routerov."),
        80 to Triple("HTTP", RiskLevel.SECURE, "Webové rozhranie bez šifrovania."),
        110 to Triple("POP3", RiskLevel.MEDIUM, "Nešifrovaná pošta."),
        135 to Triple("RPC", RiskLevel.MEDIUM, "Windows RPC – často cieľ útokov."),
        139 to Triple("NetBIOS", RiskLevel.MEDIUM, "Staré zdieľanie súborov."),
        143 to Triple("IMAP", RiskLevel.MEDIUM, "Nešifrovaná pošta."),
        443 to Triple("HTTPS", RiskLevel.SECURE, "Šifrované webové rozhranie."),
        445 to Triple("SMB", RiskLevel.MEDIUM, "Zdieľanie súborov – cieľ ransomvéru, nepúšťaj von."),
        554 to Triple("RTSP", RiskLevel.MEDIUM, "Video stream kamery – skontroluj heslo."),
        631 to Triple("IPP", RiskLevel.SECURE, "Tlač."),
        1883 to Triple("MQTT", RiskLevel.MEDIUM, "IoT správy bez šifrovania."),
        1900 to Triple("UPnP", RiskLevel.MEDIUM, "UPnP môže otvárať porty na routeri."),
        2049 to Triple("NFS", RiskLevel.MEDIUM, "Sieťový súborový systém."),
        3306 to Triple("MySQL", RiskLevel.MEDIUM, "Databáza by nemala byť v sieti dostupná."),
        3389 to Triple("RDP", RiskLevel.MEDIUM, "Vzdialená plocha Windows – často napádaná."),
        5000 to Triple("UPnP/NAS", RiskLevel.SECURE, "Webové rozhranie NAS / UPnP."),
        5357 to Triple("WSD", RiskLevel.SECURE, "Windows Web Services."),
        5432 to Triple("PostgreSQL", RiskLevel.MEDIUM, "Databáza by nemala byť v sieti dostupná."),
        5900 to Triple("VNC", RiskLevel.MEDIUM, "Vzdialená plocha – slabé zabezpečenie."),
        7547 to Triple("TR-069", RiskLevel.MEDIUM, "Správa routera poskytovateľom."),
        8000 to Triple("HTTP-alt", RiskLevel.SECURE, "Alternatívne webové rozhranie."),
        8008 to Triple("Cast", RiskLevel.SECURE, "Chromecast."),
        8080 to Triple("HTTP-alt", RiskLevel.SECURE, "Alternatívne webové rozhranie."),
        8443 to Triple("HTTPS-alt", RiskLevel.SECURE, "Šifrované alternatívne rozhranie."),
        8554 to Triple("RTSP-alt", RiskLevel.MEDIUM, "Video stream kamery."),
        9100 to Triple("Tlač (JetDirect)", RiskLevel.SECURE, "Tlačiareň."),
        22 to Triple("SSH", RiskLevel.SECURE, "Šifrovaný vzdialený prístup – používaj silné heslo / kľúč."),
        37777 to Triple("Dahua", RiskLevel.MEDIUM, "Služba IP kamery Dahua.")
    )

    val RISKY: List<Int> = INFO.keys.sorted()
    val COMMON_1024: List<Int> = (1..1024).toList()

    fun describe(port: Int): PortResult {
        val t = INFO[port]
        return PortResult(port, t?.first ?: "port $port", t?.second ?: RiskLevel.SECURE, t?.third ?: "Neznáma služba.")
    }

    suspend fun scan(
        ip: String, ports: List<Int>, network: Network?,
        onProgress: (Float) -> Unit, onOpen: (PortResult) -> Unit
    ) = coroutineScope {
        val sem = Semaphore(150)
        val done = AtomicInteger(0)
        ports.map { p ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    val open = try {
                        Socket().use { s ->
                            network?.let { runCatching { it.bindSocket(s) } }
                            s.connect(InetSocketAddress(ip, p), 400)
                        }
                        true
                    } catch (e: Exception) { false }
                    if (open) onOpen(describe(p))
                }
                val d = done.incrementAndGet()
                if (d % 10 == 0 || d == ports.size) onProgress(d / ports.size.toFloat())
            }
        }.awaitAll()
        Unit
    }
}

object Traceroute {
    private val FROM = Regex("[Ff]rom\\s+([0-9a-fA-F:.]+)")
    private val BYTES_FROM = Regex("bytes from\\s+([0-9a-fA-F:.]+)")
    private val TIME = Regex("time[=<]([0-9.]+)\\s*ms")

    /** Traceroute cez systémový `ping -t TTL` (ICMP bez root). Vráti chybu alebo null. */
    suspend fun run(host: String, maxHops: Int = 30, onHop: (Hop) -> Unit): String? = withContext(Dispatchers.IO) {
        for (ttl in 1..maxHops) {
            if (!isActive) break
            val out: String = try {
                val p = ProcessBuilder("/system/bin/ping", "-n", "-c", "1", "-W", "1", "-t", ttl.toString(), host)
                    .redirectErrorStream(true).start()
                if (!p.waitFor(3, TimeUnit.SECONDS)) { p.destroy(); "" }
                else {
                    val t = p.inputStream.bufferedReader().readText()
                    if (p.exitValue() == 127 || t.contains("bad address", true) || t.contains("unknown host", true))
                        return@withContext "Hostiteľ sa nepodarilo preložiť alebo ping nie je podporovaný."
                    t
                }
            } catch (e: Exception) { return@withContext "Traceroute nie je na tomto zariadení dostupný (ping binárka)." }
            val reached = BYTES_FROM.find(out)
            val exceeded = out.contains("exceeded", true) || out.contains("TTL expired", true)
            val rtt = TIME.find(out)?.groupValues?.get(1)?.toDoubleOrNull()
            when {
                reached != null -> { onHop(Hop(ttl, reached.groupValues[1], rtt, true)); return@withContext null }
                exceeded -> onHop(Hop(ttl, FROM.find(out)?.groupValues?.get(1), rtt, false))
                else -> onHop(Hop(ttl, null, null, false))
            }
        }
        null
    }
}

/** WHOIS cez RDAP (https://rdap.org) – presmeruje na správny register, vracia čitateľné riadky. */
object Rdap {
    private fun vcardName(entity: JSONObject): String? {
        val arr = entity.optJSONArray("vcardArray")?.optJSONArray(1) ?: return null
        for (i in 0 until arr.length()) {
            val f = arr.optJSONArray(i) ?: continue
            if (f.optString(0) == "fn") return f.optString(3).ifBlank { null }
        }
        return null
    }

    suspend fun lookup(q: String): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val query = q.trim().removePrefix("http://").removePrefix("https://").substringBefore('/')
        if (query.isEmpty()) throw IllegalArgumentException("Zadaj doménu alebo IP adresu")
        val isIp = query.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) || query.contains(':')
        val url = URL("https://rdap.org/" + (if (isIp) "ip/" else "domain/") + URLEncoder.encode(query, "UTF-8"))
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000; c.instanceFollowRedirects = true
        c.setRequestProperty("Accept", "application/rdap+json, application/json")
        c.setRequestProperty("User-Agent", "WifiManagerApp")
        val j = try {
            if (c.responseCode !in 200..299) throw IllegalStateException("Register vrátil kód ${c.responseCode}")
            JSONObject(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }

        val rows = mutableListOf<Pair<String, String>>()
        fun add(k: String, v: String?) { if (!v.isNullOrBlank()) rows += k to v }
        if (isIp) {
            add("Sieť", j.optString("name")); add("Rozsah", listOf(j.optString("startAddress"), j.optString("endAddress")).filter { it.isNotBlank() }.joinToString(" – "))
            add("Krajina", j.optString("country")); add("Typ", j.optString("type")); add("Handle", j.optString("handle"))
        } else {
            add("Doména", j.optString("ldhName"))
            j.optJSONArray("status")?.let { a -> add("Stav", (0 until a.length()).joinToString(", ") { a.optString(it) }) }
            j.optJSONArray("events")?.let { a ->
                for (i in 0 until a.length()) {
                    val e = a.optJSONObject(i) ?: continue
                    val label = when (e.optString("eventAction")) {
                        "registration" -> "Registrovaná"; "expiration" -> "Expiruje"; "last changed" -> "Zmenená"; else -> null
                    }
                    if (label != null) add(label, e.optString("eventDate").substringBefore('T'))
                }
            }
            j.optJSONArray("nameservers")?.let { a -> add("Menné servery", (0 until a.length()).joinToString(", ") { a.optJSONObject(it)?.optString("ldhName").orEmpty() }) }
        }
        val ents: JSONArray? = j.optJSONArray("entities")
        if (ents != null) for (i in 0 until ents.length()) {
            val e = ents.optJSONObject(i) ?: continue
            val roles = e.optJSONArray("roles")?.let { a -> (0 until a.length()).joinToString("/") { a.optString(it) } } ?: "subjekt"
            add(roles.replaceFirstChar { it.uppercase() }, vcardName(e) ?: e.optString("handle"))
        }
        add("Zdroj", j.optString("port43"))
        rows
    }
}
