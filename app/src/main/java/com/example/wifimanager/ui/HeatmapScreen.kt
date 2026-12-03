package com.example.wifimanager.ui

import android.graphics.Paint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.data.HeatPoint
import com.example.wifimanager.data.HeatStore

private fun heatColor(r: Int) = when {
    r >= -55 -> Color(0xFF34D399)
    r >= -65 -> Color(0xFFA3E635)
    r >= -75 -> Color(0xFFFBBF24)
    else -> Color(0xFFF87171)
}

@Composable
fun HeatmapCard(vm: ScanViewModel) {
    var open by remember { mutableStateOf(false) }
    GlassCard {
        CardTitle("🔥 Heatmapa signálu", "Zmeraj signál po byte a nájdi mŕtve zóny") {
            Pill("Otvoriť", false, Pal.Accent2) { open = true }
        }
        Text("Nahraj pôdorys (fotka alebo obrázok), stoj na miestach a klepaj na plán. Aplikácia zaznamená signál siete a vyfarbí mapu.", color = Pal.Muted, fontSize = 12.sp)
    }
    if (open) HeatmapDialog(vm) { open = false }
}

@Composable
private fun HeatmapDialog(vm: ScanViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { HeatStore(ctx) }
    var points by remember { mutableStateOf(store.load()) }
    var plan by remember { mutableStateOf(store.loadPlan()) }
    var ssid by remember { mutableStateOf(vm.connDetail?.ssid ?: vm.rawAps.maxByOrNull { it.level }?.ssid ?: "") }
    var msg by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) plan = store.importPlan(ctx, uri) ?: plan.also { msg = "Obrázok sa nepodarilo načítať." }
    }
    val ssids = remember(vm.rawAps, vm.connDetail) {
        (listOfNotNull(vm.connDetail?.ssid) + vm.rawAps.sortedByDescending { it.level }.map { it.ssid }).filter { it != "(skrytá sieť)" }.distinct().take(8)
    }
    fun currentRssi(): Pair<Int, String>? {
        val c = vm.connDetail
        if (c != null && c.ssid == ssid) return c.rssi to c.bssid
        return vm.rawAps.filter { it.ssid == ssid }.maxByOrNull { it.level }?.let { it.level to it.bssid }
    }
    val shown = points.filter { it.ssid == ssid }
    val bmp = remember(plan) { plan?.asImageBitmap() }
    val label = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111111.toInt(); textAlign = Paint.Align.CENTER; isFakeBoldText = true } }

    // obdĺžnik, v ktorom je pôdorys vykreslený (normalizované súradnice 0..1 sa mapujú naň)
    fun fit(w: Float, h: Float): Pair<Offset, Size> {
        val iw = bmp?.width?.toFloat() ?: w; val ih = bmp?.height?.toFloat() ?: h
        val s = minOf(w / iw, h / ih)
        val sz = Size(iw * s, ih * s)
        return Offset((w - sz.width) / 2, (h - sz.height) / 2) to sz
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Pal.Bg) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("← Späť", false, Pal.Accent, onClose)
                    Pill("🖼 Pôdorys", false, Pal.Accent2) { picker.launch("image/*") }
                    Pill("🗑 Body", false, Pal.Bad) { points = points.filter { it.ssid != ssid }; store.save(points) }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ssids) { s -> Pill(s, ssid == s, Pal.Accent) { ssid = s } }
                }
                Canvas(
                    Modifier.fillMaxWidth().weight(1f).background(Pal.Surface)
                        .pointerInput(ssid, bmp, points) {
                            detectTapGestures(
                                onTap = { tap ->
                                    val (o, sz) = fit(size.width.toFloat(), size.height.toFloat())
                                    val nx = (tap.x - o.x) / sz.width; val ny = (tap.y - o.y) / sz.height
                                    if (nx in 0f..1f && ny in 0f..1f) {
                                        val m = currentRssi()
                                        if (m == null) msg = "Sieť „$ssid“ sa nezachytáva. Spusti sken a skús znova."
                                        else {
                                            points = points + HeatPoint(nx, ny, m.first, ssid, m.second, System.currentTimeMillis())
                                            store.save(points); msg = "Uložené: ${m.first} dBm"
                                        }
                                    }
                                },
                                onLongPress = { tap ->
                                    val (o, sz) = fit(size.width.toFloat(), size.height.toFloat())
                                    val near = points.filter { it.ssid == ssid }.minByOrNull {
                                        (Offset(o.x + it.x * sz.width, o.y + it.y * sz.height) - tap).getDistance()
                                    }
                                    if (near != null) { points = points - near; store.save(points); msg = "Bod odstránený" }
                                }
                            )
                        }
                ) {
                    val (o, sz) = fit(size.width, size.height)
                    if (bmp != null) {
                        drawImage(bmp, dstOffset = IntOffset(o.x.toInt(), o.y.toInt()), dstSize = IntSize(sz.width.toInt(), sz.height.toInt()))
                    } else {
                        for (i in 0..10) {
                            drawLine(Color.White.copy(alpha = 0.06f), Offset(sz.width * i / 10, 0f), Offset(sz.width * i / 10, sz.height))
                            drawLine(Color.White.copy(alpha = 0.06f), Offset(0f, sz.height * i / 10), Offset(sz.width, sz.height * i / 10))
                        }
                    }
                    val rad = 0.16f * minOf(sz.width, sz.height)
                    shown.forEach { p ->
                        val c = Offset(o.x + p.x * sz.width, o.y + p.y * sz.height)
                        val col = heatColor(p.rssi)
                        drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.55f), col.copy(alpha = 0f)), center = c, radius = rad), rad, c)
                    }
                    shown.forEach { p ->
                        val c = Offset(o.x + p.x * sz.width, o.y + p.y * sz.height)
                        drawCircle(Color.White, 13.dp.toPx(), c)
                        drawCircle(heatColor(p.rssi), 11.dp.toPx(), c)
                        label.textSize = 9.sp.toPx()
                        drawContext.canvas.nativeCanvas.drawText("${p.rssi}", c.x, c.y + 3.dp.toPx(), label)
                    }
                }
                val dead = shown.count { it.rssi < -75 }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("> −55" to -50, "−55…−65" to -60, "−65…−75" to -70, "< −75" to -85).forEach { (t, v) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).background(heatColor(v), androidx.compose.foundation.shape.CircleShape))
                            Spacer(Modifier.width(4.dp)); Text(t, color = Pal.Muted, fontSize = 10.sp)
                        }
                    }
                }
                Text(
                    msg ?: if (shown.isEmpty()) "Klepni na plán na mieste, kde stojíš. Dlhé podržanie bodu ho zmaže." else
                        "Bodov: ${shown.size} • priemer ${shown.map { it.rssi }.average().toInt()} dBm • " + if (dead > 0) "⚠️ mŕtve zóny: $dead (pod −75 dBm)" else "✅ bez mŕtvych zón",
                    color = if (dead > 0 && msg == null) Pal.Warn else Pal.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium
                )
                Text("Pre pripojenú sieť sa meria živo, pre ostatné sa použije posledný sken (obnovuje sa každých ~30 s).", color = Pal.Muted, fontSize = 10.sp)
            }
        }
    }
}
