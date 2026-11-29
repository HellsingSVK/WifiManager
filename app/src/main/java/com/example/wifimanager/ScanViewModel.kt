package com.example.wifimanager

import android.app.Application
import android.location.Location
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.wifimanager.data.OuiDb
import com.example.wifimanager.data.PointStore
import com.example.wifimanager.model.*
import com.example.wifimanager.scan.*
import kotlinx.coroutines.*
import java.net.InetAddress

class ScanViewModel(app: Application) : AndroidViewModel(app) {
    private val wifi = WifiScanner(app)
    private val bt = BluetoothScanner(app)
    private val tracker = LocationTracker(app)
    private val compass = CompassTracker(app)
    private val lan = LanScanner(app)
    private val store = PointStore(app)

    init { OuiDb.init(app) }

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

    // ------------------------------------------------------------ kompas
    var heading by mutableStateOf(0f); private set
    var compassOn by mutableStateOf(true)
    val compassAvailable get() = compass.available
    fun startCompass() = compass.start { heading = it }
    fun stopCompass() = compass.stop()

    // ------------------------------------------------------------ skenovanie
    fun refresh() {
        scanning = true
        var calls = 0
        if (!tracker.active) tracker.start { location = it; if (pending) recordAll() }
        connected = wifi.connected()
        wifi.start {
            wifiNets = it
            connected = wifi.connected()
            recordAll()
            if (++calls >= 2) scanning = false
        }
        bt.start { btDevices = it; recordAll() }
    }

    fun stopIndicator() { scanning = false }

    private var pending = false

    /** Uloží/aktualizuje miesta (WiFi aj Bluetooth), kde bol signál najsilnejší. */
    private fun recordAll() {
        val loc = location
        if (loc == null || loc.accuracy > 150f) { pending = true; return }
        pending = false
        val map = points.associateBy { it.key }.toMutableMap()
        var changed = false
        val now = System.currentTimeMillis()
        wifiNets.forEach { n ->
            if (n.ssid == "(skrytá sieť)") return@forEach
            val p = SavedPoint(n.ssid, n.securityLabel, n.securityLevel, n.isHotspot,
                loc.latitude, loc.longitude, n.signalDbm, now, n.frequencyMhz)
            val old = map[p.key]
            if (old == null || n.signalDbm > old.signalDbm) { map[p.key] = p; changed = true }
        }
        btDevices.forEach { d ->
            val r = d.rssi ?: return@forEach
            val p = SavedPoint(d.name, d.type, SecurityLevel.SECURE, false,
                loc.latitude, loc.longitude, r, now, 2440, true, d.address)
            val old = map[p.key]
            if (old == null || r > old.signalDbm) { map[p.key] = p; changed = true }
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

    // ------------------------------------------------------------ Evil Twin
    private fun plainOpen(n: WifiNet) = n.securityLevel == SecurityLevel.OPEN && !n.securityLabel.contains("OWE")

    fun twinRisk(n: WifiNet): TwinRisk {
        if (n.ssid == "(skrytá sieť)") return TwinRisk.NONE
        val same = wifiNets.filter { it.ssid == n.ssid }
        val protectedNets = same.filter { it.securityLevel != SecurityLevel.OPEN }
        val openNets = same.filter { plainOpen(it) }
        if (protectedNets.isEmpty() || openNets.isEmpty()) return TwinRisk.NONE
        if (!plainOpen(n)) return TwinRisk.HAS_OPEN_TWIN
        val best = protectedNets.maxOf { it.signalDbm }
        return if (n.signalDbm >= best - 5) TwinRisk.HIGH else TwinRisk.SUSPECT
    }

    fun highTwinNames(): List<String> =
        wifiNets.filter { twinRisk(it) == TwinRisk.HIGH }.map { it.ssid }.distinct()

    // ------------------------------------------------------------ test pripojenia
    var pingRunning by mutableStateOf(false); private set
    var gwIp by mutableStateOf<String?>(null); private set
    var dnsServer by mutableStateOf<String?>(null); private set
    var dnsResult by mutableStateOf<String?>(null); private set
    var gwSamples by mutableStateOf(listOf<Double?>()); private set
    var netSamples by mutableStateOf(listOf<Double?>()); private set
    private var pingJob: Job? = null

    fun togglePing() = if (pingRunning) stopPing() else startPing()

    fun startPing() {
        val ctx = getApplication<Application>()
        val gw = NetTools.gateway(ctx)
        gwIp = gw
        dnsServer = NetTools.dns(ctx)
        gwSamples = emptyList(); netSamples = emptyList(); dnsResult = null
        pingRunning = true
        pingJob = viewModelScope.launch {
            launch(Dispatchers.IO) {
                val t = System.nanoTime()
                dnsResult = try {
                    InetAddress.getByName("cloudflare.com")
                    "DNS preklad: OK (${(System.nanoTime() - t) / 1_000_000} ms)"
                } catch (e: Exception) { "DNS preklad: zlyhal" }
            }
            while (isActive) {
                val (g, n) = coroutineScope {
                    val a = async { gw?.let { NetTools.ping(it) } }
                    val b = async { NetTools.ping("1.1.1.1") }
                    a.await() to b.await()
                }
                if (gw != null) gwSamples = (gwSamples + listOf(g)).takeLast(40)
                netSamples = (netSamples + listOf(n)).takeLast(40)
                delay(1000)
            }
        }
    }

    fun stopPing() { pingJob?.cancel(); pingRunning = false }

    // ------------------------------------------------------------ LAN sken
    var lanDevices by mutableStateOf(listOf<LanDevice>()); private set
    var lanScanning by mutableStateOf(false); private set
    var lanProgress by mutableStateOf(0f); private set
    var lanError by mutableStateOf<String?>(null); private set
    var lanMacAvailable by mutableStateOf(true); private set
    private var lanJob: Job? = null

    fun startLan() {
        if (lanScanning) return
        lanError = null; lanDevices = emptyList(); lanProgress = 0f; lanScanning = true
        lanJob = viewModelScope.launch {
            try {
                lanMacAvailable = lan.scan { d, p -> lanDevices = d; if (p >= 0f) lanProgress = p }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lanError = e.message ?: "Sken zlyhal"
            } finally {
                lanScanning = false
            }
        }
    }

    fun stopLan() { lanJob?.cancel() }

    override fun onCleared() {
        wifi.stop(); bt.stop(); tracker.stop(); compass.stop(); pingJob?.cancel(); lanJob?.cancel()
    }
}
