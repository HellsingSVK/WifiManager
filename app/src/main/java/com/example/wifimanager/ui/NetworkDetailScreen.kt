package com.example.wifimanager.ui

import android.content.Intent
import android.graphics.Paint
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.analysis.*
import com.example.wifimanager.model.LanDevice
import com.example.wifimanager.model.WifiNet
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun riskColor(r: RiskLevel) = when (r) {
    RiskLevel.CRITICAL -> Pal.Bad
    RiskLevel.MEDIUM -> Pal.Warn
    RiskLevel.SECURE -> Pal.Good
}

/** Záloha, ak ešte nie je dostupný surový ScanResult. */
private fun fallbackAp(n: WifiNet) = ApInfo(
    n.ssid, n.bssid, n.signalDbm, n.frequencyMhz, n.frequencyMhz, 20, 0,
    when {
        n.securityLabel.contains("WPA3") -> "[RSN-SAE-CCMP]"
        n.securityLabel.contains("WPA2") -> "[WPA2-PSK-CCMP]"
        n.securityLabel.contains("WEP") -> "[WEP]"
        n.securityLabel.contains("WPA") -> "[WPA-PSK-TKIP]"
        else -> "[ESS]"
    }, 0L
)

/** Plnoobrazovkový detail siete: Pasívna analýza + Aktívna diagnostika (uzamknutá do pripojenia). */
@Composable
fun NetworkDetailScreen(vm: ScanViewModel, net: WifiNet, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Pal.Bg) { DetailBody(vm, net, onClose) }
    }
}

@Composable
private fun DetailBody(vm: ScanViewModel, net: WifiNet, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val raws = vm.rawAps
    val ap = remember(raws, net) {
        raws.firstOrNull { it.bssid.isNotEmpty() && it.bssid.equals(net.bssid, true) }
            ?: raws.firstOrNull { it.ssid == net.ssid } ?: fallbackAp(net)
    }
    val report = remember(ap, raws) { NetworkAnalyzer.analyze(ap, raws) }
    val history by vm.rssiHistory.collectAsState()
    val samples = history[ap.bssid].orEmpty()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val diag = vm.diag
    var selectedLan by remember { mutableStateOf<LanDevice?>(null) }

    // posun grafu, živé RSSI pripojenej siete a občasný nový sken
    LaunchedEffect(ap.bssid) {
        var tick = 0
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
            vm.sampleConnectedRssi(ap.bssid)
            if (++tick % 20 == 0) vm.requestScan()
        }
    }
    DisposableEffect(net.ssid) {
        vm.setDetailTarget(net.ssid)
        onDispose { vm.setDetailTarget(null) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---------------------------------------------------------------- hlavička
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("← Späť", false, Pal.Accent, onClose)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(net.ssid, color = Pal.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(
                    ap.bssid.ifEmpty { "–" } + (report.vendor?.let { " • $it" } ?: ""),
                    color = Pal.Muted, fontSize = 12.sp, maxLines = 1
                )
            }
            Badge(report.risk.label, riskColor(report.risk))
        }

        // ================================================================ PASÍVNA ANALÝZA
        SectionHeader("🔍 Pasívna analýza", "Dostupná okamžite – bez hesla a bez pripojenia")

        SignalCard(samples, now, ap.level)
        SecurityCard(report)
        ChannelCard(report)
        HardwareCard(report)

        // ================================================================ AKTÍVNA DIAGNOSTIKA
        SectionHeader("🛠 Aktívna diagnostika", if (diag.unlocked) "Pripojený k tejto sieti – testy sú odomknuté" else "Odomkne sa po pripojení k tejto sieti")

        LockedBox(
            unlocked = diag.unlocked,
            onConnect = { runCatching { ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        ) {
            ConnectionInfoCard(diag, net.ssid, ap.bssid)
            PingCard(vm)
            SpeedCard(vm)
            DnsTlsCard(vm)
            PublicIpCard(vm, viaWifi = true)
            LanCard(vm) { selectedLan = it }
        }
        Spacer(Modifier.height(24.dp))
    }
    selectedLan?.let { d -> LanDialog(d, onPorts = { vm.portDialogIp = d.ip }, onWol = { vm.wolDialogDevice = d }) { selectedLan = null } }
}

@Composable
private fun SectionHeader(title: String, sub: String) {
    Column(Modifier.padding(top = 8.dp, start = 2.dp)) {
        Text(title, color = Pal.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(sub, color = Pal.Muted, fontSize = 12.sp)
    }
}

// =============================================================================== PASÍVNE KARTY

@Composable
private fun SignalCard(samples: List<RssiSample>, now: Long, current: Int) {
    val win = samples.filter { it.timeMs >= now - 60_000 }
    val spread = NetworkAnalyzer.spread30s(samples, now)
    val unstable = (spread ?: 0) > 15
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📈 Stabilita signálu", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text("${win.lastOrNull()?.dbm ?: current} dBm", color = Pal.Accent2, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        if (unstable) {
            AlertCard("⚡ Nestabilný signál / Rušenie", "Za posledných 30 s kolíše signál o $spread dBm (limit 15 dBm).", Pal.Warn)
            Spacer(Modifier.height(8.dp))
        }
        SignalGraph(win, now)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("−60 s", color = Pal.Muted, fontSize = 10.sp)
            Text("teraz", color = Pal.Muted, fontSize = 10.sp)
        }
        Text(
            "Android obmedzuje skenovanie WiFi, preto pri nepripojenej sieti pribudne bod len po každom skene. " +
                "Pri pripojenej sieti sa meria každú sekundu.",
            color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun SignalGraph(samples: List<RssiSample>, now: Long) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x998A94AD.toInt() } }
    Canvas(Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(12.dp)).background(Pal.Surface)) {
        val w = size.width
        val h = size.height
        fun y(d: Int) = ((-30 - d) / 70f * h).coerceIn(4f, h - 4f)
        fun x(t: Long) = w * (1f - (now - t) / 60_000f)
        paint.textSize = 10.sp.toPx()
        listOf(-40, -60, -80).forEach { d ->
            drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, y(d)), Offset(w, y(d)))
            drawContext.canvas.nativeCanvas.drawText("$d", 4.dp.toPx(), y(d) - 3.dp.toPx(), paint)
        }
        if (samples.isEmpty()) return@Canvas
        val pts = samples.map { Offset(x(it.timeMs), y(it.dbm)) }
        if (pts.size >= 2) {
            val path = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size) {
                    val a = pts[i - 1]; val b = pts[i]; val mx = (a.x + b.x) / 2
                    cubicTo(mx, a.y, mx, b.y, b.x, b.y)
                }
            }
            drawPath(path, Pal.Accent2, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        pts.forEach { drawCircle(Pal.Accent2, 3.dp.toPx(), it) }
    }
}

