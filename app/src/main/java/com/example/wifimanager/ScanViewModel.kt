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
import com.example.wifimanager.data.CellChange
import com.example.wifimanager.data.CellPoint
import com.example.wifimanager.data.OuiDb
import com.example.wifimanager.data.QualitySample
import com.example.wifimanager.data.QualityStore
import com.example.wifimanager.data.TrackStore
import com.example.wifimanager.data.PointStore
import com.example.wifimanager.model.*
import com.example.wifimanager.scan.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow
import com.example.wifimanager.report.AuditData
import com.example.wifimanager.report.ReportBuilder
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
        bt.start { btDevices = it; recordAll(); watchTrackers() }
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
            (filter == null || it.category == filter || (filter?.isBluetooth() == true && it.category == Category.BLUETOOTH)) &&
                (q.isEmpty() || it.ssid.lowercase().contains(q))
        }
    }

    fun isConnected(n: WifiNet) = connected?.ssid == n.ssid

    fun count(c: Category): Int = when (c) {
        Category.BLUETOOTH -> btDevices.size
        Category.BT_PAIRED -> btDevices.count { it.paired }
        Category.BT_NEARBY -> btDevices.count { !it.paired && it.rssi != null }
        else -> wifiNets.count { it.category == c }
    }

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

    /** Spárované zariadenia: pripojené hore, potom tie v dosahu, na konci tie mimo dosahu. */
    fun pairedBt(): List<BtDevice> = visibleBt().filter { it.paired }
        .sortedWith(compareByDescending<BtDevice> { it.connected }.thenByDescending { it.rssi != null }.thenByDescending { it.rssi ?: -200 })

    /** Nespárované zariadenia zachytené v okolí (podľa sily signálu). */
    fun nearbyBt(): List<BtDevice> = visibleBt().filter { !it.paired && it.rssi != null }

    var btActionBusy by mutableStateOf<String?>(null); private set
    var btActionMsg by mutableStateOf<String?>(null); private set

    fun pairBt(address: String) {
        btActionBusy = address; btActionMsg = "Potvrď párovanie v okne systému…"
        bt.pair(address) { err -> btActionBusy = null; btActionMsg = err?.let { "⚠️ $it" } ?: "✅ Zariadenie je spárované" }
    }

    fun connectBt(address: String) {
        btActionBusy = address; btActionMsg = "Pripájam…"
        bt.connect(address) { err -> btActionBusy = null; btActionMsg = err?.let { "⚠️ $it" } ?: "✅ Pripojené" }
    }

    fun disconnectBt(address: String) { bt.disconnect(address); btActionMsg = "Odpojené" }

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

    // ======================================================== BLE, sledovače, mobil, nástroje, roaming, export
    private val trackerWatch = TrackerWatch()
    var trackerAlerts by mutableStateOf(listOf<TrackerAlert>()); private set
    var btBatteryBusy by mutableStateOf<String?>(null); private set
    var btBatteryMsg by mutableStateOf<String?>(null); private set

    private fun watchTrackers() {
        val now = System.currentTimeMillis()
        trackerWatch.record(btDevices, location, now)
        trackerAlerts = trackerWatch.alerts(now)
        recordBtSeen()
    }

    fun ignoreTracker(key: String) {
        trackerWatch.ignore(key)
        trackerAlerts = trackerWatch.alerts(System.currentTimeMillis())
    }

    fun readBtBattery(address: String) {
        btBatteryBusy = address; btBatteryMsg = null
        bt.readBattery(address) { err -> btBatteryBusy = null; btBatteryMsg = err }
    }

    // ---- mobilná sieť
    private val mobile = MobileRepository(app)
    var mobileSnap by mutableStateOf<MobileSnapshot?>(null); private set
    var compare by mutableStateOf(CompareState()); private set
    private var mobileJob: Job? = null
    private var compareJob: Job? = null

    fun startMobile() {
        if (mobileJob?.isActive == true) return
        mobile.startDisplayListener()
        mobileJob = viewModelScope.launch {
            while (isActive) {
                mobileSnap = withContext(Dispatchers.IO) { mobile.snapshot() }
                mobileSnap?.let { recordCell(it) }
                delay(2000)
            }
        }
    }

    fun stopMobile() { if (trackOn) return; mobileJob?.cancel(); mobile.stopDisplayListener() }

    /** Porovná rýchlosť a odozvu Wi-Fi a mobilných dát (každý test spotrebuje desiatky MB). */
    fun runCompare() {
        if (compare.running) { compareJob?.cancel(); compare = compare.copy(running = false, phase = ""); return }
        val wifiNet = diag.connection?.network
        compare = CompareState(running = true, phase = "Pripravujem…")
        compareJob = viewModelScope.launch {
            var held: android.net.ConnectivityManager.NetworkCallback? = null
            try {
                var s = CompareState(running = true)
                if (wifiNet != null) {
                    compare = s.copy(phase = "Wi-Fi: odozva")
                    val p = diagRepo.ping(wifiNet, "1.1.1.1", count = 6)
                    s = s.copy(wifiPingMs = p.avgMs)
                    compare = s.copy(phase = "Wi-Fi: sťahovanie")
                    val d = diagRepo.download(wifiNet) { m -> compare = s.copy(liveMbps = m, phase = "Wi-Fi: sťahovanie") }
                    s = s.copy(wifiMbps = d)
                }
                compare = s.copy(phase = "Mobilné dáta: pripájam…")
                val got = mobile.acquireCellular()
                if (got == null) {
                    compare = s.copy(running = false, phase = "", error = "Mobilné dáta nie sú dostupné (vypnuté, bez SIM alebo bez pokrytia).")
                    return@launch
                }
                held = got.second
                val mp = diagRepo.ping(got.first, "1.1.1.1", count = 6)
                s = s.copy(mobPingMs = mp.avgMs)
                compare = s.copy(phase = "Mobilné dáta: sťahovanie")
                val md = diagRepo.download(got.first) { m -> compare = s.copy(liveMbps = m, phase = "Mobilné dáta: sťahovanie") }
                compare = s.copy(mobMbps = md, running = false, phase = "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                compare = compare.copy(running = false, phase = "", error = e.message ?: "Test zlyhal")
            } finally {
                held?.let { mobile.release(it) }
                if (compare.running) compare = compare.copy(running = false, phase = "")
            }
        }
    }

    // ---- verejná IP
    private val ipRepo = PublicIpRepository(app)
    var publicIp by mutableStateOf<PublicIpInfo?>(null); private set
    var publicIpBusy by mutableStateOf(false); private set

    fun lookupPublicIp(viaWifi: Boolean) {
        if (publicIpBusy) return
        publicIpBusy = true
        val net = if (viaWifi) diag.connection?.network else null
        viewModelScope.launch { try { publicIp = ipRepo.lookup(net) } finally { publicIpBusy = false } }
    }

    // ---- nástroje: port scanner, WoL, traceroute, WHOIS
    var portRunning by mutableStateOf(false); private set
    var portProgress by mutableStateOf(0f); private set
    var portResults by mutableStateOf(listOf<PortResult>()); private set
    var portError by mutableStateOf<String?>(null); private set
    private var portJob: Job? = null

    fun startPortScan(ip: String, full: Boolean) {
        if (portRunning) { portJob?.cancel(); return }
        val target = ip.trim()
        if (!Toolbox.isPrivate(target)) {
            portError = "Skenovať možno len adresy v lokálnej sieti (192.168.x.x, 10.x.x.x, 172.16–31.x.x)."; return
        }
        portError = null; portResults = emptyList(); portProgress = 0f; portRunning = true
        portJob = viewModelScope.launch {
            try {
                PortScanner.scan(target, if (full) PortScanner.COMMON_1024 else PortScanner.RISKY, diag.connection?.network,
                    { portProgress = it }) { r -> synchronized(this@ScanViewModel) { portResults = (portResults + r).sortedBy { it.port } } }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { portError = e.message ?: "Sken zlyhal" }
            finally { portRunning = false }
        }
    }

    var traceHops by mutableStateOf(listOf<Hop>()); private set
    var traceRunning by mutableStateOf(false); private set
    var traceError by mutableStateOf<String?>(null); private set
    private var traceJob: Job? = null

    fun startTrace(host: String) {
        if (traceRunning) { traceJob?.cancel(); return }
        val h = host.trim()
        if (h.isEmpty()) { traceError = "Zadaj doménu alebo IP adresu"; return }
        traceError = null; traceHops = emptyList(); traceRunning = true
        traceJob = viewModelScope.launch {
            try { traceError = Traceroute.run(h) { hop -> traceHops = traceHops + hop } }
            finally { traceRunning = false }
        }
    }

    var whoisRows by mutableStateOf(listOf<Pair<String, String>>()); private set
    var whoisBusy by mutableStateOf(false); private set
    var whoisError by mutableStateOf<String?>(null); private set

    fun runWhois(q: String) {
        if (whoisBusy) return
        whoisBusy = true; whoisError = null; whoisRows = emptyList()
        viewModelScope.launch {
            try { whoisRows = Rdap.lookup(q) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { whoisError = e.message ?: "Dotaz zlyhal" }
            finally { whoisBusy = false }
        }
    }

    private fun toolPrefs() = getApplication<Application>().getSharedPreferences("tools", android.content.Context.MODE_PRIVATE)
    var wolMessage by mutableStateOf<String?>(null); private set
    var wolRecent by mutableStateOf(toolPrefs().getString("wol", "")!!.split(';').filter { it.isNotBlank() }); private set

    private fun broadcastAddr(): String {
        val c = diag.connection ?: return "255.255.255.255"
        val ip = c.ownIp ?: return "255.255.255.255"
        val parts = ip.split('.').mapNotNull { it.toLongOrNull() }
        if (parts.size != 4) return "255.255.255.255"
        val p = c.prefix.coerceIn(8, 30)
        val ipInt = (parts[0] shl 24) or (parts[1] shl 16) or (parts[2] shl 8) or parts[3]
        val mask = (0xFFFFFFFFL shl (32 - p)) and 0xFFFFFFFFL
        val b = ipInt or (mask.inv() and 0xFFFFFFFFL)
        return "${(b shr 24) and 255}.${(b shr 16) and 255}.${(b shr 8) and 255}.${b and 255}"
    }

    fun sendWol(macText: String) {
        val mac = Toolbox.parseMac(macText)
        if (mac == null) { wolMessage = "⚠️ Neplatná MAC adresa (napr. AA:BB:CC:DD:EE:FF)"; return }
        val norm = mac.joinToString(":") { "%02X".format(it) }
        viewModelScope.launch {
            try {
                Toolbox.wake(mac, broadcastAddr(), diag.connection?.network)
                wolMessage = "✅ Magic packet odoslaný na $norm (zobudenie vyžaduje zapnuté WoL v BIOSe a sieťovej karte)"
                wolRecent = (listOf(norm) + wolRecent).distinct().take(5)
                toolPrefs().edit().putString("wol", wolRecent.joinToString(";")).apply()
            } catch (e: Exception) { wolMessage = "⚠️ ${e.message ?: "Odoslanie zlyhalo"}" }
        }
    }

    // ---- roaming monitor
    private val roamLog = RoamLog(app)
    var roamEvents by mutableStateOf(roamLog.events); private set
    var roamOn by mutableStateOf(true)
    var connDetail by mutableStateOf<ConnDetail?>(null); private set
    private var prevDetail: ConnDetail? = null

    init {
        viewModelScope.launch {
            while (isActive) {
                delay(1000)
                if (roamOn) pollRoam()
            }
        }
    }

    private fun pollRoam() {
        val cur = wifi.connectedDetail()
        val p = prevDetail
        if (cur != null && p != null && p.ssid == cur.ssid && !p.bssid.equals(cur.bssid, true)) {
            roamLog.add(RoamEvent(System.currentTimeMillis(), cur.ssid, p.bssid, cur.bssid, p.rssi, cur.rssi, p.freq, cur.freq))
            roamEvents = roamLog.events
        }
        prevDetail = cur
        connDetail = cur
    }

    fun clearRoam() { roamLog.clear(); roamEvents = emptyList() }

    /** Upozornenie, ak telefón „visí“ na slabom AP, hoci je v dosahu silnejší AP tej istej siete. */
    fun stickyHint(): String? {
        val cur = connDetail ?: return null
        if (cur.rssi > -75) return null
        val better = rawAps.filter { it.ssid == cur.ssid && !it.bssid.equals(cur.bssid, true) && it.level >= cur.rssi + 10 }
            .maxByOrNull { it.level } ?: return null
        return "Telefón visí na slabom AP (${cur.rssi} dBm), hoci je v dosahu silnejší ${better.bssid} (${better.level} dBm). Skús vypnúť a zapnúť Wi-Fi alebo sa priblížiť k nemu."
    }

    // ---- export auditu
    var exporting by mutableStateOf(false); private set

    private fun buildAudit(): AuditData {
        val conn = diag.connection
        val aps = rawAps
        val reports = aps.sortedByDescending { it.level }.distinctBy { it.bssid }.take(45).map { NetworkAnalyzer.analyze(it, aps) }
        return AuditData(
            System.currentTimeMillis(), "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
            conn, diag, conn?.bssid?.let { rssiHistory.value[it] }.orEmpty(), aps, reports, publicIp,
            lanDevices, roamEvents, mobileSnap, trackerAlerts
        )
    }

    fun exportReport(pdf: Boolean, onDone: (java.io.File?, String?) -> Unit) {
        if (exporting) return
        exporting = true
        val data = buildAudit()
        viewModelScope.launch {
            try {
                val f = withContext(Dispatchers.IO) {
                    if (pdf) ReportBuilder.pdf(getApplication(), data) else ReportBuilder.html(getApplication(), data)
                }
                onDone(f, null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onDone(null, e.message ?: "Export zlyhal") }
            finally { exporting = false }
        }
    }

    // ======================================================== v1.8: kvalita, história BT, trasa mobilnej siete
    var toolsTab by mutableStateOf(0)

    // ---- dlhodobý záznam kvality (ping brány / internetu, signál)
    private val qualityStore = QualityStore(app)
    var qualityOn by mutableStateOf(false); private set
    var qualitySamples by mutableStateOf(qualityStore.load(720)); private set
    private var qualityJob: Job? = null

    fun toggleQuality() {
        if (qualityOn) { qualityJob?.cancel(); qualityOn = false; return }
        qualityOn = true
        qualityJob = viewModelScope.launch {
            while (isActive) {
                val c = diag.connection
                if (c != null) {
                    val (g, n) = coroutineScope {
                        val a = async { c.gateway?.let { diagRepo.ping(c.network, it, count = 1, intervalMs = 0).avgMs } }
                        val b = async { diagRepo.ping(c.network, "1.1.1.1", count = 1, intervalMs = 0).avgMs }
                        a.await() to b.await()
                    }
                    val s = QualitySample(System.currentTimeMillis(), g, n, connDetail?.rssi, c.linkSpeedMbps)
                    qualityStore.append(s)
                    qualitySamples = (qualitySamples + s).takeLast(720)
                }
                delay(5000)
            }
        }
    }

    fun clearQuality() { qualityStore.clear(); qualitySamples = emptyList() }

    fun exportQualityCsv(): java.io.File {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        return qualityStore.exportTo(java.io.File(getApplication<Application>().cacheDir, "reports/quality-$stamp.csv"))
    }

    // ---- história Bluetooth zariadení
    var btSeen by mutableStateOf(mapOf<String, BtSeen>()); private set

    private fun recordBtSeen() {
        val now = System.currentTimeMillis()
        val m = btSeen.toMutableMap()
        btDevices.forEach { d ->
            val r = d.rssi ?: return@forEach
            val old = m[d.address]
            val samples = ((old?.samples ?: emptyList()) + RssiSample(now, r)).filter { now - it.timeMs <= 600_000 }.takeLast(400)
            m[d.address] = BtSeen(
                d.address, if (d.name != "(bez názvu)") d.name else old?.name ?: d.name, d.kindIcon,
                old?.first ?: now, now, minOf(old?.minRssi ?: r, r), maxOf(old?.maxRssi ?: r, r), samples
            )
        }
        btSeen = m
    }

    // ---- záznam trasy mobilnej siete a zmeny vysielača
    private val trackStore = TrackStore(app)
    var trackOn by mutableStateOf(false); private set
    var cellPoints by mutableStateOf(trackStore.load().first); private set
    var cellChanges by mutableStateOf(trackStore.load().second); private set
    private var lastCellKey: String? = null
    private var lastCellPoint: CellPoint? = null

    private fun recordCell(snap: MobileSnapshot) {
        val c = snap.cells.firstOrNull { it.registered } ?: snap.cells.firstOrNull() ?: return
        val now = System.currentTimeMillis()
        val key = "${c.tech}:${c.cellId}"
        if (lastCellKey != null && lastCellKey != key) {
            cellChanges = (listOf(CellChange(now, lastCellKey, key, c.bandText, c.rsrp)) + cellChanges).take(300)
            trackStore.save(cellPoints, cellChanges)
        }
        lastCellKey = key
        if (!trackOn) return
        val loc = location ?: return
        if (loc.accuracy > 60f) return
        val lp = lastCellPoint
        val moved = lp?.let { val r = FloatArray(1); Location.distanceBetween(it.lat, it.lon, loc.latitude, loc.longitude, r); r[0] } ?: Float.MAX_VALUE
        if (lp != null && moved < 15f && now - lp.t < 20_000) return
        val p = CellPoint(now, loc.latitude, loc.longitude, c.rsrp, c.tech, c.bandText, c.cellId)
        lastCellPoint = p
        cellPoints = (cellPoints + p).takeLast(3000)
    }

    fun toggleTrack() {
        if (trackOn) {
            trackOn = false
            trackStore.save(cellPoints, cellChanges)
            if (view != ViewMode.MOBILE) stopMobile()
        } else { trackOn = true; startMobile() }
    }

    fun clearTrack() { cellPoints = emptyList(); cellChanges = emptyList(); lastCellPoint = null; trackStore.save(emptyList(), emptyList()) }

    // ======================================================== v1.9: rýchle akcie z LAN, WoL zoznam, vodopád
    var portDialogIp by mutableStateOf<String?>(null)
    var wolDialogDevice by mutableStateOf<LanDevice?>(null)

    private fun loadWol(): List<WolDevice> = runCatching {
        val a = org.json.JSONArray(toolPrefs().getString("wol_devices", "[]"))
        (0 until a.length()).map { val o = a.getJSONObject(it); WolDevice(o.getString("n"), o.getString("m")) }
    }.getOrDefault(emptyList())

    var wolDevices by mutableStateOf(loadWol()); private set

    private fun persistWol() {
        val a = org.json.JSONArray()
        wolDevices.forEach { a.put(org.json.JSONObject().put("n", it.name).put("m", it.mac)) }
        toolPrefs().edit().putString("wol_devices", a.toString()).apply()
    }

    /** Uloží zariadenie do zoznamu WoL. Vráti chybovú správu alebo null. */
    fun saveWolDevice(name: String, macText: String): String? {
        val mac = Toolbox.parseMac(macText) ?: return "Neplatná MAC adresa (napr. AA:BB:CC:DD:EE:FF)"
        val norm = mac.joinToString(":") { "%02X".format(it) }
        wolDevices = wolDevices.filter { it.mac != norm } + WolDevice(name.ifBlank { norm }, norm)
        persistWol()
        return null
    }

    fun deleteWolDevice(mac: String) { wolDevices = wolDevices.filter { it.mac != mac }; persistWol() }
    fun wakeSaved(d: WolDevice) = sendWol(d.mac)
    fun wolFor(d: LanDevice): WolDevice? = d.mac?.let { m -> wolDevices.firstOrNull { it.mac.equals(m, true) } }

    // ---- spektrálny vodopád (zaťaženie kanálov v čase)
    var waterfall by mutableStateOf(listOf<WaterfallRow>()); private set
    var waterfallOn by mutableStateOf(false); private set
    private var waterfallJob: Job? = null
    private var lastScanTs = 0L

    fun toggleWaterfall() {
        if (waterfallOn) { waterfallJob?.cancel(); waterfallOn = false; return }
        waterfallOn = true
        waterfallJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                val aps = withContext(Dispatchers.IO) { wifi.readRaw() }
                val ts = aps.maxOfOrNull { it.timestampUs } ?: 0L
                if (aps.isNotEmpty() && ts != lastScanTs) {          // nový sken => nový riadok
                    lastScanTs = ts
                    val adv = ChannelAnalyzer.analyze(aps)
                    val now = System.currentTimeMillis()
                    waterfall = (waterfall + WaterfallRow(now, adv.abs24, adv.abs5)).filter { now - it.t <= 300_000L }
                }
                if (++tick % 10 == 0) wifi.requestScan()             // systém povolí ~1× za 30 s
                delay(2000)
            }
        }
    }

    fun clearWaterfall() { waterfall = emptyList(); lastScanTs = 0L }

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
        mobileJob?.cancel(); qualityJob?.cancel(); waterfallJob?.cancel(); compareJob?.cancel(); mobile.stopDisplayListener(); portJob?.cancel(); traceJob?.cancel()
    }
}
