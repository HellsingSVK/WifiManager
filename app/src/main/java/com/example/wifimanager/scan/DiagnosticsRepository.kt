package com.example.wifimanager.scan

import com.example.wifimanager.analysis.*
import android.net.Network
import kotlinx.coroutines.*
import java.net.*
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import kotlin.math.abs
import kotlin.math.min

/** Aktívne testy – všetka prevádzka je viazaná na WiFi [Network], takže nejde cez mobilné dáta. */
class DiagnosticsRepository {

    // ------------------------------------------------------------ ping / jitter / strata
    /** TCP „ping“: čas spojenia na port 53/80/443 (odmietnuté spojenie = hostiteľ odpovedal). */
    private fun tcpRtt(network: Network, host: String, ports: IntArray): Pair<Int, Double>? {
        for (p in ports) {
            val t = System.nanoTime()
            try {
                Socket().use { s ->
                    network.bindSocket(s)
                    s.connect(InetSocketAddress(host, p), 1000)
                }
                return p to (System.nanoTime() - t) / 1e6
            } catch (e: ConnectException) {
                if (e.message?.contains("refused", true) == true) return p to (System.nanoTime() - t) / 1e6
            } catch (_: Exception) { }
        }
        return null
    }

    suspend fun ping(network: Network, host: String, count: Int = 12, intervalMs: Long = 250): PingStats =
        withContext(Dispatchers.IO) {
            val samples = mutableListOf<Double?>()
            var port: Int? = null
            repeat(count) {
                if (!isActive) return@repeat
                val r = tcpRtt(network, host, port?.let { intArrayOf(it) } ?: intArrayOf(53, 80, 443))
                if (r != null) port = r.first
                samples += r?.second
                delay(intervalMs)
            }
            val ok = samples.filterNotNull()
            val jitter = if (ok.size >= 2) ok.zipWithNext { a, b -> abs(b - a) }.average() else null
            PingStats(
                avgMs = ok.takeIf { it.isNotEmpty() }?.average(),
                jitterMs = jitter,
                minMs = ok.minOrNull(), maxMs = ok.maxOrNull(),
                lossPercent = if (samples.isEmpty()) 0 else (samples.size - ok.size) * 100 / samples.size,
                sent = samples.size, received = ok.size
            )
        }

    // ------------------------------------------------------------ rýchlosť (Cloudflare)
    suspend fun download(network: Network, onProgress: (Double) -> Unit): Double = withContext(Dispatchers.IO) {
        val c = network.openConnection(URL("https://speed.cloudflare.com/__down?bytes=40000000")) as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 8000; c.useCaches = false
        try {
            c.inputStream.use { ins ->
                val buf = ByteArray(64 * 1024)
                if (ins.read(buf) < 0) return@withContext 0.0          // 1. blok = latencia, merať začíname až po ňom
                val start = System.nanoTime()
                var total = 0L
                var last = start
                while (isActive) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    total += n
                    val now = System.nanoTime()
                    val sec = (now - start) / 1e9
                    if (now - last > 200_000_000L) { onProgress(total * 8 / sec / 1e6); last = now }
                    if (sec >= 8.0) break
                }
                val sec = ((System.nanoTime() - start) / 1e9).coerceAtLeast(0.001)
                total * 8 / sec / 1e6
            }
        } finally { c.disconnect() }
    }

    suspend fun upload(network: Network, onProgress: (Double) -> Unit): Double = withContext(Dispatchers.IO) {
        val size = 16_000_000
        val c = network.openConnection(URL("https://speed.cloudflare.com/__up")) as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.useCaches = false
        c.connectTimeout = 5000; c.readTimeout = 15000
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setFixedLengthStreamingMode(size)
        val buf = ByteArray(64 * 1024) { (it * 31).toByte() }
        var sent = 0L
        val start = System.nanoTime()
        try {
            c.outputStream.use { os ->
                var last = start
                while (sent < size && isActive) {
                    val n = min(buf.size.toLong(), size - sent).toInt()
                    os.write(buf, 0, n); sent += n
                    val now = System.nanoTime()
                    val sec = (now - start) / 1e9
                    if (now - last > 200_000_000L) { onProgress(sent * 8 / sec / 1e6); last = now }
                    if (sec >= 8.0) break
                }
            }
            if (sent >= size) runCatching { c.responseCode }
        } catch (_: Exception) { /* predčasné ukončenie po 8 s – počítame to, čo sa odoslalo */ }
        finally { c.disconnect() }
        val sec = ((System.nanoTime() - start) / 1e9).coerceAtLeast(0.001)
        sent * 8 / sec / 1e6
    }

    // ------------------------------------------------------------ DNS + TLS
    private fun isPrivate(ip: String): Boolean = runCatching {
        val a = InetAddress.getByName(ip)
        a.isSiteLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isAnyLocalAddress
    }.getOrDefault(false)

    private fun tls(network: Network, host: String): TlsCheck = try {
        val c = network.openConnection(URL("https://$host")) as HttpsURLConnection
        c.connectTimeout = 5000; c.readTimeout = 5000; c.requestMethod = "HEAD"
        c.connect()
        val cert = c.serverCertificates.firstOrNull() as? X509Certificate
        val issuer = cert?.issuerX500Principal?.name?.let { Regex("CN=([^,]+)").find(it)?.groupValues?.get(1) ?: it }
        c.disconnect()
        TlsCheck(host, true, false, issuer, cert?.notAfter?.time, null)
    } catch (e: SSLException) {
        TlsCheck(host, false, true, null, null, e.message ?: "Neplatný certifikát")
    } catch (e: Exception) {
        TlsCheck(host, false, false, null, null, "Spojenie zlyhalo: ${e.message}")
    }

    suspend fun dnsTls(network: Network, dnsServers: List<String>): DnsTlsResult = withContext(Dispatchers.IO) {
        val probe = runCatching { network.getAllByName("one.one.one.one").mapNotNull { it.hostAddress } }.getOrDefault(emptyList())
        val example = runCatching { network.getAllByName("example.com").mapNotNull { it.hostAddress } }.getOrDefault(emptyList())
        val expected = if (probe.isEmpty()) null else probe.any { it == "1.1.1.1" || it == "1.0.0.1" }
        val checks = listOf("www.cloudflare.com", "example.com").map { async { tls(network, it) } }.awaitAll()
        DnsTlsResult(dnsServers, expected, probe, example, (probe + example).any { isPrivate(it) }, checks)
    }
}
