package com.example.wifimanager.scan

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.wifimanager.data.OuiDb
import com.example.wifimanager.model.LanDevice
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Sken lokálnej siete (/24): TCP sweep + SSDP + mDNS (NSD) + čítanie ARP tabuľky.
 * Android 10+ zvyčajne neposkytuje MAC adresy iných zariadení – vtedy sa MAC/výrobca nezobrazí.
 */
class LanScanner(private val ctx: Context) {

    companion object {
        private val PORTS = intArrayOf(21, 22, 23, 53, 80, 139, 443, 445, 548, 554, 631, 3389, 5000, 7000, 8009, 8080, 8443, 9100, 62078)
        private val QUICK = intArrayOf(80, 443, 445, 22, 8080, 62078, 8009, 53)
        private val MDNS_TYPES = listOf(
            "_http._tcp.", "_ipp._tcp.", "_printer._tcp.", "_googlecast._tcp.", "_airplay._tcp.",
            "_raop._tcp.", "_smb._tcp.", "_workstation._tcp.", "_hap._tcp.", "_spotify-connect._tcp."
        )
    }

    /** Zoznam hostiteľských adries v podsieti (pri maske /24–/30 podľa skutočnej masky, inak /24). */
    private fun hostsOf(own: String, prefixLen: Int): List<String> {
        val p = own.split('.').map { it.toInt() }
        val ip = (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
        val pl = if (prefixLen in 24..30) prefixLen else 24
        val mask = -1 shl (32 - pl)
        val net = ip and mask
        val bc = net or mask.inv()
        return ((net + 1) until bc).map { "${(it ushr 24) and 255}.${(it ushr 16) and 255}.${(it ushr 8) and 255}.${it and 255}" }
    }

    /** @return true ak sa podarilo načítať MAC adresy (ARP). */
    suspend fun scan(
        ownOverride: String? = null,
        gwOverride: String? = null,
        prefixLen: Int = 24,
        onUpdate: (List<LanDevice>, Float) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val own = ownOverride ?: NetTools.ownIp(ctx) ?: throw IllegalStateException("Nie si pripojený k WiFi sieti.")
        val gw = gwOverride ?: NetTools.gateway(ctx)
        val hosts = hostsOf(own, prefixLen)
        val hostSet = hosts.toHashSet()
        val devices = ConcurrentHashMap<String, LanDevice>()

        fun push(progress: Float) = onUpdate(
            devices.values.sortedBy { it.ip.substringAfterLast('.').toIntOrNull() ?: 999 }, progress
        )
        fun upsert(ip: String, f: (LanDevice) -> LanDevice) {
            if (ip !in hostSet) return
            devices.compute(ip) { _, old -> f(old ?: LanDevice(ip = ip, isGateway = ip == gw, isSelf = ip == own)) }
        }

        upsert(own) { it.copy(hostname = Build.MODEL) }
        gw?.let { g -> upsert(g) { it } }
        push(0f)

        val lock = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock("wifimanager-lan").apply { setReferenceCounted(false); acquire() }
        try {
            coroutineScope {
                launch { ssdp { ip, info -> upsert(ip) { it.copy(info = info) }; push(-1f) } }
                launch { mdns { ip, name, type ->
                    upsert(ip) { it.copy(hostname = if (it.isSelf) it.hostname else name, services = (it.services + type).distinct()) }
                    push(-1f)
                } }

                // TCP sweep s obmedzenou paralelnosťou (Semaphore)
                val sem = Semaphore(80)
                val done = AtomicInteger(0)
                hosts.map { ip ->
                    async {
                        val isAlive = sem.withPermit { ip != own && alive(ip) }
                        if (isAlive) upsert(ip) { it }
                        val d = done.incrementAndGet()
                        if (d % 12 == 0) push(d / hosts.size.toFloat() * 0.6f)
                    }
                }.awaitAll()

                var arp = readArp()
                arp.forEach { (ip, mac) -> upsert(ip) { it.copy(mac = mac, vendor = OuiDb.vendor(mac, false)) } }
                push(0.65f)

                val targets = devices.keys.filter { it != own }
                val doneP = AtomicInteger(0)
                targets.map { ip ->
                    async {
                        val open = PORTS.map { p -> async { sem.withPermit { if (probe(ip, p, 350) == 1) p else null } } }
                            .awaitAll().filterNotNull()
                        upsert(ip) { it.copy(ports = open) }
                        push(0.65f + doneP.incrementAndGet() / targets.size.coerceAtLeast(1).toFloat() * 0.3f)
                    }
                }.awaitAll()

                delay(1200)
                arp = readArp()
                arp.forEach { (ip, mac) -> upsert(ip) { it.copy(mac = mac, vendor = OuiDb.vendor(mac, false)) } }
                push(1f)
                arp.isNotEmpty()
            }
        } finally {
            runCatching { lock.release() }
        }
    }

    /** 1 = port otvorený, 0 = zatvorený (ale hostiteľ odpovedal), -1 = bez odpovede. */
    private fun probe(ip: String, port: Int, timeoutMs: Int): Int = try {
        Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
        1
    } catch (e: ConnectException) {
        if (e.message?.contains("refused", ignoreCase = true) == true) 0 else -1
    } catch (e: Exception) { -1 }

    private fun alive(ip: String): Boolean = QUICK.any { probe(ip, it, 220) >= 0 }

    private fun readArp(): Map<String, String> = runCatching {
        File("/proc/net/arp").readLines().drop(1).mapNotNull { l ->
            val p = l.trim().split(Regex("\\s+"))
            if (p.size >= 4 && p[3] != "00:00:00:00:00:00" && p[2] != "0x0") p[0] to p[3].uppercase() else null
        }.toMap()
    }.getOrDefault(emptyMap())

    private suspend fun ssdp(onFound: (String, String) -> Unit) = withContext(Dispatchers.IO) {
        runCatching {
            DatagramSocket().use { s ->
                s.soTimeout = 700
                val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { s.send(DatagramPacket(msg, msg.size, group, 1900)) }
                val end = System.currentTimeMillis() + 5000
                val buf = ByteArray(2048)
                val server = Regex("(?im)^SERVER:\\s*(.+)$")
                while (System.currentTimeMillis() < end && isActive) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        val txt = String(p.data, 0, p.length)
                        val ip = p.address.hostAddress ?: continue
                        onFound(ip, server.find(txt)?.groupValues?.get(1)?.trim() ?: "SSDP")
                    } catch (_: SocketTimeoutException) { }
                }
            }
        }
        Unit
    }

    private suspend fun mdns(onFound: (ip: String, name: String, type: String) -> Unit) = withContext(Dispatchers.IO) {
        val nsd = ctx.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        val mutex = Mutex()
        val scope = this
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        MDNS_TYPES.forEach { type ->
            val l = object : NsdManager.DiscoveryListener {
                override fun onServiceFound(si: NsdServiceInfo) {
                    scope.launch {
                        mutex.withLock {
                            resolve(nsd, si)?.let { r ->
                                val host = r.host
                                if (host is Inet4Address) {
                                    onFound(host.hostAddress ?: return@let, r.serviceName, type.substringBefore('.').removePrefix("_"))
                                }
                            }
                        }
                    }
                }
                override fun onServiceLost(si: NsdServiceInfo) {}
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onStartDiscoveryFailed(t: String, e: Int) {}
                override fun onStopDiscoveryFailed(t: String, e: Int) {}
            }
            listeners += l
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l) }
        }
        delay(6000)
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(nsd: NsdManager, si: NsdServiceInfo): NsdServiceInfo? =
        withTimeoutOrNull(2500) {
            suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
                nsd.resolveService(si, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, e: Int) { if (cont.isActive) cont.resume(null) }
                    override fun onServiceResolved(s: NsdServiceInfo) { if (cont.isActive) cont.resume(s) }
                })
            }
        }
}
