package com.example.wifimanager

import android.app.Application
import android.location.Location
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.example.wifimanager.data.PointStore
import com.example.wifimanager.model.*
import com.example.wifimanager.scan.BluetoothScanner
import com.example.wifimanager.scan.LocationTracker
import com.example.wifimanager.scan.WifiScanner

class ScanViewModel(app: Application) : AndroidViewModel(app) {
    private val wifi = WifiScanner(app)
    private val bt = BluetoothScanner(app)
    private val tracker = LocationTracker(app)
    private val store = PointStore(app)

    var wifiNets by mutableStateOf(listOf<WifiNet>()); private set
    var btDevices by mutableStateOf(listOf<BtDevice>()); private set
    var connected by mutableStateOf<ConnectedWifi?>(null); private set
    var scanning by mutableStateOf(false); private set
    var points by mutableStateOf(store.load()); private set
    var location by mutableStateOf<Location?>(null); private set

    var filter by mutableStateOf<Category?>(null)
    var query by mutableStateOf("")
    var sort by mutableStateOf(Sort.SIGNAL)
    var view by mutableStateOf(ViewMode.LIST)

    val wifiOn get() = wifi.isWifiEnabled()
    val btOn get() = bt.isEnabled()
    val btAvailable get() = bt.isAvailable()

    fun refresh() {
        scanning = true
        var calls = 0
        if (!tracker.active) tracker.start { location = it }
        connected = wifi.connected()
        wifi.start {
            wifiNets = it
            connected = wifi.connected()
            record(it)
            if (++calls >= 2) scanning = false
        }
        bt.start { btDevices = it }
    }

    fun stopIndicator() { scanning = false }

    /** Uloží/aktualizuje miesto, kde bol signál siete najsilnejší. */
    private fun record(nets: List<WifiNet>) {
        val loc = location ?: return
        if (loc.accuracy > 60f) return
        val map = points.associateBy { it.key }.toMutableMap()
        var changed = false
        nets.forEach { n ->
            if (n.ssid == "(skrytá sieť)") return@forEach
            val key = "${n.ssid}|${n.securityLabel}"
            val old = map[key]
            if (old == null || n.signalDbm > old.signalDbm) {
                map[key] = SavedPoint(n.ssid, n.securityLabel, n.securityLevel, n.isHotspot,
                    loc.latitude, loc.longitude, n.signalDbm, System.currentTimeMillis())
                changed = true
            }
        }
        if (changed) {
            points = map.values.sortedByDescending { it.time }.take(800)
            store.save(points)
        }
    }

    fun clearPoints() { points = emptyList(); store.save(points) }

    fun visiblePoints(): List<SavedPoint> {
        val q = query.trim().lowercase()
        return points.filter {
            (filter == null || it.category == filter) && (q.isEmpty() || it.ssid.lowercase().contains(q))
        }
    }

    fun isConnected(n: WifiNet) = connected?.ssid == n.ssid

    fun count(c: Category) =
        if (c == Category.BLUETOOTH) btDevices.size else wifiNets.count { it.category == c }

    /** Podiel zabezpečených sietí (bez hotspotov) v %. */
    val securityScore: Int?
        get() {
            val base = wifiNets.filter { !it.isHotspot }
            if (base.isEmpty()) return null
            return base.count { it.securityLevel == SecurityLevel.SECURE } * 100 / base.size
        }

    fun visibleWifi(): List<WifiNet> {
        val q = query.trim().lowercase()
        val l = wifiNets.filter { q.isEmpty() || it.ssid.lowercase().contains(q) }
        val sorted = if (sort == Sort.NAME) l.sortedBy { it.ssid.lowercase() }
        else l.sortedByDescending { it.signalDbm }
        return sorted.sortedByDescending { isConnected(it) }
    }

    fun visibleBt(): List<BtDevice> {
        val q = query.trim().lowercase()
        return btDevices
            .filter { q.isEmpty() || it.name.lowercase().contains(q) }
            .sortedWith(compareByDescending<BtDevice> { it.paired }.thenByDescending { it.rssi ?: -200 })
    }

    override fun onCleared() { wifi.stop(); bt.stop(); tracker.stop() }
}
