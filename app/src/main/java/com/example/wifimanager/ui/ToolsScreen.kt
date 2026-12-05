package com.example.wifimanager.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.analysis.RiskLevel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Záložka „Nástroje": port scanner, WoL, traceroute, WHOIS, verejná IP, roaming monitor, export auditu. */
fun LazyListScope.toolsSection(vm: ScanViewModel) {
    item(key = "tool-tabs") {
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("📡 Wi-Fi", "🌐 Sieť", "🧮 Pomôcky", "🔵 Bluetooth", "📄 Report")) { t ->
                val i = listOf("📡 Wi-Fi", "🌐 Sieť", "🧮 Pomôcky", "🔵 Bluetooth", "📄 Report").indexOf(t)
                Pill(t, vm.toolsTab == i, Pal.Accent) { vm.toolsTab = i }
            }
        }
    }
    when (vm.toolsTab) {
        0 -> {
            item(key = "t-chan") { ChannelCard(vm) }
            item(key = "t-waterfall") { WaterfallCard(vm) }
            item(key = "t-heat") { HeatmapCard(vm) }
            item(key = "t-quality") { QualityCard(vm) }
            item(key = "tool-roam") { RoamingCard(vm) }
            item(key = "t-qr") { QrCard(vm) }
        }
        1 -> {
            item(key = "tool-ip") { PublicIpCard(vm, viaWifi = false) }
            item(key = "t-watch") { LanWatchCard() }
            item(key = "t-dnsb") { DnsBenchCard(vm) }
            item(key = "t-bloat") { BloatCard(vm) }
            item(key = "tool-port") { PortScanCard(vm) }
            if (vm.wolDevices.isNotEmpty()) item(key = "t-wolsaved") { WolSavedCard(vm) }
            item(key = "tool-wol") { WolCard(vm) }
            item(key = "tool-trace") { TraceCard(vm) }
            item(key = "tool-whois") { WhoisCard(vm) }
            item(key = "t-upnp") { UpnpCard(vm) }
            item(key = "t-mdns") { MdnsCard() }
            item(key = "t-ipv6") { Ipv6Card() }
            item(key = "t-ntp") { NtpCard() }
        }
        2 -> {
            item(key = "t-dnsl") { DnsLookupCard() }
            item(key = "t-subnet") { SubnetCard() }
            item(key = "t-web") { WebCheckCard() }
        }
        3 -> item(key = "t-bth") { BtHistoryCard(vm) }
        else -> item(key = "tool-export") { ExportCard(vm) }
    }
}

@Composable
internal fun ToolField(value: String, onChange: (String) -> Unit, label: String, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, label = { Text(label) },
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Pal.Accent, unfocusedBorderColor = Color.White.copy(alpha = 0.1f),
            focusedContainerColor = Pal.Surface, unfocusedContainerColor = Pal.Surface,
            focusedTextColor = Pal.Text, unfocusedTextColor = Pal.Text, cursorColor = Pal.Accent,
            focusedLabelColor = Pal.Accent, unfocusedLabelColor = Pal.Muted
        )
    )
}

@Composable
internal fun CardTitle(title: String, sub: String, action: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(sub, color = Pal.Muted, fontSize = 12.sp)
        }
        action?.invoke()
    }
    Spacer(Modifier.height(8.dp))
}

private fun riskColor(r: RiskLevel) = when (r) { RiskLevel.CRITICAL -> Pal.Bad; RiskLevel.MEDIUM -> Pal.Warn; RiskLevel.SECURE -> Pal.Good }

