package com.example.wifimanager.scan

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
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
            isHotspot = looksLikeHotspot(name)
        )
    }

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
