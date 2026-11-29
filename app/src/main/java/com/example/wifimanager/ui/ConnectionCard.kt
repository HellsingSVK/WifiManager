package com.example.wifimanager.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.wifimanager.ScanViewModel
import kotlin.math.max

private const val MAX_SAMPLES = 40

private fun loss(s: List<Double?>) = if (s.isEmpty()) 0 else s.count { it == null } * 100 / s.size
private fun avg(s: List<Double?>) = s.filterNotNull().let { if (it.isEmpty()) null else it.average() }

private fun verdict(gw: List<Double?>, net: List<Double?>): Pair<String, Color>? {
    if (net.size < 4) return null
    val gl = loss(gw); val nl = loss(net)
    return when {
        gw.isNotEmpty() && gl >= 30 ->
            "Problém je medzi telefónom a routerom – slabý signál alebo rušenie WiFi." to Pal.Bad
        nl >= 50 && gl < 20 ->
            "Router odpovedá, ale internet nie – pravdepodobne výpadok u poskytovateľa." to Pal.Bad
        nl >= 10 || gl >= 10 -> "Občasné straty paketov – pripojenie je nestabilné." to Pal.Warn
        (avg(net) ?: 0.0) > 150 -> "Vysoká odozva internetu (nad 150 ms)." to Pal.Warn
        else -> "Pripojenie je v poriadku." to Pal.Good
    }
}

/** Živý test pripojenia: ping na bránu routera vs. 1.1.1.1, straty paketov a verdikt. */
@Composable
fun ConnectionCard(vm: ScanViewModel) {
    val gw = vm.gwSamples
    val net = vm.netSamples
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("📶 Test pripojenia", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Brána: ${vm.gwIp ?: "–"} • DNS: ${vm.dnsServer ?: "–"}", color = Pal.Muted, fontSize = 12.sp)
            }
            Pill(if (vm.pingRunning) "⏹ Zastaviť" else "▶ Spustiť", vm.pingRunning, Pal.Accent2) { vm.togglePing() }
        }
        if (gw.isNotEmpty() || net.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            PingChart(gw, net)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (vm.gwIp != null) Stat("Router", gw, Pal.Accent2)
                Stat("1.1.1.1", net, Pal.Hot)
            }
            vm.dnsResult?.let { Text(it, color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) }
            verdict(gw, net)?.let { (t, c) ->
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.16f)).padding(10.dp)) {
                    Text(t, color = c, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        } else {
            Text(
                "Spusti test a uvidíš odozvu routera a internetu naživo. Rozlíšiš tak, či je problém vo WiFi, alebo vypadol internet.",
                color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun Stat(label: String, s: List<Double?>, color: Color) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(5.dp))
            Text(label, color = Pal.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        val a = avg(s)
        Text("${a?.let { "%.0f ms".format(it) } ?: "–"} • strata ${loss(s)} %", color = Pal.Muted, fontSize = 11.sp)
    }
}

@Composable
private fun PingChart(gw: List<Double?>, net: List<Double?>) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x998A94AD.toInt() } }
    Canvas(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(12.dp)).background(Pal.Surface)) {
        val maxY = max(50.0, (gw + net).filterNotNull().maxOrNull() ?: 0.0) * 1.15
        val w = size.width
        val h = size.height
        listOf(0f, 0.5f, 1f).forEach { f ->
            drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, (h - 1f) * f), Offset(w, (h - 1f) * f))
        }
        paint.textSize = 10.sp.toPx()
        drawContext.canvas.nativeCanvas.drawText("${maxY.toInt()} ms", 6.dp.toPx(), 14.dp.toPx(), paint)

        fun series(s: List<Double?>, color: Color) {
            val path = Path()
            var pen = false
            s.forEachIndexed { i, v ->
                val x = w * i / (MAX_SAMPLES - 1f)
                if (v == null) {
                    pen = false
                    drawCircle(Pal.Bad, 3.dp.toPx(), Offset(x, 5.dp.toPx()))          // stratený paket
                } else {
                    val y = (h - (v / maxY * h)).toFloat().coerceIn(0f, h)
                    if (!pen) { path.moveTo(x, y); pen = true } else path.lineTo(x, y)
                    drawCircle(color, 2.5.dp.toPx(), Offset(x, y))
                }
            }
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        series(gw, Pal.Accent2)
        series(net, Pal.Hot)
    }
}
