package com.example.wifimanager.scan

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.*
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

// ----------------------------------------------------------------- DNS lookup cez DoH
data class DnsAnswer(val name: String, val type: String, val ttl: Int, val data: String)

object DnsLookup {
    private val TYPES = mapOf(1 to "A", 2 to "NS", 5 to "CNAME", 6 to "SOA", 15 to "MX", 16 to "TXT", 28 to "AAAA")
    private val STATUS = mapOf(0 to "OK", 1 to "Chybný dotaz", 2 to "Server zlyhal", 3 to "Doména neexistuje (NXDOMAIN)", 5 to "Odmietnuté")

    suspend fun query(name: String, type: String): Pair<String, List<DnsAnswer>> = withContext(Dispatchers.IO) {
        val u = URL("https://cloudflare-dns.com/dns-query?name=${URLEncoder.encode(name.trim(), "UTF-8")}&type=$type")
        val c = u.openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 6000
        c.setRequestProperty("accept", "application/dns-json")
        try {
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val arr = j.optJSONArray("Answer")
            val list = (0 until (arr?.length() ?: 0)).map {
                val a = arr!!.getJSONObject(it)
                DnsAnswer(a.optString("name"), TYPES[a.optInt("type")] ?: "${a.optInt("type")}", a.optInt("TTL"), a.optString("data"))
            }
            (STATUS[j.optInt("Status")] ?: "Kód ${j.optInt("Status")}") to list
        } finally { c.disconnect() }
    }
}

// ----------------------------------------------------------------- kalkulačka podsiete
data class SubnetInfo(
    val ip: String, val cidr: Int, val mask: String, val wildcard: String, val network: String,
    val broadcast: String, val first: String, val last: String, val hosts: Long, val kind: String
)

object SubnetCalc {
    private fun toInt(ip: String): Long? {
        val p = ip.trim().split('.')
        if (p.size != 4) return null
        val n = p.map { it.toLongOrNull() ?: return null }
        if (n.any { it !in 0..255 }) return null
        return (n[0] shl 24) or (n[1] shl 16) or (n[2] shl 8) or n[3]
    }
    private fun str(v: Long) = "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"

    fun calc(input: String): SubnetInfo? {
        val t = input.trim().replace(Regex("\\s+"), " ")
        val ipStr: String; var cidr = 24
        when {
            t.contains('/') -> { ipStr = t.substringBefore('/'); cidr = t.substringAfter('/').toIntOrNull() ?: return null }
            t.contains(' ') -> {
                ipStr = t.substringBefore(' ')
                val m = toInt(t.substringAfter(' ')) ?: return null
                cidr = java.lang.Long.bitCount(m)
                if (m != ((0xFFFFFFFFL shl (32 - cidr)) and 0xFFFFFFFFL)) return null
            }
            else -> ipStr = t
        }
        if (cidr !in 0..32) return null
        val ip = toInt(ipStr) ?: return null
        val mask = if (cidr == 0) 0L else (0xFFFFFFFFL shl (32 - cidr)) and 0xFFFFFFFFL
        val net = ip and mask
        val bc = net or (mask.inv() and 0xFFFFFFFFL)
        val hosts = when (cidr) { 32 -> 1L; 31 -> 2L; else -> (1L shl (32 - cidr)) - 2 }
        val (first, last) = when (cidr) { 32 -> net to net; 31 -> net to bc; else -> (net + 1) to (bc - 1) }
        val a = (ip shr 24).toInt()
        val b = ((ip shr 16) and 255).toInt()
        val kind = when {
            a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) -> "Privátna (RFC 1918)"
            a == 127 -> "Loopback"
            a == 169 && b == 254 -> "Link-local (APIPA)"
            a == 100 && b in 64..127 -> "CGNAT (zdieľaná adresa poskytovateľa)"
            a in 224..239 -> "Multicast"
            else -> "Verejná"
        }
        return SubnetInfo(str(ip), cidr, str(mask), str(mask.inv() and 0xFFFFFFFFL), str(net), str(bc), str(first), str(last), hosts, kind)
    }
}

// ----------------------------------------------------------------- kontrola webu: TLS + hlavičky
data class WebReport(
    val host: String, val status: Int?, val tls: String?, val cipher: String?, val hostnameOk: Boolean,
    val subject: String?, val issuer: String?, val daysLeft: Int?, val sans: List<String>,
    val headers: List<Pair<String, String?>>, val score: Int, val error: String?
)

object WebCheck {
    private val WANTED = listOf(
        "Strict-Transport-Security", "Content-Security-Policy", "X-Frame-Options",
        "X-Content-Type-Options", "Referrer-Policy", "Permissions-Policy"
    )

