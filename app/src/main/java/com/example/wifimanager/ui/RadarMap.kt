package com.example.wifimanager.ui

import android.graphics.Paint
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.wifimanager.model.BtDevice
import com.example.wifimanager.model.Category
import com.example.wifimanager.model.isBluetooth
import com.example.wifimanager.model.WifiNet
import kotlin.math.*

private data class Dot(
    val label: String,
    val bearingDeg: Float,    // svetová strana: 0° = sever, 90° = východ
    val norm: Float,          // 0..1 – vzdialenosť od stredu
    val color: Color,
    val strength: Int,
    val wifi: WifiNet?,
    val bt: BtDevice?
)

/** Odhad vzdialenosti z RSSI (model voľného priestoru – iba orientačne). */
internal fun distanceM(rssi: Int, mhz: Int): Double =
    10.0.pow((27.55 - 20 * log10(mhz.toDouble()) + abs(rssi)) / 20.0).coerceIn(1.0, 60.0)

private fun normOf(d: Double): Float = (0.10 + 0.90 * ln(d) / ln(60.0)).toFloat()

/** Smer Android nepozná, preto je svetová strana stabilná podľa hashu názvu/adresy. */
internal fun angleOf(key: String): Float = ((key.hashCode() and 0x7fffffff) % 360).toFloat()

/** Poloha bodu na obrazovke: hore = smer, ktorým telefón mieri; svetové strany sú fixné voči severu. */
private fun pos(c: Offset, r: Float, bearingDeg: Float, norm: Float, heading: Float): Offset {
    val a = Math.toRadians((bearingDeg - heading).toDouble())
    return Offset(c.x + (sin(a) * r * norm).toFloat(), c.y - (cos(a) * r * norm).toFloat())
}

