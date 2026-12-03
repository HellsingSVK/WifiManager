package com.example.wifimanager.scan

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.*

data class UpnpMapping(
    val externalPort: Int, val protocol: String, val internalClient: String,
    val internalPort: Int, val description: String, val enabled: Boolean, val lease: Int
)
data class UpnpReport(val found: Boolean, val deviceName: String?, val externalIp: String?, val mappings: List<UpnpMapping>, val error: String?)

/** Zistí, ktoré porty otvoril router cez UPnP (IGD) smerom z internetu. */
object Upnp {
    private fun tag(xml: String, name: String) =
        Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.trim()

    private fun open(url: String, network: Network?): HttpURLConnection {
        val u = URL(url)
        return (network?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
    }

    private fun discover(network: Network?): String? = try {
        DatagramSocket().use { s ->
            network?.let { runCatching { it.bindSocket(s) } }
            s.soTimeout = 1000
            val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
                "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n").toByteArray()
            val group = InetAddress.getByName("239.255.255.250")
            repeat(2) { s.send(DatagramPacket(msg, msg.size, group, 1900)) }
            val end = System.currentTimeMillis() + 4000
            val buf = ByteArray(2048)
            var loc: String? = null
            while (loc == null && System.currentTimeMillis() < end) {
                try {
                    val p = DatagramPacket(buf, buf.size); s.receive(p)
                    loc = Regex("(?im)^LOCATION:\\s*(.+)$").find(String(p.data, 0, p.length))?.groupValues?.get(1)?.trim()
                } catch (_: SocketTimeoutException) { }
            }
            loc
        }
    } catch (e: Exception) { null }

    private fun soap(control: String, type: String, action: String, args: String, network: Network?): String? = try {
        val body = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"$type\">$args</u:$action></s:Body></s:Envelope>"
        val c = open(control, network)
        c.connectTimeout = 4000; c.readTimeout = 4000; c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        c.setRequestProperty("SOAPAction", "\"$type#$action\"")
        c.outputStream.use { it.write(body.toByteArray()) }
        try { if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null } finally { c.disconnect() }
    } catch (e: Exception) { null }

    suspend fun scan(network: Network?): UpnpReport = withContext(Dispatchers.IO) {
        val loc = discover(network) ?: return@withContext UpnpReport(false, null, null, emptyList(), null)
        try {
            val c = open(loc, network); c.connectTimeout = 4000; c.readTimeout = 4000
            val xml = try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
            val name = tag(xml, "friendlyName")
            val origin = URL(loc).let { "${it.protocol}://${it.host}:${if (it.port > 0) it.port else 80}" }
            val base = tag(xml, "URLBase")?.trimEnd('/') ?: origin
            val svc = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { it.groupValues[1] }
                .firstOrNull { it.contains("WANIPConnection") || it.contains("WANPPPConnection") }
                ?: return@withContext UpnpReport(true, name, null, emptyList(), "Router nezverejňuje službu na správu portov.")
            val type = tag(svc, "serviceType")!!
            val ctl = tag(svc, "controlURL")!!
            val control = if (ctl.startsWith("http")) ctl else base + (if (ctl.startsWith("/")) ctl else "/$ctl")
            val ext = soap(control, type, "GetExternalIPAddress", "", network)?.let { tag(it, "NewExternalIPAddress") }
            val list = mutableListOf<UpnpMapping>()
            for (i in 0 until 64) {
                val r = soap(control, type, "GetGenericPortMappingEntry", "<NewPortMappingIndex>$i</NewPortMappingIndex>", network) ?: break
                list += UpnpMapping(
                    tag(r, "NewExternalPort")?.toIntOrNull() ?: 0, tag(r, "NewProtocol") ?: "?",
                    tag(r, "NewInternalClient") ?: "?", tag(r, "NewInternalPort")?.toIntOrNull() ?: 0,
                    tag(r, "NewPortMappingDescription") ?: "", tag(r, "NewEnabled") != "0",
                    tag(r, "NewLeaseDuration")?.toIntOrNull() ?: 0
                )
            }
            UpnpReport(true, name, ext, list, null)
        } catch (e: Exception) { UpnpReport(true, null, null, emptyList(), "Chyba: ${e.message ?: e.javaClass.simpleName}") }
    }
}
