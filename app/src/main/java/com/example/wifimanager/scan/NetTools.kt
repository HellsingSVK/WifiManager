package com.example.wifimanager.scan

import android.content.Context
import android.net.DhcpInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.TimeUnit

object NetTools {
    fun ipToString(i: Int) = "${i and 0xff}.${(i shr 8) and 0xff}.${(i shr 16) and 0xff}.${(i shr 24) and 0xff}"

    @Suppress("DEPRECATION")
    private fun dhcp(ctx: Context): DhcpInfo? =
        runCatching { (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).dhcpInfo }.getOrNull()

    fun gateway(ctx: Context): String? = dhcp(ctx)?.gateway?.takeIf { it != 0 }?.let(::ipToString)
    fun dns(ctx: Context): String? = dhcp(ctx)?.dns1?.takeIf { it != 0 }?.let(::ipToString)

    fun ownIp(ctx: Context): String? {
        dhcp(ctx)?.ipAddress?.takeIf { it != 0 }?.let { return ipToString(it) }
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.name.startsWith("wlan") }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        }.getOrNull()
    }

    private val TIME = Regex("time[=<]([0-9.]+)\\s*ms")

    /** Odozva v ms, alebo null = paket sa stratil. */
    suspend fun ping(host: String): Double? = withContext(Dispatchers.IO) {
        val icmp = icmp(host)
        if (icmp.first) icmp.second else tcp(host)
    }

    /** (ping binárka dostupná?, odozva) */
    private fun icmp(host: String): Pair<Boolean, Double?> = try {
        val p = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "1", host).redirectErrorStream(true).start()
        if (!p.waitFor(2, TimeUnit.SECONDS)) { p.destroy(); true to null }
        else {
            val out = p.inputStream.bufferedReader().readText()
            if (p.exitValue() == 127) false to null
            else true to TIME.find(out)?.groupValues?.get(1)?.toDoubleOrNull()
        }
    } catch (e: Exception) { false to null }

    /** Záloha, ak ping nie je k dispozícii: čas TCP spojenia (odmietnuté spojenie = hostiteľ odpovedal). */
    private fun tcp(host: String): Double? {
        for (port in intArrayOf(53, 80, 443)) {
            val t = System.nanoTime()
            try {
                Socket().use { it.connect(InetSocketAddress(host, port), 1000) }
                return (System.nanoTime() - t) / 1e6
            } catch (e: java.net.ConnectException) {
                if (e.message?.contains("refused", true) == true) return (System.nanoTime() - t) / 1e6
            } catch (e: Exception) { }
        }
        return null
    }
}
