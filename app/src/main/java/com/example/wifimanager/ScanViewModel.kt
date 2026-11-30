package com.example.wifimanager

import android.app.Application
import android.location.Location
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.wifimanager.analysis.*
import com.example.wifimanager.analysis.ApInfo
import com.example.wifimanager.analysis.RssiSample
import com.example.wifimanager.analysis.RssiTracker
import com.example.wifimanager.data.OuiDb
import com.example.wifimanager.data.PointStore
import com.example.wifimanager.model.*
import com.example.wifimanager.scan.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow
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
    var rawAps by mutableStateOf(listOf<ApInfo>()); private set
    private val rssiTracker = RssiTracker()
    val rssiHistory: StateFlow<Map<String, List<RssiSample>>> get() = rssiTracker.history
    var location by mutableStateOf<Location?>(null); private set

    // ---- aktívna diagnostika (odomkne sa po pripojení k zobrazenej sieti)
    private val connectivity = ConnectivityRepository(app)
    private val diagRepo = DiagnosticsRepository()
    var diag by mutableStateOf(ActiveDiagnosticsState()); private set
    private var targetSsid: String? = null
    private var dPingJob: Job? = null
    private var speedJob: Job? = null
    private var dnsJob: Job? = null

    init {
        connectivity.start()
        viewModelScope.launch { connectivity.info.collect { onConnection(it) } }
    }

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
            wifi.readRaw().let { raw -> rawAps = raw; rssiTracker.addScan(raw) }
            connected = wifi.connected()
            recordAll()
            if (++calls >= 2) scanning = false
        }
        bt.start { btDevices = it; recordAll() }
    }

    fun stopIndicator() { scanning = false }

    /** Pri otvorenom detaile: nový sken a živé RSSI pripojenej siete. */
    fun requestScan() = wifi.requestScan()
    fun sampleConnectedRssi(bssid: String) {
        wifi.connectedSample()?.let { (b, r) -> if (b.equals(bssid, ignoreCase = true)) rssiTracker.addLive(bssid, r) }
    }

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

    // ------------------------------------------------------------ aktívna diagnostika
    private fun upd(f: (ActiveDiagnosticsState) -> ActiveDiagnosticsState) = synchronized(this) { diag = f(diag) }

    /** Detail siete sa otvoril/zatvoril – podľa toho sa (od)zamkne aktívna diagnostika. */
    fun setDetailTarget(ssid: String?) { targetSsid = ssid; recomputeUnlock() }

    private fun onConnection(info: ConnectionInfo?) {
        upd { it.copy(connection = info, captivePortal = info?.captivePortal == true, validated = info?.validated) }
        if (info == null) { lanJob?.cancel(); cancelActive() }
        recomputeUnlock()
    }

    private fun recomputeUnlock() {
        val c = diag.connection
        val unlocked = c != null && targetSsid != null && c.ssid == targetSsid
        val was = diag.unlocked
        upd { it.copy(unlocked = unlocked) }
        if (was && !unlocked) cancelActive()
    }

    private fun cancelActive() {
        dPingJob?.cancel(); speedJob?.cancel(); dnsJob?.cancel()
        upd {
            it.copy(pingRunning = false, gatewayPing = null, internetPing = null,
                speedPhase = SpeedPhase.IDLE, liveMbps = 0.0, downloadMbps = null, uploadMbps = null, speedError = null,
                dnsRunning = false, dnsTls = null)
        }
    }

    fun runPingTest() {
        val c = diag.connection ?: return
        if (diag.pingRunning) { dPingJob?.cancel(); upd { it.copy(pingRunning = false) }; return }
        upd { it.copy(pingRunning = true, gatewayPing = null, internetPing = null) }
        dPingJob = viewModelScope.launch {
            try {
                coroutineScope {
                    val g = c.gateway?.let { gw -> async { diagRepo.ping(c.network, gw).also { r -> upd { s -> s.copy(gatewayPing = r) } } } }
                    val n = async { diagRepo.ping(c.network, "1.1.1.1").also { r -> upd { s -> s.copy(internetPing = r) } } }
                    g?.await(); n.await()
                }
            } finally { upd { it.copy(pingRunning = false) } }
        }
    }

    fun runSpeedTest() {
        val c = diag.connection ?: return
        if (diag.speedPhase == SpeedPhase.DOWNLOAD || diag.speedPhase == SpeedPhase.UPLOAD) {
            speedJob?.cancel(); upd { it.copy(speedPhase = SpeedPhase.IDLE, liveMbps = 0.0) }; return
        }
        upd { it.copy(speedPhase = SpeedPhase.DOWNLOAD, liveMbps = 0.0, downloadMbps = null, uploadMbps = null, speedError = null) }
        speedJob = viewModelScope.launch {
            try {
                val d = diagRepo.download(c.network) { m -> upd { it.copy(liveMbps = m) } }
                upd { it.copy(downloadMbps = d, speedPhase = SpeedPhase.UPLOAD, liveMbps = 0.0) }
                val u = diagRepo.upload(c.network) { m -> upd { it.copy(liveMbps = m) } }
                upd { it.copy(uploadMbps = u, speedPhase = SpeedPhase.DONE, liveMbps = 0.0) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                upd { it.copy(speedPhase = SpeedPhase.ERROR, speedError = e.message ?: "Test zlyhal") }
            }
        }
    }

    fun runDnsTls() {
        val c = diag.connection ?: return
        if (diag.dnsRunning) return
        upd { it.copy(dnsRunning = true, dnsTls = null) }
        dnsJob = viewModelScope.launch {
            try {
                val r = diagRepo.dnsTls(c.network, c.dns)
                upd { it.copy(dnsTls = r) }
            } finally { upd { it.copy(dnsRunning = false) } }
        }
    }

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
                val c = diag.connection
                lanMacAvailable = lan.scan(ownOverride = c?.ownIp, gwOverride = c?.gateway, prefixLen = c?.prefix ?: 24) { d, p ->
                    lanDevices = d; if (p >= 0f) lanProgress = p
                }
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
        connectivity.stop(); dPingJob?.cancel(); speedJob?.cancel(); dnsJob?.cancel()
    }
}
