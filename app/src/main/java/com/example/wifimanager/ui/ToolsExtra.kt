package com.example.wifimanager.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.Paint
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.data.OuiDb
import com.example.wifimanager.analysis.ChannelAnalyzer
import com.example.wifimanager.scan.*
import com.example.wifimanager.work.KnownDevice
import com.example.wifimanager.work.LanWatch
import com.example.wifimanager.work.LanWatchStore
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PALETTE = listOf(Pal.Accent2, Pal.Hot, Pal.Good, Pal.Warn, Pal.Bad, Pal.Accent, Pal.Bt)

/** Jednoduchý čiarový graf s medzerami pre null (stratené merania). */
@Composable
internal fun MiniChart(series: List<Pair<List<Double?>, Color>>, minV: Double, maxV: Double, unit: String, height: Dp = 90.dp) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x998A94AD.toInt() } }
    Canvas(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(12.dp)).background(Pal.Surface)) {
        val w = size.width; val h = size.height
        val n = series.maxOfOrNull { it.first.size } ?: 0
        paint.textSize = 10.sp.toPx()
        drawContext.canvas.nativeCanvas.drawText("${maxV.toInt()} $unit", 6.dp.toPx(), 13.dp.toPx(), paint)
        drawContext.canvas.nativeCanvas.drawText("${minV.toInt()}", 6.dp.toPx(), h - 4.dp.toPx(), paint)
        listOf(0f, .5f, 1f).forEach { f -> drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, (h - 1) * f), Offset(w, (h - 1) * f)) }
        if (n < 2) return@Canvas
        series.forEach { (vals, color) ->
            val path = Path(); var pen = false
            vals.forEachIndexed { i, v ->
                val x = w * i / (n - 1f)
                if (v == null) { pen = false; drawCircle(Pal.Bad.copy(alpha = 0.8f), 2.dp.toPx(), Offset(x, h - 3.dp.toPx())) }
                else {
                    val y = (h - ((v - minV) / (maxV - minV) * h)).toFloat().coerceIn(0f, h)
                    if (!pen) { path.moveTo(x, y); pen = true } else path.lineTo(x, y)
                }
            }
            drawPath(path, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

// ============================================================ analyzátor kanálov
@Composable
fun ChannelCard(vm: ScanViewModel) {
    val adv = remember(vm.rawAps) { ChannelAnalyzer.analyze(vm.rawAps) }
    val label = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCE8ECF8.toInt(); textAlign = Paint.Align.CENTER } }
    GlassCard {
        CardTitle("📡 Analyzátor kanálov", "Prekrývanie sietí a najvoľnejší kanál")
        Text("2,4 GHz", color = Pal.Accent2, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Canvas(Modifier.fillMaxWidth().height(160.dp).padding(top = 6.dp).clip(RoundedCornerShape(12.dp)).background(Pal.Surface)) {
            val w = size.width; val base = size.height - 18.dp.toPx(); val top = 14.dp.toPx()
            fun x(ch: Double) = (w * (ch + 1) / 16.0).toFloat()
            label.textSize = 9.sp.toPx()
            for (c in 1..13) drawContext.canvas.nativeCanvas.drawText("$c", x(c.toDouble()), size.height - 4.dp.toPx(), label)
            drawLine(Color.White.copy(alpha = 0.15f), Offset(0f, base), Offset(w, base))
            adv.curves24.forEachIndexed { i, ap ->
                val col = PALETTE[i % PALETTE.size]
                val peak = ((ap.rssi + 100) / 70f).coerceIn(0.05f, 1f) * (base - top)
                val half = if (ap.widthMhz >= 40) 4.0 else 2.0
                val path = Path().apply {
                    moveTo(x(ap.channel - half), base)
                    quadraticBezierTo(x(ap.channel), base - 2 * peak, x(ap.channel + half), base)
                }
                drawPath(path, col.copy(alpha = 0.22f))
                drawPath(path, col, style = Stroke(1.5.dp.toPx()))
                label.textSize = 8.sp.toPx()
                drawContext.canvas.nativeCanvas.drawText(ap.ssid.take(10), x(ap.channel), base - peak - 3.dp.toPx(), label)
            }
        }
        adv.best24?.let { b ->
            val load = adv.ch24.firstOrNull { it.channel == b }?.load ?: 0
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Badge("Odporúčaný kanál $b", Pal.Good)
                Spacer(Modifier.width(8.dp))
                Text("zaťaženie $load % (z kanálov 1 / 6 / 11)", color = Pal.Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("5 GHz", color = Pal.Accent2, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        val show = setOf(36, 40, 44, 48, 149, 153, 157, 161, 165)
        adv.ch5.filter { it.channel in show }.forEach { c ->
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${c.channel}", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.width(34.dp))
                LinearProgressIndicator(
                    progress = { c.load / 100f }, modifier = Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(50)),
                    color = if (c.load < 30) Pal.Good else if (c.load < 65) Pal.Warn else Pal.Bad, trackColor = Pal.Surface
                )
                Text("${c.apCount} AP", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.width(48.dp).padding(start = 6.dp))
            }
        }
        adv.best5?.let { Text("Odporúčaný kanál 5 GHz: $it (DFS kanály 52–144 bývajú voľnejšie, ale router musí ustúpiť radaru).", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp)) }
        RouterHelp(vm, adv.best24, adv.best5)
    }
}

// ============================================================ QR kód na zdieľanie Wi-Fi
private fun qrBitmap(text: String, size: Int = 640): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val px = IntArray(size * size) { if (m.get(it % size, it / size)) AColor.BLACK else AColor.WHITE }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}