@Composable
private fun SecurityCard(r: NetworkSecurityReport) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🛡 Bezpečnosť", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(r.securityLabel, color = Pal.Muted, fontSize = 12.sp)
            }
            Badge(r.risk.label, riskColor(r.risk))
        }
        Spacer(Modifier.height(8.dp))
        r.issues.forEach { i ->
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(riskColor(i.risk)))
                Spacer(Modifier.width(8.dp))
                Text(i.text, color = Pal.Text, fontSize = 13.sp)
            }
        }
        r.evilTwin?.let { w ->
            Spacer(Modifier.height(8.dp))
            val extra = buildString {
                if (w.strongSignal) append(" Má porovnateľný alebo silnejší signál.")
                if (w.ouiMismatch) append(" Má iného výrobcu než ostatné AP s týmto názvom.")
            }
            if (w.targetIsSuspect) AlertCard(
                "🚨 Možný Evil Twin",
                "Táto sieť má nižšie zabezpečenie než ďalšie AP s rovnakým názvom (${w.legitBssids.size}).$extra Nepripájaj sa.",
                Pal.Bad
            ) else AlertCard(
                "🚨 Možný Evil Twin v okolí",
                "Existuje AP s rovnakým názvom a nižším zabezpečením: ${w.suspectBssids.joinToString(", ")}.$extra",
                Pal.Bad
            )
        }
    }
}

@Composable
private fun ChannelCard(r: NetworkSecurityReport) {
    val ch = r.channel
    val color = when (ch.level) { LoadLevel.LOW -> Pal.Good; LoadLevel.MEDIUM -> Pal.Warn; LoadLevel.HIGH -> Pal.Bad }
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📡 Kanál a prenos", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Badge("Zaťaženie: ${ch.level.label}", color)
        }
        Spacer(Modifier.height(8.dp))
        Line("Kanál", "${ch.channel} • ${r.band}")
        Line("Šírka kanála", "${r.channelWidthMhz} MHz")
        Line("Štandard", r.wifiStandard)
        Line("Rovnaký kanál", "${ch.sameChannel} iných AP")
        Line("Prekrývajúce sa", "${ch.overlapping} iných AP")
        LinearProgressIndicator(
            progress = { ((ch.sameChannel + ch.overlapping) / 8f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(50)),
            color = color, trackColor = Pal.Surface
        )
        ch.suggestion?.let { Text("💡 $it", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
    }
}

@Composable
private fun HardwareCard(r: NetworkSecurityReport) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🏭 Hardvér", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            r.mesh?.let { Badge("🕸 Mesh sieť", Pal.Hot) }
        }
        Spacer(Modifier.height(8.dp))
        Line("Výrobca", r.vendor ?: "neznámy (nie je v lokálnej databáze)")
        Line("BSSID pre SSID", "${r.bssidCountForSsid}")
        r.mesh?.let { Line("Mesh", "${it.nodes} uzlov • ${it.radios} rádií") }
    }
}

