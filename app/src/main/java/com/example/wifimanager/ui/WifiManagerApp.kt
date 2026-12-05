package com.example.wifimanager.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.data.OuiDb
import com.example.wifimanager.model.*
import kotlinx.coroutines.delay

private fun requiredPermissions(): Array<String> {
    val l = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.NEARBY_WIFI_DEVICES
    if (Build.VERSION.SDK_INT >= 31) {
        l += Manifest.permission.BLUETOOTH_SCAN
        l += Manifest.permission.BLUETOOTH_CONNECT
    }
    return l.toTypedArray()
}

private fun hasLocation(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun openSettings(ctx: Context, action: String) {
    runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
fun WifiManagerApp(vm: ScanViewModel = viewModel()) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasLocation(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasLocation(ctx)
        if (granted) vm.refresh()
    }
    var selectedWifi by remember { mutableStateOf<WifiNet?>(null) }
    var selectedBt by remember { mutableStateOf<BtDevice?>(null) }
    var selectedPoint by remember { mutableStateOf<SavedPoint?>(null) }
    var showClear by remember { mutableStateOf(false) }
    var finderAddr by remember { mutableStateOf<String?>(null) }
    var gattAddr by remember { mutableStateOf<String?>(null) }
    var selectedLan by remember { mutableStateOf<LanDevice?>(null) }

    LaunchedEffect(Unit) { if (granted) vm.refresh() else launcher.launch(requiredPermissions()) }
    // kompas beží len keď je zobrazený radar
    DisposableEffect(vm.view, vm.compassOn) {
        if (vm.view == ViewMode.RADAR && vm.compassOn) vm.startCompass() else vm.stopCompass()
        onDispose { vm.stopCompass() }
    }
    // mobilná sieť sa číta len pri otvorenej záložke
    DisposableEffect(vm.view) {
        if (vm.view == ViewMode.MOBILE) vm.startMobile() else vm.stopMobile()
        onDispose { vm.stopMobile() }
    }
    LaunchedEffect(granted) { while (granted) { delay(30_000); vm.refresh() } }   // auto-obnova
    LaunchedEffect(vm.scanning) { if (vm.scanning) { delay(8_000); vm.stopIndicator() } }

    val wifiList = vm.visibleWifi()
    val btList = vm.visibleBt()
    val pairedBt = vm.pairedBt()
    val nearbyBt = vm.nearbyBt()
    fun btAction(d: BtDevice): Pair<String, () -> Unit>? = when {
        !d.paired -> "🔗 Spárovať" to { vm.pairBt(d.address) }
        d.connected && d.isBle -> "⛔ Odpojiť" to { vm.disconnectBt(d.address) }
        d.isBle && d.connectable && d.rssi != null -> "🔗 Pripojiť" to { vm.connectBt(d.address) }
        d.rssi != null && !d.connected -> "⚙ Pripojiť v nastaveniach" to { openSettings(ctx, Settings.ACTION_BLUETOOTH_SETTINGS) }
        else -> null
    }
    val byCat = wifiList.groupBy { it.category }
    val cats = Category.values().filter { it != Category.BLUETOOTH && (vm.filter == null || vm.filter == it) }
    val onRefresh = { if (granted) vm.refresh() else launcher.launch(requiredPermissions()) }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Pal.Bg, Color(0xFF0D1326))))) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column(Modifier.statusBarsPadding().padding(top = 12.dp)) {
                    TopRow(vm.scanning, onRefresh)
                    if (vm.scanning) {
                        LinearProgressIndicator(
                            Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(50)),
                            color = Pal.Accent2, trackColor = Pal.Card
                        )
                    }
                }
            }
            item { HeroCard(vm) }
            val twinNames = vm.highTwinNames()
            if (twinNames.isNotEmpty()) item(key = "twin-alert") {
                AlertCard(
                    "🚨 Možný Evil Twin (falošná WiFi)",
                    "Sieť ${twinNames.joinToString(", ") { "„$it“" }} je v okolí dostupná aj ako otvorená so silným signálom. " +
                        "Nepripájaj sa k otvorenej verzii.",
                    Pal.Bad
                )
            }
            if (vm.connected != null) item(key = "conn-test") { ConnectionCard(vm) }
            vm.trackerAlerts.forEach { a -> item(key = "trk-${a.key}") { TrackerAlertCard(a) { vm.ignoreTracker(a.key) } } }
            item { QuickActions(ctx) }

            if (!granted) item { Banner("Povoľ polohu a okolité zariadenia, inak Android neumožní vyhľadať siete.", "Povoliť") { launcher.launch(requiredPermissions()) } }
            else {
                if (!vm.wifiOn) item { Banner("WiFi je vypnuté.", "Nastavenia") { openSettings(ctx, Settings.ACTION_WIFI_SETTINGS) } }
                if (vm.btAvailable && !vm.btOn) item { Banner("Bluetooth je vypnutý.", "Zapnúť") { openSettings(ctx, Settings.ACTION_BLUETOOTH_SETTINGS) } }
            }

            item { ViewToggle(vm) }
            if (vm.view == ViewMode.LIST || vm.view == ViewMode.RADAR || vm.view == ViewMode.MAP) {
                item { SearchBar(vm) }
                item { FilterRow(vm) }
            }

            if (vm.view == ViewMode.RADAR) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Pill(if (vm.compassOn) "🧭 Kompas: zap." else "🧭 Kompas: vyp.", vm.compassOn, Pal.Accent2) {
                            vm.compassOn = !vm.compassOn
                        }
                        if (!vm.compassAvailable) {
                            Spacer(Modifier.width(8.dp))
                            Text("Senzor kompasu nie je dostupný", color = Pal.Muted, fontSize = 12.sp)
                        } else if (vm.compassOn) {
                            Spacer(Modifier.width(8.dp))
                            Text("otoč sa – radar sa otáča s tebou", color = Pal.Muted, fontSize = 12.sp)
                        }
                    }
                }
                item {
                    RadarMap(
                        wifiList, btList, vm.filter,
                        { if (vm.compassOn && vm.compassAvailable) vm.heading else 0f },
                        { selectedWifi = it }, { selectedBt = it }
                    )
                }
                item { RadarLegend() }
            } else if (vm.view == ViewMode.LAN) {
                lanSection(vm) { selectedLan = it }
            } else if (vm.view == ViewMode.MOBILE) {
                mobileSection(vm)
            } else if (vm.view == ViewMode.TOOLS) {
                toolsSection(vm)
            } else if (vm.view == ViewMode.MAP) {
                item { NetworkMap(vm.visiblePoints(), vm.location) { selectedPoint = it } }
                item { MapFooter(vm.points.size, vm.location?.accuracy) { showClear = true } }
            } else {
                cats.forEach { cat ->
                    val btRows: List<BtDevice>? = when (cat) {
                        Category.BT_PAIRED -> pairedBt
                        Category.BT_NEARBY -> nearbyBt
                        else -> null
                    }
                    val size = btRows?.size ?: byCat[cat].orEmpty().size
                    item(key = "h-$cat") { SectionHeader(cat, size) }
                    if (btRows != null && vm.btActionMsg != null && (cat == Category.BT_PAIRED || vm.filter == Category.BT_NEARBY)) {
                        item(key = "bt-msg-$cat") {
                            Text(vm.btActionMsg ?: "", color = Pal.Accent2, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                    if (size == 0) {
                        item(key = "e-$cat") {
                            Text(
                                when {
                                    !granted -> "Čaká na povolenia"
                                    cat == Category.BT_PAIRED -> "Žiadne spárované zariadenia"
                                    cat == Category.BT_NEARBY -> "V okolí nič nenájdené – zapni Bluetooth a polohu"
                                    else -> "Nič nenájdené"
                                },
                                color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    } else if (btRows != null) {
                        items(btRows, key = { "b${cat.name}${it.address}" }) { d ->
                            BtRow(d, OuiDb.vendor(d.address, false), btAction(d), vm.btActionBusy == d.address) { selectedBt = d }
                        }
                    } else {
                        items(byCat[cat].orEmpty(), key = { "w${it.ssid}${it.securityLabel}" }) { n ->
                            WifiRow(n, vm.isConnected(n), vm.twinRisk(n), OuiDb.vendor(n.bssid, true)) { selectedWifi = n }
                        }
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
        }
    }

    selectedWifi?.let { n -> NetworkDetailScreen(vm, n) { selectedWifi = null } }
    vm.portDialogIp?.let { ip -> PortScanDialog(vm, ip) { vm.portDialogIp = null } }
    vm.wolDialogDevice?.let { d -> WolSaveDialog(vm, d) { vm.wolDialogDevice = null } }
    selectedLan?.let { d -> LanDialog(d, onPorts = { vm.portDialogIp = d.ip }, onWol = { vm.wolDialogDevice = d }) { selectedLan = null } }
    selectedPoint?.let { p -> PointDialog(p) { selectedPoint = null } }
    if (showClear) ClearDialog({ vm.clearPoints() }) { showClear = false }
    finderAddr?.let { a -> BtFinderDialog(vm, a) { finderAddr = null } }
    gattAddr?.let { a -> GattDialog(a) { gattAddr = null } }
    selectedBt?.let { d0 ->
        val d = vm.btDevices.firstOrNull { it.address == d0.address } ?: d0
        BtDetailDialog(
            d, OuiDb.vendor(d.address, false), vm.btBatteryBusy == d.address, vm.btBatteryMsg,
            { vm.readBtBattery(d.address) }, { finderAddr = d.address; selectedBt = null }, { gattAddr = d.address; selectedBt = null },
            vm.btActionBusy == d.address, vm.btActionMsg,
            { vm.pairBt(d.address) }, { vm.connectBt(d.address) }, { vm.disconnectBt(d.address) },
            { selectedBt = null }
        ) { openSettings(ctx, Settings.ACTION_BLUETOOTH_SETTINGS) }
    }
}

// ---------------------------------------------------------------- hlavička

@Composable
private fun TopRow(scanning: Boolean, onRefresh: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "spin")
    val angle by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "a")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("WiFi Manažér", color = Pal.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Okolité siete a zariadenia", color = Pal.Muted, fontSize = 13.sp)
        }
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(16.dp)).background(Pal.Card).clickable(onClick = onRefresh),
            contentAlignment = Alignment.Center
        ) { Text("🔄", fontSize = 20.sp, modifier = Modifier.rotate(if (scanning) angle else 0f)) }
    }
}

