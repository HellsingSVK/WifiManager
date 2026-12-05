package com.example.wifimanager.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.analysis.ChannelAnalyzer
import kotlinx.coroutines.delay

/** Farebná škála intenzity: tmavá → modrá → tyrkys → žltá → červená. */
private fun heat(v: Int): Color {
    val stops = listOf(0 to Color(0xFF0B1220), 25 to Color(0xFF2563EB), 50 to Color(0xFF22D3EE), 75 to Color(0xFFFBBF24), 100 to Color(0xFFF87171))
    val x = v.coerceIn(0, 100)
    for (i in 1 until stops.size) {
        if (x <= stops[i].first) {
            val (a, ca) = stops[i - 1]; val (b, cb) = stops[i]
            return lerp(ca, cb, (x - a) / (b - a).toFloat())
        }
    }
    return stops.last().second
}

/** Vodopádový graf zaťaženia kanálov za posledných 5 minút (nárazové rušenie je vidieť ako jasné pruhy). */
@Composable
fun WaterfallCard(vm: ScanViewModel) {
    var band by remember { mutableStateOf(0) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vm.waterfallOn) { while (vm.waterfallOn) { now = System.currentTimeMillis(); delay(1000) } }
    val rows = vm.waterfall
    val window = 300_000L
    val channels: List<Int> = if (band == 0) (1..13).toList() else ChannelAnalyzer.ALL_5
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCE8ECF8.toInt(); textAlign = Paint.Align.CENTER } }

    // nárazové rušenie: kanál, ktorého intenzita v čase kolíše o ≥ 30
    val bursts = if (rows.size >= 4) channels.indices.mapNotNull { c ->
        val v = rows.map { (if (band == 0) it.i24 else it.i5).getOrElse(c) { 0 } }
        val spread = v.max() - v.min()
        if (spread >= 30) channels[c] to spread else null
    }.sortedByDescending { it.second }.take(3) else emptyList()

    GlassCard {
        CardTitle("🌊 Spektrálny vodopád", "Zaťaženie kanálov za posledných 5 minút") {
            Pill(if (vm.waterfallOn) "⏹ Zastaviť" else "▶ Sledovať", vm.waterfallOn, Pal.Accent2) { vm.toggleWaterfall() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("2,4 GHz", band == 0, Pal.Accent) { band = 0 }
            Pill("5 GHz", band == 1, Pal.Accent) { band = 1 }
            if (rows.isNotEmpty()) Pill("🗑", false, Pal.Bad) { vm.clearWaterfall() }
        }
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)).background(Pal.Surface)) {
            val left = 34.dp.toPx(); val bottom = size.height - 16.dp.toPx()
            val plotW = size.width - left
            val n = channels.size
            val cw = plotW / n
            val t = now
            rows.forEachIndexed { i, r ->
                val t1 = rows.getOrNull(i + 1)?.t ?: t                      // pruh platí do ďalšieho skenu
                val yTop = (bottom * (t - t1) / window).coerceIn(0f, bottom)
                val yBot = (bottom * (t - r.t) / window).coerceIn(0f, bottom)
                if (yBot > yTop) {
                    val vals = if (band == 0) r.i24 else r.i5
                    for (c in 0 until n) {
                        drawRect(heat(vals.getOrElse(c) { 0 }), Offset(left + c * cw, yTop), Size(cw + 0.5f, yBot - yTop))
                    }
                }
            }
            // osi
            paint.textSize = 9.sp.toPx()
            for (m in 0..5) {
                val y = bottom * m / 5f
                drawLine(Color.White.copy(alpha = 0.10f), Offset(left, y), Offset(size.width, y))
                drawContext.canvas.nativeCanvas.drawText(if (m == 0) "teraz" else "−$m m", 16.dp.toPx(), y + 10.dp.toPx(), paint)
            }
            channels.forEachIndexed { c, ch ->
                if (band == 0 || ch in listOf(36, 48, 64, 100, 116, 132, 149, 165))
                    drawContext.canvas.nativeCanvas.drawText("$ch", left + (c + 0.5f) * cw, size.height - 4.dp.toPx(), paint)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("nízke", color = Pal.Muted, fontSize = 10.sp)
            Spacer(Modifier.width(6.dp))
            Row(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(50))) {
                for (v in 0..20) Box(Modifier.weight(1f).fillMaxHeight().background(heat(v * 5)))
            }
            Spacer(Modifier.width(6.dp))
            Text("vysoké", color = Pal.Muted, fontSize = 10.sp)
        }
        if (bursts.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            AlertCard(
                "⚡ Nárazové rušenie",
                bursts.joinToString(" • ") { "kanál ${it.first} (kolíše o ${it.second} %)" } +
                    ". Môže ísť o mikrovlnku, bezdrôtovú kameru, bluetooth alebo router suseda pri záťaži.",
                Pal.Warn
            )
        }
        Text(
            if (rows.isEmpty()) "Spusti sledovanie – nový riadok pribudne po každom skene Wi-Fi."
            else "Riadkov: ${rows.size}. Nový riadok pribudne po každom skene (Android ich povoľuje asi raz za 20–30 s). " +
                "Pre jemnejšie sledovanie vypni v Možnostiach pre vývojárov „Obmedzenie vyhľadávania Wi-Fi“.",
            color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
        )
    }
}