    suspend fun check(input: String): WebReport = withContext(Dispatchers.IO) {
        val host = input.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
        if (host.isEmpty()) return@withContext WebReport("", null, null, null, false, null, null, null, emptyList(), emptyList(), 0, "Zadaj doménu")
        var tls: String? = null; var cipher: String? = null; var hostOk = false
        var subject: String? = null; var issuer: String? = null; var days: Int? = null; var sans = emptyList<String>()
        try {
            val sock = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(host, 443) as SSLSocket
            sock.use {
                it.soTimeout = 8000; it.startHandshake()
                val s = it.session
                tls = s.protocol; cipher = s.cipherSuite
                hostOk = HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s)
                (s.peerCertificates.firstOrNull() as? X509Certificate)?.let { c ->
                    fun cn(n: String) = Regex("CN=([^,]+)").find(n)?.groupValues?.get(1) ?: n
                    subject = cn(c.subjectX500Principal.name); issuer = cn(c.issuerX500Principal.name)
                    days = ((c.notAfter.time - System.currentTimeMillis()) / 86_400_000L).toInt()
                    sans = runCatching { c.subjectAlternativeNames?.mapNotNull { e -> if (e[0] == 2) e[1].toString() else null } }.getOrNull().orEmpty()
                }
            }
        } catch (e: Exception) {
            return@withContext WebReport(host, null, tls, cipher, false, subject, issuer, days, sans, emptyList(), 0,
                "TLS spojenie zlyhalo: ${e.message ?: e.javaClass.simpleName}")
        }
        var status: Int? = null
        val hdr = mutableListOf<Pair<String, String?>>()
        try {
            val c = URL("https://$host").openConnection() as HttpsURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000; c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "WifiManagerApp")
            status = c.responseCode
            WANTED.forEach { h -> hdr += h to c.getHeaderField(h) }
            c.getHeaderField("Server")?.let { hdr += "Server" to it }
            c.disconnect()
        } catch (_: Exception) { }
        var score = 0
        if (hostOk) score += 15
        if ((days ?: 0) > 14) score += 15
        score += when (tls) { "TLSv1.3" -> 20; "TLSv1.2" -> 14; else -> 0 }
        score += hdr.filter { it.first in WANTED && !it.second.isNullOrBlank() }.size * 8
        WebReport(host, status, tls, cipher, hostOk, subject, issuer, days, sans, hdr, score.coerceAtMost(100), null)
    }
}

// ----------------------------------------------------------------- IPv6 test
data class Ipv6Result(val localGlobal: String?, val aaaaOk: Boolean, val reachable: Boolean, val publicV6: String?, val verdict: String)

object Ipv6Test {
    suspend fun run(): Ipv6Result = withContext(Dispatchers.IO) {
        val local = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet6Address>()
                .firstOrNull { !it.isLinkLocalAddress && !it.isLoopbackAddress && !it.isSiteLocalAddress && (it.address[0].toInt() and 0xFE) != 0xFC }
                ?.hostAddress?.substringBefore('%')
        }.getOrNull()
        val aaaa = runCatching { InetAddress.getAllByName("ipv6.google.com").any { it is Inet6Address } }.getOrDefault(false)
        val pub = runCatching {
            val c = URL("https://api6.ipify.org").openConnection() as HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 5000
            try { c.inputStream.bufferedReader().readText().trim().takeIf { it.contains(":") } } finally { c.disconnect() }
        }.getOrNull()
        val verdict = when {
            pub != null -> "IPv6 funguje – internet je dostupný cez IPv6."
            local != null -> "Zariadenie má IPv6 adresu, ale IPv6 internet nie je dostupný (problém u routera alebo poskytovateľa)."
            else -> "Sieť IPv6 neposkytuje. Zariadenie používa len IPv4."
        }
        Ipv6Result(local, aaaa, pub != null, pub, verdict)
    }
}

// ----------------------------------------------------------------- NTP (kontrola času)
data class NtpResult(val server: String, val offsetMs: Double, val rttMs: Double, val stratum: Int)

object NtpCheck {
    private const val EPOCH_DIFF = 2_208_988_800L
    private fun ts(b: ByteArray, o: Int): Double {
        var sec = 0L; var frac = 0L
        for (i in 0 until 4) sec = (sec shl 8) or (b[o + i].toLong() and 0xFF)
        for (i in 4 until 8) frac = (frac shl 8) or (b[o + i].toLong() and 0xFF)
        return (sec - EPOCH_DIFF) * 1000.0 + frac * 1000.0 / 4294967296.0
    }

    suspend fun query(server: String = "pool.ntp.org"): NtpResult = withContext(Dispatchers.IO) {
        DatagramSocket().use { s ->
            s.soTimeout = 3000
            val buf = ByteArray(48).also { it[0] = 0x1B }
            val addr = InetAddress.getByName(server)
            val t0 = System.currentTimeMillis().toDouble()
            s.send(DatagramPacket(buf, buf.size, addr, 123))
            val resp = DatagramPacket(ByteArray(48), 48)
            s.receive(resp)
            val t1 = System.currentTimeMillis().toDouble()
            val t2 = ts(resp.data, 32)      // príjem na serveri
            val t3 = ts(resp.data, 40)      // odoslanie zo servera
            NtpResult(server, ((t2 - t0) + (t3 - t1)) / 2, (t1 - t0) - (t3 - t2), resp.data[1].toInt() and 0xFF)
        }
    }
}
