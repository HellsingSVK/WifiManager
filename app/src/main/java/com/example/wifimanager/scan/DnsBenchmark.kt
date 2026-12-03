package com.example.wifimanager.scan

import android.net.Network
import kotlinx.coroutines.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

data class DnsBenchResult(val name: String, val ip: String, val medianMs: Double?, val minMs: Double?, val failures: Int, val tests: Int)

/** Porovná odozvu DNS serverov priamymi UDP dotazmi (port 53). */
object DnsBenchmark {
    private val DOMAINS = listOf("google.com", "facebook.com", "wikipedia.org", "amazon.com", "cloudflare.com", "microsoft.com")

    private fun packet(domain: String, id: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(id shr 8); out.write(id and 255)
        out.write(byteArrayOf(0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        domain.split('.').forEach { l -> out.write(l.length); out.write(l.toByteArray()) }
        out.write(0); out.write(byteArrayOf(0x00, 0x01, 0x00, 0x01))
        return out.toByteArray()
    }

    private fun queryMs(server: String, domain: String, network: Network?): Double? = try {
        DatagramSocket().use { s ->
            network?.let { runCatching { it.bindSocket(s) } }
            s.soTimeout = 1500
            val id = Random.nextInt(65536)
            val q = packet(domain, id)
            val t = System.nanoTime()
            s.send(DatagramPacket(q, q.size, InetAddress.getByName(server), 53))
            val r = DatagramPacket(ByteArray(512), 512)
            s.receive(r)
            val rid = ((r.data[0].toInt() and 255) shl 8) or (r.data[1].toInt() and 255)
            val rcode = r.data[3].toInt() and 0x0F
            if (rid == id && rcode == 0) (System.nanoTime() - t) / 1e6 else null
        }
    } catch (e: Exception) { null }

    suspend fun run(servers: List<Pair<String, String>>, network: Network?, onProgress: (Float) -> Unit): List<DnsBenchResult> =
        coroutineScope {
            val total = servers.size * DOMAINS.size * 2
            val done = AtomicInteger(0)
            servers.map { (name, ip) ->
                async(Dispatchers.IO) {
                    val times = mutableListOf<Double>()
                    var fail = 0
                    repeat(2) {                       // 2. kolo = zahriaty cache resolvera
                        DOMAINS.forEach { d ->
                            queryMs(ip, d, network)?.let { times += it } ?: run { fail++ }
                            onProgress(done.incrementAndGet() / total.toFloat())
                        }
                    }
                    val sorted = times.sorted()
                    DnsBenchResult(name, ip, sorted.getOrNull(sorted.size / 2), sorted.firstOrNull(), fail, DOMAINS.size * 2)
                }
            }.awaitAll().sortedBy { it.medianMs ?: Double.MAX_VALUE }
        }
}