@Composable
private fun HeroCard(vm: ScanViewModel) {
    val c = vm.connected
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF5B6CFF), Color(0xFF8B5CF6), Color(0xFF22D3EE))))
            .padding(20.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScoreRing(vm.securityScore)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text("PRIPOJENÉ K", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text(c?.ssid ?: "Nepripojený", color = Color.White, fontSize = 20.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (c != null) "${c.speedMbps} Mb/s • ${c.signalDbm} dBm" + if (c.ip.isNotEmpty()) " • ${c.ip}" else ""
                        else "Vyber sieť zo zoznamu nižšie",
                        color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(Category.SECURE_WIFI, Category.OPEN_WIFI, Category.HOTSPOT, Category.BLUETOOTH).forEach {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${vm.count(it)}", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("${it.icon} ${it.chip}", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActions(ctx: Context) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(
            Triple("📶", "WiFi", Settings.ACTION_WIFI_SETTINGS),
            Triple("📱", "Hotspot", Settings.ACTION_WIRELESS_SETTINGS),
            Triple("🔵", "Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS)
        ).forEach { (icon, label, action) ->
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Pal.Card)
                    .clickable { openSettings(ctx, action) }.padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(icon, fontSize = 20.sp)
                Text(label, color = Pal.Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Banner(text: String, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Pal.Warn.copy(alpha = 0.14f)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("⚠️ $text", color = Pal.Warn, fontSize = 13.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onClick) { Text(action, color = Pal.Warn, fontWeight = FontWeight.Bold) }
    }
}

// ---------------------------------------------------------------- filtre

@Composable
private fun ViewToggle(vm: ScanViewModel) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ViewMode.values().toList()) { m ->
            Pill(m.label, vm.view == m, Pal.Accent2) { vm.view = m }
        }
    }
}

@Composable
private fun SearchBar(vm: ScanViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            modifier = Modifier.weight(1f),
            placeholder = { Text("🔍  Hľadať sieť alebo zariadenie") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Pal.Accent, unfocusedBorderColor = Color.White.copy(alpha = 0.1f),
                focusedContainerColor = Pal.Card, unfocusedContainerColor = Pal.Card,
                focusedTextColor = Pal.Text, unfocusedTextColor = Pal.Text, cursorColor = Pal.Accent,
                focusedPlaceholderColor = Pal.Muted, unfocusedPlaceholderColor = Pal.Muted
            )
        )
        Spacer(Modifier.width(8.dp))
        Pill("↕ ${vm.sort.label}", false, Pal.Accent) {
            vm.sort = if (vm.sort == Sort.SIGNAL) Sort.NAME else Sort.SIGNAL
        }
    }
}