@Composable
fun RadarMap(
    wifi: List<WifiNet>,
    bt: List<BtDevice>,
    filter: Category?,
    heading: () -> Float,          // čítané až pri kreslení → prekresľuje sa len radar
    onWifi: (WifiNet) -> Unit,
    onBt: (BtDevice) -> Unit
) {
    val dots = remember(wifi, bt, filter) {
        buildList {
            wifi.filter { filter == null || it.category == filter }.forEach {
                add(Dot(it.ssid, angleOf(it.ssid + it.bssid), normOf(distanceM(it.signalDbm, it.frequencyMhz)),
                    it.category.color(), it.signalPercent, it, null))
            }
            if (filter == null || filter.isBluetooth()) bt.filter { d ->
                when (filter) { Category.BT_PAIRED -> d.paired; Category.BT_NEARBY -> !d.paired; else -> true }
            }.forEach { d ->
                d.rssi?.let { r ->
                    add(Dot(d.name, angleOf(d.address), normOf(distanceM(r, 2440)),
                        Pal.Bt, d.signalPercent ?: 0, null, d))
                }
            }
        }
    }

    val inf = rememberInfiniteTransition(label = "radar")
    val sweep by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(4000, easing = LinearEasing)), label = "sweep")
    val density = LocalDensity.current
    val labelPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6E8ECF8.toInt(); textAlign = Paint.Align.CENTER } }
    val ringPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x668A94AD; textAlign = Paint.Align.LEFT } }
    val dirPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true } }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(28.dp))
            .background(Pal.Surface)
            .pointerInput(dots) {
                detectTapGestures { tap ->
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.width / 2f * 0.84f
                    val h = heading()
                    val hit = dots.minByOrNull { (pos(c, r, it.bearingDeg, it.norm, h) - tap).getDistance() }
                    if (hit != null && (pos(c, r, hit.bearingDeg, hit.norm, h) - tap).getDistance() < with(density) { 36.dp.toPx() }) {
                        hit.wifi?.let(onWifi); hit.bt?.let(onBt)
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val h = heading()
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f * 0.84f
            val line = Color.White.copy(alpha = 0.08f)

            // kruhy vzdialeností
            ringPaint.textSize = 10.sp.toPx()
            listOf(3.0, 10.0, 30.0, 60.0).forEach { m ->
                val rr = r * normOf(m)
                drawCircle(line, rr, c, style = Stroke(1.dp.toPx()))
                drawContext.canvas.nativeCanvas.drawText("${m.toInt()} m", c.x + 4.dp.toPx(), c.y - rr + 12.dp.toPx(), ringPaint)
            }
            // osi sever–juh a východ–západ sa otáčajú so svetom
            rotate(-h, pivot = c) {
                drawLine(line, Offset(c.x, c.y - r), Offset(c.x, c.y + r))
                drawLine(line, Offset(c.x - r, c.y), Offset(c.x + r, c.y))
            }

            // otáčajúci sa lúč (obrazovkový efekt)
            rotate(sweep, pivot = c) {
                drawCircle(
                    brush = Brush.sweepGradient(0.78f to Color.Transparent, 1f to Pal.Accent2.copy(alpha = 0.35f), center = c),
                    radius = r, center = c
                )
            }

            // svetové strany
            dirPaint.textSize = 14.sp.toPx()
            listOf(0f to "N", 90f to "E", 180f to "S", 270f to "W").forEach { (b, t) ->
                val p = pos(c, r, b, 1.12f, h)
                dirPaint.color = if (t == "N") 0xFFF87171.toInt() else 0xFF8A94AD.toInt()
                drawContext.canvas.nativeCanvas.drawText(t, p.x, p.y + 5.dp.toPx(), dirPaint)
            }

            // body
            dots.forEach { d ->
                val p = pos(c, r, d.bearingDeg, d.norm, h)
                val rad = (5 + d.strength / 100f * 4).dp.toPx()
                if (d.bt != null) {
                    drawCircle(d.color, rad, p, style = Stroke(2.dp.toPx()))
                } else {
                    drawCircle(d.color.copy(alpha = 0.25f), rad * 2.2f, p)
                    drawCircle(d.color, rad, p)
                }
            }

            // popisky najbližších
            labelPaint.textSize = 11.sp.toPx()
            dots.sortedBy { it.norm }.take(8).forEach { d ->
                val p = pos(c, r, d.bearingDeg, d.norm, h)
                val t = if (d.label.length > 14) d.label.take(13) + "…" else d.label
                drawContext.canvas.nativeCanvas.drawText(t, p.x, p.y + 22.dp.toPx(), labelPaint)
            }

            // stred = ty + značka smeru, ktorým telefón mieri
            drawCircle(Pal.Accent.copy(alpha = 0.3f), 16.dp.toPx(), c)
            drawCircle(Color.White, 6.dp.toPx(), c)
            val tri = Path().apply {
                moveTo(c.x, c.y - r - 22.dp.toPx())
                lineTo(c.x - 7.dp.toPx(), c.y - r - 10.dp.toPx())
                lineTo(c.x + 7.dp.toPx(), c.y - r - 10.dp.toPx())
                close()
            }
            drawPath(tri, Pal.Accent2)
        }
        Text(
            "TY", color = Pal.Muted, fontSize = 9.sp,
            modifier = Modifier.align(Alignment.Center).offset(y = 20.dp)
        )
    }
}

@Composable
fun RadarLegend() {
    Column(Modifier.padding(horizontal = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            listOf(Category.SECURE_WIFI, Category.WEAK_WIFI, Category.OPEN_WIFI, Category.HOTSPOT, Category.BLUETOOTH).forEach {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(it.color()))
                    Spacer(Modifier.width(4.dp))
                    Text(it.chip, color = Pal.Muted, fontSize = 11.sp)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Vzdialenosť sa odhaduje zo sily signálu, preto je len orientačná. Smer Android nezistí, " +
                "takže svetová strana bodu je stabilne rozmiestnená podľa názvu. Pri zapnutom kompase zostávajú " +
                "body fixné voči severu a radar sa otáča s tebou (hore = kam mieri telefón). Klepnutím na bod otvoríš detail.",
            color = Pal.Muted, fontSize = 11.sp
        )
    }
}