// =============================================================================== AKTÍVNE KARTY

@Composable
private fun LockedBox(unlocked: Boolean, onConnect: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val a by animateFloatAsState(if (unlocked) 1f else 0.28f, tween(600), label = "unlock")
    Box {
        Column(
            Modifier.alpha(a).then(if (!unlocked) Modifier.blur(6.dp) else Modifier),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
        AnimatedVisibility(
            visible = !unlocked,
            enter = fadeIn(), exit = fadeOut(tween(400)) + scaleOut(tween(400), targetScale = 0.9f),
            modifier = Modifier.matchParentSize()
        ) {
            Column(
                Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } },   // blokuje klepanie na zamknuté karty
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("🔒", fontSize = 44.sp)
                Spacer(Modifier.height(8.dp))
                Text("Aktívne testy vyžadujú pripojenie", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onConnect, colors = ButtonDefaults.buttonColors(containerColor = Pal.Accent)) {
                    Text("Pripojiť sa pre spustenie aktívnych testov", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun ConnectionInfoCard(d: ActiveDiagnosticsState, ssid: String, bssid: String) {
    val c = d.connection
    GlassCard {
        Text("🔗 Pripojenie", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        Line("IP / brána", "${c?.ownIp ?: "–"} / ${c?.gateway ?: "–"}")
        Line("DNS", c?.dns?.joinToString(", ").takeUnless { it.isNullOrEmpty() } ?: "–")
        Line("Linka", c?.let { "${it.linkSpeedMbps} Mb/s • ${it.rssi} dBm" } ?: "–")
        if (c?.bssid != null && !c.bssid.equals(bssid, true)) {
            Text("Pripojený si k inému uzlu tejto siete (${c.bssid}).", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        if (d.captivePortal) AlertCard("🌐 Captive portál", "Sieť vyžaduje prihlásenie cez prehliadač.", Pal.Warn)
        else Text("✅ Žiadny prihlasovací portál", color = Pal.Good, fontSize = 13.sp)
        if (d.validated == false) {
            Text("⚠️ Android nepotvrdil prístup na internet cez túto sieť.", color = Pal.Warn, fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun PingCard(vm: ScanViewModel) {
    val d = vm.diag
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("⏱ Odozva a jitter", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Brána routera vs. 1.1.1.1", color = Pal.Muted, fontSize = 12.sp)
            }
            Pill(if (d.pingRunning) "⏹ Zastaviť" else "▶ Spustiť", d.pingRunning, Pal.Accent2) { vm.runPingTest() }
        }
        if (d.pingRunning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = Pal.Accent2, trackColor = Pal.Surface)
        if (d.gatewayPing != null || d.internetPing != null) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                PingColumn("Router", d.gatewayPing, Pal.Accent2)
                PingColumn("Internet", d.internetPing, Pal.Hot)
            }
            val g = d.gatewayPing; val n = d.internetPing
            val verdict = when {
                g != null && g.lossPercent >= 30 -> "Problém je medzi telefónom a routerom (signál / rušenie)." to Pal.Bad
                n != null && n.lossPercent >= 50 && (g == null || g.lossPercent < 20) -> "Router odpovedá, ale internet nie – možný výpadok u poskytovateľa." to Pal.Bad
                (g?.lossPercent ?: 0) >= 10 || (n?.lossPercent ?: 0) >= 10 -> "Občasné straty paketov – nestabilné pripojenie." to Pal.Warn
                (n?.jitterMs ?: 0.0) > 30 -> "Vysoký jitter – hovory a hry môžu sekať." to Pal.Warn
                else -> "Odozva je v poriadku." to Pal.Good
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(verdict.second.copy(alpha = 0.16f)).padding(10.dp)) {
                Text(verdict.first, color = verdict.second, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun PingColumn(label: String, s: PingStats?, color: Color) {
    Column {
        Text(label, color = color, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        if (s == null) { Text("čaká…", color = Pal.Muted, fontSize = 12.sp); return }
        Text("${s.avgMs?.let { "%.0f ms".format(it) } ?: "–"} priemer", color = Pal.Text, fontSize = 12.sp)
        Text("${s.jitterMs?.let { "%.1f ms".format(it) } ?: "–"} jitter", color = Pal.Muted, fontSize = 12.sp)
        Text("${s.lossPercent} % strata (${s.received}/${s.sent})", color = Pal.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun SpeedCard(vm: ScanViewModel) {
    val d = vm.diag
    val running = d.speedPhase == SpeedPhase.DOWNLOAD || d.speedPhase == SpeedPhase.UPLOAD
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🚀 Rýchlosť", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Cloudflare • spotrebuje desiatky MB dát", color = Pal.Muted, fontSize = 12.sp)
            }
            Pill(if (running) "⏹ Zastaviť" else "▶ Spustiť", running, Pal.Accent2) { vm.runSpeedTest() }
        }
        if (running) {
            Spacer(Modifier.height(8.dp))
            Text(
                (if (d.speedPhase == SpeedPhase.DOWNLOAD) "⬇ Sťahovanie… " else "⬆ Odosielanie… ") + "%.1f Mb/s".format(d.liveMbps),
                color = Pal.Accent2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold
            )
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp), color = Pal.Accent2, trackColor = Pal.Surface)
        }
        if (d.downloadMbps != null || d.uploadMbps != null) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column { Text("⬇ Download", color = Pal.Muted, fontSize = 12.sp); Text(d.downloadMbps?.let { "%.1f Mb/s".format(it) } ?: "…", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                Column { Text("⬆ Upload", color = Pal.Muted, fontSize = 12.sp); Text(d.uploadMbps?.let { "%.1f Mb/s".format(it) } ?: "…", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            }
        }
        d.speedError?.let { Text("⚠️ $it", color = Pal.Bad, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}

@Composable
private fun DnsTlsCard(vm: ScanViewModel) {
    val d = vm.diag
    val r = d.dnsTls
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🔐 DNS a TLS", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Ochrana pred DNS hijackingom", color = Pal.Muted, fontSize = 12.sp)
            }
            Pill(if (d.dnsRunning) "Kontrolujem…" else "▶ Skontrolovať", d.dnsRunning, Pal.Accent2) { vm.runDnsTls() }
        }
        Text("DNS servery: ${d.connection?.dns?.joinToString(", ").takeUnless { it.isNullOrEmpty() } ?: "–"}",
            color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        if (r != null) {
            Spacer(Modifier.height(8.dp))
            val dnsLine = when (r.expectedRecordOk) {
                true -> "✅ one.one.one.one sa preložil správne" to Pal.Good
                false -> "❌ one.one.one.one vracia nečakanú adresu (${r.resolvedProbe.joinToString()})" to Pal.Bad
                null -> "⚠️ Preklad domény zlyhal" to Pal.Warn
            }
            Text(dnsLine.first, color = dnsLine.second, fontSize = 13.sp)
            if (r.privateAnswer) Text("❌ Verejná doména sa preložila na privátnu adresu – možné presmerovanie.", color = Pal.Bad, fontSize = 13.sp)
            r.tls.forEach { t ->
                val until = t.validUntil?.let { SimpleDateFormat("d.M.yyyy", Locale.getDefault()).format(Date(it)) }
                Text(
                    if (t.ok) "✅ TLS ${t.host}: platný certifikát (${t.issuer ?: "?"}${until?.let { ", do $it" } ?: ""})"
                    else "❌ TLS ${t.host}: ${t.error ?: "chyba"}",
                    color = if (t.ok) Pal.Good else if (t.certProblem) Pal.Bad else Pal.Warn, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (r.suspicious) {
                Spacer(Modifier.height(8.dp))
                AlertCard("🚨 Podozrivé správanie DNS/TLS", "Sieť môže presmerovávať prevádzku. Nezadávaj heslá a použi VPN.", Pal.Bad)
            }
        }
    }
}

@Composable
private fun LanCard(vm: ScanViewModel, onSelect: (LanDevice) -> Unit) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🖧 Zariadenia v sieti", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Nájdených: ${vm.lanDevices.size}", color = Pal.Muted, fontSize = 12.sp)
            }
            Pill(if (vm.lanScanning) "⏹ Zastaviť" else "🔍 Skenovať", vm.lanScanning, Pal.Accent2) {
                if (vm.lanScanning) vm.stopLan() else vm.startLan()
            }
        }
        if (vm.lanScanning) {
            LinearProgressIndicator(progress = { vm.lanProgress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = Pal.Accent2, trackColor = Pal.Surface)
        }
        vm.lanError?.let { Text("⚠️ $it", color = Pal.Bad, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        if (!vm.lanScanning && vm.lanDevices.isNotEmpty() && !vm.lanMacAvailable) {
            Text("Android 10+ neposkytuje MAC adresy iných zariadení, výrobca sa preto nezobrazuje.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            vm.lanDevices.forEach { dev ->
                val saved = vm.wolFor(dev)
                LanRow(
                    dev, saved != null,
                    onPorts = { vm.portDialogIp = dev.ip },
                    onWol = { if (saved != null) vm.wakeSaved(saved) else vm.wolDialogDevice = dev }
                ) { onSelect(dev) }
            }
        }
        Text("Skenuj len vlastnú sieť alebo sieť, na ktorú máš povolenie.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(110.dp))
        Text(value, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