@Composable
private fun FilterRow(vm: ScanViewModel) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Pill("Všetko", vm.filter == null, Pal.Accent) { vm.filter = null } }
        items(Category.values().filter { it != Category.BLUETOOTH }) { c ->
            Pill("${c.icon} ${c.chip} ${vm.count(c)}", vm.filter == c, c.color()) {
                vm.filter = if (vm.filter == c) null else c
            }
        }
    }
}

@Composable
private fun SectionHeader(cat: Category, count: Int) {
    Column(Modifier.padding(top = 10.dp, start = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${cat.icon} ${cat.title}", color = Pal.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Badge("$count", cat.color())
        }
        Text(cat.description, color = Pal.Muted, fontSize = 12.sp)
    }
}

// ---------------------------------------------------------------- riadky

@Composable
private fun WifiRow(n: WifiNet, connected: Boolean, twin: TwinRisk, vendor: String?, onClick: () -> Unit) {
    val secColor = when (n.securityLevel) {
        SecurityLevel.SECURE -> Pal.Good
        SecurityLevel.WEAK -> Pal.Warn
        SecurityLevel.OPEN -> Pal.Bad
    }
    GlassCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBubble(if (n.isHotspot) "📱" else if (n.securityLevel == SecurityLevel.OPEN) "🔓" else "🔒", secColor)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(n.ssid, color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (connected) { Spacer(Modifier.width(6.dp)); Badge("Pripojené", Pal.Good) }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge(n.securityLabel, secColor)
                    Spacer(Modifier.width(8.dp))
                    Text("${n.band} • kanál ${n.channel}", color = Pal.Muted, fontSize = 12.sp)
                }
                if (vendor != null) Text(vendor, color = Pal.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                SignalBars(n.signalPercent, secColor)
                Text("${n.signalPercent}%", color = Pal.Muted, fontSize = 11.sp)
            }
        }
        if (twin == TwinRisk.HIGH || twin == TwinRisk.SUSPECT) {
            Spacer(Modifier.height(8.dp))
            TwinBox(twin)
        }
    }
}

