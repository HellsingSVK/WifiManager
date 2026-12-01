package com.example.wifimanager.scan

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class PublicIpInfo(
    val ipv4: String?, val ipv6: String?, val isp: String?, val asn: String?, val org: String?,
    val country: String?, val countryCode: String?, val city: String?,
    val vpnActive: Boolean, val error: String?
)

/** Verejná IP (ipify), poskytovateľ a krajina (ipwho.is) – dotaz ide cez zvolenú sieť (Wi-Fi / mobil). */
class PublicIpRepository(context: Context) {
    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private fun get(url: String, network: Network?): String? = try {
        val u = URL(url)
        val c = (network?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 6000; c.useCaches = false
        c.setRequestProperty("User-Agent", "WifiManagerApp")
        try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    } catch (e: Exception) { null }

    suspend fun lookup(network: Network?): PublicIpInfo = withContext(Dispatchers.IO) {
        val v4 = get("https://api.ipify.org", network)?.trim()?.takeIf { it.matches(Regex("[0-9.]+")) }
        val v6 = get("https://api6.ipify.org", network)?.trim()?.takeIf { it.contains(":") }
        val vpn = runCatching {
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }.getOrDefault(false)
        val ip = v4 ?: v6
        if (ip == null) return@withContext PublicIpInfo(null, null, null, null, null, null, null, null, vpn, "Nepodarilo sa zistiť verejnú IP – bez internetu?")
        val body = get("https://ipwho.is/$ip", network)
        try {
            val j = JSONObject(body ?: return@withContext PublicIpInfo(v4, v6, null, null, null, null, null, null, vpn, "Služba ISP/krajina neodpovedá"))
            if (!j.optBoolean("success", true)) return@withContext PublicIpInfo(v4, v6, null, null, null, null, null, null, vpn, j.optString("message", "Chyba služby"))
            val conn = j.optJSONObject("connection")
            PublicIpInfo(
                v4, v6, conn?.optString("isp")?.ifBlank { null }, conn?.optInt("asn", 0)?.takeIf { it > 0 }?.let { "AS$it" },
                conn?.optString("org")?.ifBlank { null }, j.optString("country").ifBlank { null },
                j.optString("country_code").ifBlank { null }, j.optString("city").ifBlank { null }, vpn, null
            )
        } catch (e: Exception) {
            PublicIpInfo(v4, v6, null, null, null, null, null, null, vpn, "Neplatná odpoveď služby")
        }
    }
}
