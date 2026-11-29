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

    LaunchedEffect(Unit) { if (granted) vm.refresh() else launcher.launch(requiredPermissions()) }
    LaunchedEffect(granted) { while (granted) { delay(30_000); vm.refresh() } }   // auto-obnova
    LaunchedEffect(vm.scanning) { if (vm.scanning) { delay(8_000); vm.stopIndicator() } }

    val wifiList = vm.visibleWifi()
    val btList = vm.visibleBt()
    val byCat = wifiList.groupBy { it.category }
    val cats = Category.values().filter { vm.filter == null || vm.filter == it }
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
            item { QuickActions(ctx) }

            if (!granted) item { Banner("Povoľ polohu a okolité zariadenia, inak Android neumožní vyhľadať siete.", "Povoliť") { launcher.launch(requiredPermissions()) } }
            else {
                if (!vm.wifiOn) item { Banner("WiFi je vypnuté.", "Nastavenia") { openSettings(ctx, Settings.ACTION_WIFI_SETTINGS) } }
                if (vm.btAvailable && !vm.btOn) item { Banner("Bluetooth je vypnutý.", "Zapnúť") { openSettings(ctx, Settings.ACTION_BLUETOOTH_SETTINGS) } }
            }

            item { ViewToggle(vm) }
            item { SearchBar(vm) }
            item { FilterRow(vm) }

            if (vm.view == ViewMode.RADAR) {
                item {
                    RadarMap(wifiList, btList, vm.filter, { selectedWifi = it }, { selectedBt = it })
                }
                item { RadarLegend() }
            } else if (vm.view == ViewMode.MAP) {
                item { NetworkMap(vm.visiblePoints(), vm.location) { selectedPoint = it } }
                item { MapFooter(vm.points.size, vm.location?.accuracy) { showClear = true } }
            } else {
                cats.forEach { cat ->
                    val isBt = cat == Category.BLUETOOTH
                    val size = if (isBt) btList.size else byCat[cat].orEmpty().size
                    item(key = "h-$cat") { SectionHeader(cat, size) }
                    if (size == 0) {
                        item(key = "e-$cat") {
                            Text(if (granted) "Nič nenájdené" else "Čaká na povolenia",
                                color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
                        }
                    } else if (isBt) {
                        items(btList, key = { "b${it.address}" }) { d -> BtRow(d) { selectedBt = d } }
                    } else {
                        items(byCat[cat].orEmpty(), key = { "w${it.ssid}${it.securityLabel}" }) { n ->
                            WifiRow(n, vm.isConnected(n)) { selectedWifi = n }
                        }
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
        }
    }

    selectedWifi?.let { n -> WifiDialog(n, vm.isConnected(n), { selectedWifi = null }) { openSettings(ctx, Settings.ACTION_WIFI_SETTINGS) } }
    selectedPoint?.let { p -> PointDialog(p) { selectedPoint = null } }
    if (showClear) ClearDialog({ vm.clearPoints() }) { showClear = false }
    selectedBt?.let { d -> BtDialog(d, { selectedBt = null }) { openSettings(ctx, Settings.ACTION_BLUETOOTH_SETTINGS) } }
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
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ViewMode.values().forEach { m ->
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
        items(Category.values().toList()) { c ->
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
private fun WifiRow(n: WifiNet, connected: Boolean, onClick: () -> Unit) {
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
            }
            Column(horizontalAlignment = Alignment.End) {
                SignalBars(n.signalPercent, secColor)
                Text("${n.signalPercent}%", color = Pal.Muted, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun BtRow(d: BtDevice, onClick: () -> Unit) {
    GlassCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBubble("🔵", Pal.Bt)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge(d.type, Pal.Bt)
                    Spacer(Modifier.width(8.dp))
                    Text(if (d.paired) "spárované" else "v okolí", color = Pal.Muted, fontSize = 12.sp)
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
private fun WifiDialog(n: WifiNet, connected: Boolean, onDismiss: () -> Unit, onSettings: () -> Unit) {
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
                DetailLine("Stav", if (connected) "Pripojené" else "Nepripojené")
                if (n.isHotspot) DetailLine("Typ", "Pravdepodobne mobilný hotspot")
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
private fun BtDialog(d: BtDevice, onDismiss: () -> Unit, onSettings: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Pal.Surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text(d.name, color = Pal.Text, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                DetailLine("Typ", d.type)
                DetailLine("Adresa", d.address)
                DetailLine("Stav", if (d.paired) "Spárované" else "V okolí")
                DetailLine("Signál", d.rssi?.let { "${d.signalPercent}% ($it dBm)" } ?: "–")
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onSettings() }) { Text("Otvoriť Bluetooth", color = Pal.Accent, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zavrieť", color = Pal.Muted) } }
    )
}