@Composable
private fun BtRow(d: BtDevice, vendor: String?, action: Pair<String, () -> Unit>?, busy: Boolean, onClick: () -> Unit) {
    GlassCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBubble(d.kindIcon, if (d.isTracker) Pal.Bad else Pal.Bt)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge(d.type, if (d.isTracker) Pal.Bad else Pal.Bt)
                    Spacer(Modifier.width(8.dp))
                    if (d.connected) { Badge("Pripojené", Pal.Good); Spacer(Modifier.width(8.dp)) }
                    Text(
                        when { d.paired && d.rssi == null -> "mimo dosahu"; d.paired -> "v dosahu"; else -> "dostupné" },
                        color = Pal.Muted, fontSize = 12.sp
                    )
                }
                val extra = listOfNotNull(
                    d.battery?.let { "🔋 $it %" }, d.distanceM?.let { "≈ %.1f m".format(it) }, d.manufacturer
                ).joinToString(" • ")
                if (extra.isNotEmpty()) Text(extra, color = Pal.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (vendor != null) Text(vendor, color = Pal.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (action != null) {
                    Spacer(Modifier.height(6.dp))
                    Pill(if (busy) "Čakám…" else action.first, busy, Pal.Accent2) { if (!busy) action.second() }
                }
            }
            d.signalPercent?.let {
                Column(horizontalAlignment = Alignment.End) {
                    SignalBars(it, Pal.Bt)
                    Text("${d.rssi} dBm", color = Pal.Muted, fontSize = 11.sp)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- detail

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(104.dp))
        Text(value, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun WifiDialog(n: WifiNet, connected: Boolean, twin: TwinRisk, vendor: String?, onDismiss: () -> Unit, onSettings: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val (advice, color) = when (n.securityLevel) {
        SecurityLevel.SECURE -> "Sieť je šifrovaná, je bezpečná na bežné používanie." to Pal.Good
        SecurityLevel.WEAK -> "Zastarané šifrovanie sa dá prelomiť. Nepoužívaj ju na banku ani citlivé účty." to Pal.Warn
        SecurityLevel.OPEN -> "Sieť nie je šifrovaná – iní môžu vidieť tvoju komunikáciu. Použi VPN a nezadávaj citlivé údaje." to Pal.Bad
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Pal.Surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text(n.ssid, color = Pal.Text, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                DetailLine("Zabezpečenie", n.securityLabel)
                DetailLine("Pásmo", "${n.band} (kanál ${n.channel})")
                DetailLine("Signál", "${n.signalPercent}% (${n.signalDbm} dBm)")
                DetailLine("BSSID", n.bssid.ifEmpty { "–" })
                vendor?.let { DetailLine("Výrobca", it) }
                DetailLine("Stav", if (connected) "Pripojené" else "Nepripojené")
                if (n.isHotspot) DetailLine("Typ", "Pravdepodobne mobilný hotspot")
                if (twin != TwinRisk.NONE) { Spacer(Modifier.height(8.dp)); TwinBox(twin) }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.14f)).padding(12.dp)) {
                    Text(advice, color = color, fontSize = 13.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onSettings() }) { Text("Pripojiť", color = Pal.Accent, fontWeight = FontWeight.Bold) } },
        dismissButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(n.ssid)); onDismiss() }) { Text("Kopírovať názov", color = Pal.Muted) }
        }
    )
}

@Composable
private fun BtDialog(d: BtDevice, vendor: String?, onDismiss: () -> Unit, onSettings: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Pal.Surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text(d.name, color = Pal.Text, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                DetailLine("Typ", d.type)
                DetailLine("Adresa", d.address)
                vendor?.let { DetailLine("Výrobca", it) }
                DetailLine("Stav", if (d.paired) "Spárované" else "V okolí")
                DetailLine("Signál", d.rssi?.let { "${d.signalPercent}% ($it dBm)" } ?: "–")
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onSettings() }) { Text("Otvoriť Bluetooth", color = Pal.Accent, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zavrieť", color = Pal.Muted) } }
    )
}
