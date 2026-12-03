package com.example.wifimanager.scan

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.Inet4Address
import kotlin.coroutines.resume

data class MdnsService(val name: String, val type: String, val ip: String?, val port: Int, val txt: List<String>)

/** Prehliadač Bonjour / mDNS služieb v lokálnej sieti (tlačiarne, Chromecast, AirPlay, HomeKit…). */
class MdnsBrowser(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    companion object {
        val TYPES = listOf(
            "_http._tcp.", "_https._tcp.", "_ipp._tcp.", "_printer._tcp.", "_googlecast._tcp.", "_airplay._tcp.",
            "_raop._tcp.", "_smb._tcp.", "_ssh._tcp.", "_workstation._tcp.", "_hap._tcp.", "_matter._tcp.",
            "_spotify-connect._tcp.", "_sftp-ssh._tcp.", "_device-info._tcp."
        )
    }

    suspend fun browse(durationMs: Long = 8000, onFound: (List<MdnsService>) -> Unit) = withContext(Dispatchers.IO) {
        val results = LinkedHashMap<String, MdnsService>()
        val mutex = Mutex()
        val scope = this
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        TYPES.forEach { type ->
            val l = object : NsdManager.DiscoveryListener {
                override fun onServiceFound(si: NsdServiceInfo) {
                    scope.launch {
                        mutex.withLock {
                            resolve(si)?.let { r ->
                                val txt = r.attributes.map { (k, v) -> "$k=${v?.toString(Charsets.UTF_8) ?: ""}" }
                                val ip = (r.host as? Inet4Address)?.hostAddress ?: r.host?.hostAddress
                                results["${r.serviceName}|$type"] = MdnsService(r.serviceName, type.trimEnd('.'), ip, r.port, txt)
                                onFound(results.values.toList())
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
        delay(durationMs)
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(si: NsdServiceInfo): NsdServiceInfo? = withTimeoutOrNull(2500) {
        suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
            nsd.resolveService(si, object : NsdManager.ResolveListener {
                override fun onResolveFailed(s: NsdServiceInfo, e: Int) { if (cont.isActive) cont.resume(null) }
                override fun onServiceResolved(s: NsdServiceInfo) { if (cont.isActive) cont.resume(s) }
            })
        }
    }
}