private fun qrEsc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")

@Composable
fun QrCard(vm: ScanViewModel) {
    val ctx = LocalContext.current
    var ssid by remember { mutableStateOf(vm.connDetail?.ssid ?: "") }
    var pass by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(0) }       // 0 WPA, 1 WEP, 2 bez hesla
    var hidden by remember { mutableStateOf(false) }
    val t = listOf("WPA", "WEP", "nopass")[type]
    val payload = remember(ssid, pass, type, hidden) {
        if (ssid.isBlank()) null
        else "WIFI:T:$t;S:${qrEsc(ssid)};" + (if (type != 2) "P:${qrEsc(pass)};" else "") + (if (hidden) "H:true;" else "") + ";"
    }
    val bmp = remember(payload) { payload?.let { runCatching { qrBitmap(it) }.getOrNull() } }
    GlassCard {
        CardTitle("🔳 QR kód na pripojenie", "Hosť ho naskenuje fotoaparátom a pripojí sa")
        ToolField(ssid, { ssid = it }, "Názov siete (SSID)")
        Spacer(Modifier.height(6.dp))
        ToolField(pass, { pass = it }, "Heslo")
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("WPA/WPA2/WPA3", "WEP", "Bez hesla").forEachIndexed { i, l -> Pill(l, type == i, Pal.Accent) { type = i } }
        }
        Spacer(Modifier.height(6.dp))
        Pill(if (hidden) "✓ Skrytá sieť" else "Skrytá sieť", hidden, Pal.Accent2) { hidden = !hidden }
        if (bmp != null) {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Image(bmp.asImageBitmap(), "QR kód", Modifier.size(240.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(6.dp))
            }
            Spacer(Modifier.height(8.dp))
            Pill("📤 Zdieľať obrázok", false, Pal.Accent) {
                runCatching {
                    val f = File(ctx.cacheDir, "reports/wifi-qr.png").also { it.parentFile?.mkdirs() }
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    shareFile(ctx, f, "image/png")
                }
            }
        }
        Text("Android nedovolí aplikácii prečítať uložené heslo, preto ho zadaj ručne. Heslo sa nikam neodosiela.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

// ============================================================ DNS benchmark
@Composable
fun DnsBenchCard(vm: ScanViewModel) {
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf(listOf<DnsBenchResult>()) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    GlassCard {
        CardTitle("⚡ DNS benchmark", "Ktorý DNS server odpovedá najrýchlejšie") {
            Pill(if (running) "Meriam…" else "▶ Spustiť", running, Pal.Accent2) {
                if (!running) {
                    running = true; progress = 0f; results = emptyList()
                    val servers = buildList {
                        vm.diag.connection?.dns?.firstOrNull()?.let { add("Systémový (router)" to it) }
                        add("Cloudflare" to "1.1.1.1"); add("Google" to "8.8.8.8"); add("Quad9" to "9.9.9.9"); add("OpenDNS" to "208.67.222.222")
                    }.distinctBy { it.second }
                    scope.launch {
                        try { results = DnsBenchmark.run(servers, vm.diag.connection?.network) { progress = it } } finally { running = false }
                    }
                }
            }
        }
        if (running) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Pal.Accent2, trackColor = Pal.Surface)
        val best = results.firstOrNull { it.medianMs != null }
        val maxMs = (results.mapNotNull { it.medianMs }.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
        results.forEach { r ->
            Column(Modifier.padding(top = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(r.medianMs?.let { "%.0f ms".format(it) } ?: "nedostupný", color = if (r === best) Pal.Good else Pal.Text, fontSize = 13.sp)
                }
                LinearProgressIndicator(progress = { ((r.medianMs ?: maxMs) / maxMs).toFloat() }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                    color = if (r === best) Pal.Good else Pal.Accent, trackColor = Pal.Surface)
                Text("${r.ip} • min ${r.minMs?.let { "%.0f".format(it) } ?: "–"} ms • zlyhaní ${r.failures}/${r.tests}", color = Pal.Muted, fontSize = 11.sp)
            }
        }
        if (best != null && !running) Text("🏆 Najrýchlejší: ${best.name} (${best.ip}). DNS server sa mení v nastaveniach routera alebo v Súkromnom DNS.", color = Pal.Good, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

// ============================================================ bufferbloat
@Composable
fun BloatCard(vm: ScanViewModel) {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf("") }
    var idle by remember { mutableStateOf<Double?>(null) }
    var dl by remember { mutableStateOf<Double?>(null) }
    var ul by remember { mutableStateOf<Double?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    fun grade(d: Double) = when { d < 5 -> "A+"; d < 30 -> "A"; d < 60 -> "B"; d < 200 -> "C"; d < 400 -> "D"; else -> "F" }
    GlassCard {
        CardTitle("🧪 Bufferbloat test", "Odozva počas sťahovania a odosielania") {
            Pill(if (running) "Meriam…" else "▶ Spustiť", running, Pal.Accent2) {
                val net = vm.diag.connection?.network
                if (net == null) { error = "Pripoj sa k Wi-Fi sieti."; return@Pill }
                if (running) return@Pill
                running = true; error = null; idle = null; dl = null; ul = null
                scope.launch {
                    val repo = DiagnosticsRepository()
                    try {
                        phase = "Pokojová odozva…"
                        idle = repo.ping(net, "1.1.1.1", count = 8, intervalMs = 250).avgMs
                        phase = "Odozva počas sťahovania…"
                        dl = coroutineScope {
                            val job = launch { runCatching { repo.download(net) { } } }
                            delay(1200)
                            val p = repo.ping(net, "1.1.1.1", count = 14, intervalMs = 250).avgMs
                            job.cancel(); p
                        }
                        phase = "Odozva počas odosielania…"
                        ul = coroutineScope {
                            val job = launch { runCatching { repo.upload(net) { } } }
                            delay(1200)
                            val p = repo.ping(net, "1.1.1.1", count = 14, intervalMs = 250).avgMs
                            job.cancel(); p
                        }
                        phase = ""
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Test zlyhal" }
                    finally { running = false }
                }
            }
        }
        if (running) { Text(phase, color = Pal.Accent2, fontSize = 13.sp); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp), color = Pal.Accent2, trackColor = Pal.Surface) }
        val i = idle
        if (i != null) {
            Spacer(Modifier.height(8.dp))
            Text("Pokoj: %.0f ms".format(i), color = Pal.Text, fontSize = 13.sp)
            dl?.let { Text("Pri sťahovaní: %.0f ms (+%.0f) • známka %s".format(it, it - i, grade(it - i)), color = Pal.Text, fontSize = 13.sp) }
            ul?.let { Text("Pri odosielaní: %.0f ms (+%.0f) • známka %s".format(it, it - i, grade(it - i)), color = Pal.Text, fontSize = 13.sp) }
            val worst = maxOf((dl ?: i) - i, (ul ?: i) - i)
            if (!running && dl != null && ul != null) {
                Text(if (worst < 60) "Router zvláda záťaž dobre." else "Pri záťaži odozva narastá – skús v routeri zapnúť SQM / QoS (Smart Queue).",
                    color = if (worst < 60) Pal.Good else Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        error?.let { Text("⚠️ $it", color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        Text("Test spotrebuje desiatky MB dát.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

// ============================================================ UPnP
@Composable
fun UpnpCard(vm: ScanViewModel) {
    val scope = rememberCoroutineScope()
    var rep by remember { mutableStateOf<UpnpReport?>(null) }
    var busy by remember { mutableStateOf(false) }
    GlassCard {
        CardTitle("🚪 UPnP – otvorené porty routera", "Čo je dostupné z internetu") {
            Pill(if (busy) "Hľadám…" else "▶ Skontrolovať", busy, Pal.Accent2) {
                if (!busy) { busy = true; scope.launch { try { rep = Upnp.scan(vm.diag.connection?.network) } finally { busy = false } } }
            }
        }
        val r = rep
        if (r != null) {
            when {
                !r.found -> Text("✅ Router neodpovedá na UPnP (vypnuté alebo nepodporované).", color = Pal.Good, fontSize = 13.sp)
                r.error != null -> Text("⚠️ ${r.deviceName ?: "Router"}: ${r.error}", color = Pal.Warn, fontSize = 13.sp)
                else -> {
                    Text("${r.deviceName ?: "Router"} • externá IP ${r.externalIp ?: "–"}", color = Pal.Text, fontSize = 13.sp)
                    if (r.mappings.isEmpty()) Text("✅ Žiadne presmerované porty.", color = Pal.Good, fontSize = 13.sp)
                    r.mappings.forEach { m ->
                        val risky = m.externalPort in listOf(21, 22, 23, 445, 3389, 5900, 554, 80, 8080)
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                            Badge("${m.externalPort}/${m.protocol}", if (risky) Pal.Bad else Pal.Warn)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("→ ${m.internalClient}:${m.internalPort}", color = Pal.Text, fontSize = 13.sp)
                                Text(m.description.ifBlank { "bez popisu" } + if (!m.enabled) " • vypnuté" else "", color = Pal.Muted, fontSize = 11.sp)
                            }
                        }
                    }
                    if (r.mappings.isNotEmpty()) Text("Porty otvorené cez UPnP sú dostupné z internetu. Ak ich nepoznáš, vypni UPnP v routeri.", color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

// ============================================================ dlhodobý záznam kvality
@Composable
fun QualityCard(vm: ScanViewModel) {
    val ctx = LocalContext.current
    val s = vm.qualitySamples
    fun loss(l: List<Double?>) = if (l.isEmpty()) 0 else l.count { it == null } * 100 / l.size
    GlassCard {
        CardTitle("📈 Dlhodobý záznam kvality", "Ping a signál každých 5 s (kým je aplikácia otvorená)") {
            Pill(if (vm.qualityOn) "⏹ Zastaviť" else "● Nahrávať", vm.qualityOn, Pal.Accent2) { vm.toggleQuality() }
        }
        if (s.size >= 2) {
            val gw = s.map { it.gw }; val net = s.map { it.net }
            val top = (gw + net).filterNotNull().maxOrNull()?.coerceAtLeast(50.0) ?: 100.0
            MiniChart(listOf(gw to Pal.Accent2, net to Pal.Hot), 0.0, top * 1.1, "ms")
            Spacer(Modifier.height(6.dp))
            MiniChart(listOf(s.map { it.rssi?.toDouble() } to Pal.Good), -100.0, -30.0, "dBm", 70.dp)
            Text("Router: strata ${loss(gw)} % • Internet: strata ${loss(net)} % • vzoriek ${s.size}", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("📤 Export CSV", false, Pal.Accent) { runCatching { shareFile(ctx, vm.exportQualityCsv(), "text/csv") } }
                Pill("🗑 Vymazať", false, Pal.Bad) { vm.clearQuality() }
            }
        } else Text("Spusti nahrávanie a nechaj aplikáciu otvorenú. Graf ukáže výpadky a kolísanie signálu v čase.", color = Pal.Muted, fontSize = 12.sp)
    }
}

// ============================================================ strážca siete (nové zariadenia)
@Composable
fun LanWatchCard() {
    val ctx = LocalContext.current
    val store = remember { LanWatchStore(ctx) }
    var enabled by remember { mutableStateOf(store.enabled) }
    var interval by remember { mutableStateOf(store.intervalMin) }
    var known by remember { mutableStateOf(store.load()) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val fmt = remember { SimpleDateFormat("d.M. HH:mm", Locale.getDefault()) }
    fun reload() { known = store.load() }
    GlassCard {
        CardTitle("🛡 Strážca siete", "Upozorní na nové zariadenie v Wi-Fi") {
            Pill(if (enabled) "Zap." else "Vyp.", enabled, Pal.Accent2) {
                enabled = !enabled; store.enabled = enabled
                if (enabled) {
                    LanWatch.schedule(ctx, interval)
                    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        perm.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else LanWatch.cancel(ctx)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(15, 30, 60).forEach { m ->
                Pill("$m min", interval == m, Pal.Accent) {
                    interval = m; store.intervalMin = m
                    if (enabled) LanWatch.schedule(ctx, m)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("🔍 Skenovať teraz", false, Pal.Accent2) { LanWatch.runNow(ctx) }
            Pill("↻ Obnoviť zoznam", false, Pal.Accent) { reload() }
        }
        val fresh = known.filter { !it.trusted }
        if (fresh.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            AlertCard("🆕 Nové zariadenia (${fresh.size})", "Tieto zariadenia sa objavili po prvom skene. Ak ich poznáš, označ ich ako dôveryhodné.", Pal.Warn)
        }
        known.sortedWith(compareBy<KnownDevice> { it.trusted }.thenByDescending { it.lastSeen }).take(25).forEach { d ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text((if (d.trusted) "✅ " else "🆕 ") + d.label, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("${d.ip}${d.vendor?.let { " • $it" } ?: ""} • videné ${fmt.format(Date(d.lastSeen))}", color = Pal.Muted, fontSize = 11.sp)
                }
                if (!d.trusted) Pill("Dôveryhodné", false, Pal.Good) { store.setTrusted(d.key, true); reload() }
                else Pill("Zabudnúť", false, Pal.Muted) { store.forget(d.key); reload() }
            }
        }
        Text("Prvý sken zaznamená všetky zariadenia ako dôveryhodné. Sken beží na pozadí cez WorkManager (najčastejšie každých 15 min, systém ho môže oddialiť pri šetrení batérie). Bez MAC adries sa zariadenia rozlišujú podľa názvu alebo IP.",
            color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

// ============================================================ história Bluetooth zariadení
@Composable
fun BtHistoryCard(vm: ScanViewModel) {
    var open by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val list = vm.btSeen.values.sortedByDescending { it.last }.take(25)
    GlassCard {
        CardTitle("🔵 História zariadení", "Zachytené počas tejto relácie – klepni pre hľadanie a graf")
        if (list.isEmpty()) Text("Zatiaľ nič nezachytené. Zapni Bluetooth a nechaj aplikáciu chvíľu bežať.", color = Pal.Muted, fontSize = 12.sp)
        list.forEach { d ->
            Row(Modifier.fillMaxWidth().clickable { open = d.address }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(d.icon, fontSize = 20.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.name, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("posledne ${fmt.format(Date(d.last))} • ${d.minRssi} až ${d.maxRssi} dBm", color = Pal.Muted, fontSize = 11.sp)
                }
                Text("${d.samples.size}×", color = Pal.Muted, fontSize = 11.sp)
            }
        }
    }
    open?.let { BtFinderDialog(vm, it) { open = null } }
}

// ============================================================ otvorenie routera + návod na zmenu kanála
private val ROUTER_HINTS = listOf(
    "tp-link" to "Advanced (Rozšírené) → Wireless (Bezdrôtové) → Wireless Settings → Channel",
    "asus" to "Wireless (Bezdrôtová sieť) → General (Všeobecné) → Channel",
    "avm" to "WLAN → Funkkanal (Rádiový kanál) → Funkkanal-Einstellungen",
    "fritz" to "WLAN → Funkkanal (Rádiový kanál)",
    "ubiquiti" to "Settings → WiFi → vyber sieť → Advanced → Channel",
    "mikrotik" to "Wireless → Interfaces → wlan → Frequency (alebo Quick Set)",
    "huawei" to "Wi-Fi settings (Nastavenia Wi-Fi) → Advanced (Rozšírené) → Channel",
    "netgear" to "Advanced → Setup → Wireless Setup → Channel",
    "d-link" to "Setup → Wireless Settings → Manual Setup → Channel",
    "xiaomi" to "Wi-Fi settings → vyber pásmo → Channel"
)

@Composable
private fun RouterHelp(vm: ScanViewModel, best24: Int?, best5: Int?) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val gw = vm.diag.connection?.gateway ?: NetTools.gateway(ctx)
    val vendor = OuiDb.vendor(vm.connDetail?.bssid, true)?.lowercase()
    val hint = vendor?.let { v -> ROUTER_HINTS.firstOrNull { v.contains(it.first) }?.second }
    var guide by remember { mutableStateOf(false) }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill("🌐 Otvoriť nastavenia routera", false, Pal.Accent) {
            gw?.let { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$it")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        }
        Pill(if (guide) "▲ Návod" else "📖 Návod", guide, Pal.Accent2) { guide = !guide }
    }
    if (gw == null) {
        Text("Pripoj sa k Wi-Fi sieti – adresa routera sa zistí automaticky.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    } else {
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Adresa routera: $gw", color = Pal.Muted, fontSize = 12.sp)
            Spacer(Modifier.width(8.dp))
            Pill("📋", false, Pal.Muted) { clipboard.setText(AnnotatedString(gw)) }
        }
    }
    if (guide) {
        Spacer(Modifier.height(8.dp))
        val ch24 = best24?.let { "$it" } ?: "1, 6 alebo 11"
        val ch5 = best5?.let { "$it" } ?: "36 – 48"
        val steps = buildList {
            add("Otvor ${gw?.let { "http://$it" } ?: "adresu routera"} v prehliadači a prihlás sa. Meno a heslo bývajú na štítku routera (často admin).")
            add(hint?.let { "Menu pre tvoj router: $it." } ?: "V menu nájdi Wi-Fi / Wireless / WLAN a nastavenia rádia alebo pásma.")
            add("Pásmo 2,4 GHz: nastav kanál $ch24 a šírku kanála 20 MHz.")
            add("Pásmo 5 GHz: nastav kanál $ch5 (šírka 40 alebo 80 MHz podľa okolia).")
            add("Ulož zmeny. Wi-Fi sa na chvíľu reštartuje, telefón sa odpojí – pripoj sa znova a skontroluj analyzátor.")
            add("Tip: automatický kanál v husto obsadenom okolí často nevyberá najlepšie.")
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Pal.Surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            steps.forEachIndexed { i, t ->
                Row {
                    Text("${i + 1}.", color = Pal.Accent2, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
                    Text(t, color = Pal.Text, fontSize = 13.sp)
                }
            }
        }
    }
    Text("Aplikácia kanál nezmení – zmeníš ho v routeri.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
}