// ============================================================ verejná IP
@Composable
fun PublicIpCard(vm: ScanViewModel, viaWifi: Boolean) {
    val p = vm.publicIp
    GlassCard {
        CardTitle(
            "🌍 Verejná IP a poskytovateľ",
            if (viaWifi) "Dotaz cez túto Wi-Fi sieť" else "Dotaz cez aktuálnu sieť (overenie VPN)"
        ) { Pill(if (vm.publicIpBusy) "Zisťujem…" else "▶ Zistiť", vm.publicIpBusy, Pal.Accent2) { vm.lookupPublicIp(viaWifi) } }
        if (p != null) {
            if (p.error != null) Text("⚠️ ${p.error}", color = Pal.Warn, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Text("IPv4", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(100.dp)); Text(p.ipv4 ?: "–", color = Pal.Text, fontSize = 13.sp) }
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Text("IPv6", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(100.dp)); Text(p.ipv6 ?: "–", color = Pal.Text, fontSize = 13.sp) }
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Text("Poskytovateľ", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(100.dp)); Text(listOfNotNull(p.isp, p.asn).joinToString(" • ").ifEmpty { "–" }, color = Pal.Text, fontSize = 13.sp) }
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Text("Krajina", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(100.dp)); Text(listOfNotNull(p.country, p.city).joinToString(", ").ifEmpty { "–" }, color = Pal.Text, fontSize = 13.sp) }
            Spacer(Modifier.height(6.dp))
            Badge(if (p.vpnActive) "🛡 VPN aktívna" else "VPN nie je aktívna", if (p.vpnActive) Pal.Good else Pal.Muted)
            Text(
                "Pri zapnutom VPN by mala krajina a poskytovateľ zodpovedať VPN serveru, nie tvojmu operátorovi.",
                color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )
        }
        Text("Dotaz posiela tvoju verejnú IP službám ipify a ipwho.is.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

// ============================================================ port scanner
@Composable
private fun PortScanCard(vm: ScanViewModel) {
    var ip by remember { mutableStateOf(vm.diag.connection?.gateway ?: "192.168.1.1") }
    var full by remember { mutableStateOf(false) }
    GlassCard {
        CardTitle("🔎 Port scanner", "Len zariadenia v lokálnej sieti") {
            Pill(if (vm.portRunning) "⏹ Zastaviť" else "▶ Skenovať", vm.portRunning, Pal.Accent2) { vm.startPortScan(ip, full) }
        }
        ToolField(ip, { ip = it }, "IP adresa zariadenia", KeyboardType.Decimal)
        if (vm.lanDevices.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(vm.lanDevices.take(12)) { d -> Pill("${d.kind.first} ${d.ip}", ip == d.ip, Pal.Accent) { ip = d.ip } }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Rizikové porty", !full, Pal.Accent2) { full = false }
            Pill("Porty 1–1024", full, Pal.Accent2) { full = true }
        }
        PortResults(vm)
    }
}


/** Priebeh a výsledky skenu portov (zdieľané kartou aj dialógom z LAN skenu). */
@Composable
internal fun PortResults(vm: ScanViewModel) {
    Column {
        if (vm.portRunning) LinearProgressIndicator(progress = { vm.portProgress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = Pal.Accent2, trackColor = Pal.Surface)
        vm.portError?.let { Text("⚠️ $it", color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        vm.portResults.forEach { r ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                Badge("${r.port}", riskColor(r.risk))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(r.service, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(r.note, color = Pal.Muted, fontSize = 12.sp)
                }
            }
        }
        if (!vm.portRunning && vm.portResults.isEmpty() && vm.portError == null && vm.portProgress >= 1f) {
            Text("✅ Žiadny zo skenovaných portov nie je otvorený.", color = Pal.Good, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Text("Skenuj len svoje zariadenia.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

// ============================================================ Wake-on-LAN
@Composable
private fun WolCard(vm: ScanViewModel) {
    var mac by remember { mutableStateOf(vm.wolRecent.firstOrNull() ?: "") }
    GlassCard {
        CardTitle("⚡ Wake-on-LAN", "Zobudí počítač alebo server v sieti") {
            Pill("Zobudiť", false, Pal.Accent2) { vm.sendWol(mac) }
        }
        ToolField(mac, { mac = it }, "MAC adresa (AA:BB:CC:DD:EE:FF)")
        Spacer(Modifier.height(6.dp))
        Pill("💾 Uložiť do zoznamu", false, Pal.Accent) { vm.saveWolDevice("Zariadenie ${mac.takeLast(8)}", mac) }
        val macs = (vm.wolRecent + vm.lanDevices.mapNotNull { it.mac }).distinct().take(10)
        if (macs.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(macs) { m -> Pill(m, mac == m, Pal.Accent) { mac = m } } }
        }
        vm.wolMessage?.let { Text(it, color = if (it.startsWith("✅")) Pal.Good else Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
        Text("Cieľové zariadenie musí mať WoL zapnuté v BIOSe a v sieťovej karte.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

// ============================================================ traceroute
@Composable
private fun TraceCard(vm: ScanViewModel) {
    var host by remember { mutableStateOf("1.1.1.1") }
    GlassCard {
        CardTitle("🛣 Traceroute", "Trasa paketov k serveru") {
            Pill(if (vm.traceRunning) "⏹ Zastaviť" else "▶ Spustiť", vm.traceRunning, Pal.Accent2) { vm.startTrace(host) }
        }
        ToolField(host, { host = it }, "Doména alebo IP")
        if (vm.traceRunning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = Pal.Accent2, trackColor = Pal.Surface)
        vm.traceHops.forEach { h ->
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text("${h.ttl}", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(28.dp))
                Text(h.ip ?: "*  (bez odpovede)", color = if (h.reached) Pal.Good else Pal.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(h.rttMs?.let { "%.0f ms".format(it) } ?: "", color = Pal.Muted, fontSize = 12.sp)
            }
        }
        vm.traceError?.let { Text("⚠️ $it", color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}

// ============================================================ WHOIS (RDAP)
@Composable
private fun WhoisCard(vm: ScanViewModel) {
    var q by remember { mutableStateOf("example.com") }
    GlassCard {
        CardTitle("📇 WHOIS", "Vlastník domény alebo IP (RDAP)") {
            Pill(if (vm.whoisBusy) "Hľadám…" else "▶ Hľadať", vm.whoisBusy, Pal.Accent2) { vm.runWhois(q) }
        }
        ToolField(q, { q = it }, "Doména alebo IP adresa")
        vm.whoisError?.let { Text("⚠️ $it", color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        vm.whoisRows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(k, color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.width(100.dp))
                Text(v, color = Pal.Text, fontSize = 13.sp)
            }
        }
    }
}

// ============================================================ roaming monitor
@Composable
private fun RoamingCard(vm: ScanViewModel) {
    val fmt = remember { SimpleDateFormat("d.M. HH:mm:ss", Locale.getDefault()) }
    GlassCard {
        CardTitle("🔀 Roaming monitor", "Prepnutia medzi vysielačmi tej istej siete") {
            Pill(if (vm.roamOn) "Zap." else "Vyp.", vm.roamOn, Pal.Accent2) { vm.roamOn = !vm.roamOn }
        }
        vm.connDetail?.let {
            Text("Teraz: ${it.ssid} • ${it.bssid} • ${it.rssi} dBm", color = Pal.Muted, fontSize = 12.sp)
        } ?: Text("Nie si pripojený k Wi-Fi.", color = Pal.Muted, fontSize = 12.sp)
        vm.stickyHint()?.let { Spacer(Modifier.height(8.dp)); AlertCard("📉 Slabý vysielač", it, Pal.Warn) }
        Spacer(Modifier.height(8.dp))
        if (vm.roamEvents.isEmpty()) {
            Text("Zatiaľ žiadne prepnutie. Pohybuj sa po budove s otvorenou aplikáciou.", color = Pal.Muted, fontSize = 12.sp)
        } else {
            vm.roamEvents.take(30).forEach { e ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(fmt.format(Date(e.time)) + " • " + e.ssid, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("${e.fromBssid} → ${e.toBssid}", color = Pal.Muted, fontSize = 12.sp)
                    Text("Signál: ${e.rssiBefore ?: "?"} → ${e.rssiAfter ?: "?"} dBm" +
                        if (e.freqFrom != null && e.freqTo != null && e.freqFrom != e.freqTo) " • zmena pásma ${e.freqFrom}→${e.freqTo} MHz" else "",
                        color = Pal.Accent2, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Pill("🗑 Vymazať záznam", false, Pal.Bad) { vm.clearRoam() }
        }
    }
}

// ============================================================ export PDF / HTML
internal fun shareFile(ctx: Context, f: File, mime: String) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime; putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "Audit WiFi siete"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(send, "Zdieľať report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun ExportCard(vm: ScanViewModel) {
    val ctx = LocalContext.current
    var msg by remember { mutableStateOf<String?>(null) }
    fun go(pdf: Boolean) {
        msg = null
        vm.exportReport(pdf) { f, err ->
            if (f != null) runCatching { shareFile(ctx, f, if (pdf) "application/pdf" else "text/html") }.onFailure { msg = "⚠️ ${it.message}" }
            else msg = "⚠️ $err"
        }
    }
    GlassCard {
        CardTitle("📄 Export auditu", "Report pre IT technika alebo poskytovateľa internetu")
        Text(
            "Obsahuje graf signálu, zaťaženie kanálov, bezpečnostné chyby, zoznam zariadení v LAN, roaming a výsledky testov. " +
                "Pred exportom spusti testy v detaile siete a LAN sken, aby boli v reporte.",
            color = Pal.Muted, fontSize = 12.sp
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(if (vm.exporting) "Generujem…" else "📄 PDF", vm.exporting, Pal.Accent) { go(true) }
            Pill(if (vm.exporting) "Generujem…" else "🌐 HTML", vm.exporting, Pal.Accent) { go(false) }
        }
        msg?.let { Text(it, color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}
