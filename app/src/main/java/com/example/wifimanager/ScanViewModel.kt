package com.example.wifimanager

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.example.wifimanager.model.*
import com.example.wifimanager.scan.BluetoothScanner
import com.example.wifimanager.scan.WifiScanner

class ScanViewModel(app: Application) : AndroidViewModel(app) {
    private val wifi = WifiScanner(app)
    private val bt = BluetoothScanner(app)

    var wifiNets by mutableStateOf(listOf<WifiNet>()); private set
    var btDevices by mutableStateOf(listOf<BtDevice>()); private set
    var scanning by mutableStateOf(false); private set
    var filter by mutableStateOf<Category?>(null)

    val wifiOn get() = wifi.isWifiEnabled()
    val btOn get() = bt.isEnabled()
    val btAvailable get() = bt.isAvailable()

    fun refresh() {
        scanning = true
        wifi.start { wifiNets = it; scanning = false }
        bt.start { btDevices = it }
    }

    fun entries(): List<Entry> {
        val w = wifiNets.map {
            val lock = if (it.securityLevel == SecurityLevel.OPEN) "🔓" else "🔒"
            Entry(
                id = "w${it.bssid}${it.ssid}",
                category = it.category,
                icon = if (it.isHotspot) "📱" else lock,
                title = it.ssid,
                subtitle = "${it.securityLabel} • ${it.band}",
                trailing = "${it.signalPercent}% (${it.signalDbm} dBm)"
            )
        }
        val b = btDevices.map {
            Entry(
                id = "b${it.address}",
                category = Category.BLUETOOTH,
                icon = "🔵",
                title = it.name,
                subtitle = it.type + if (it.paired) " • spárované" else " • v okolí",
                trailing = it.rssi?.let { r -> "$r dBm" } ?: ""
            )
        }
        return w + b
    }

    override fun onCleared() {
        wifi.stop(); bt.stop()
    }
}
