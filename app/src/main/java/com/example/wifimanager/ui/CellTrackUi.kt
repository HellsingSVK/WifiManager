package com.example.wifimanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.data.CellPoint
import org.osmdroid.config.Configuration
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.graphics.Color

private fun rsrpColor(r: Int?) = when {
    r == null -> Pal.Muted
    r >= -80 -> Color(0xFF34D399)
    r >= -90 -> Color(0xFFA3E635)
    r >= -100 -> Color(0xFFFBBF24)
    else -> Color(0xFFF87171)
}

/** Záznam trasy: body na mape vyfarbené podľa RSRP + história zmeny vysielača. */
@Composable
fun CellTrackCard(vm: ScanViewModel) {
    var open by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("d.M. HH:mm:ss", Locale.getDefault()) }
    GlassCard {
        CardTitle("🛰 Záznam trasy a pokrytia", "Body vyfarbené podľa RSRP počas chôdze / jazdy") {
            Pill(if (vm.trackOn) "⏹ Zastaviť" else "● Nahrávať", vm.trackOn, Pal.Accent2) { vm.toggleTrack() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("🗺 Mapa trasy (${vm.cellPoints.size})", false, Pal.Accent) { open = true }
            if (vm.cellPoints.isNotEmpty() || vm.cellChanges.isNotEmpty()) Pill("🗑 Vymazať", false, Pal.Bad) { vm.clearTrack() }
        }
        if (vm.trackOn) Text("Nahrávam – body sa ukladajú po ~15 m alebo každých 20 s. Vyžaduje GPS polohu a otvorenú aplikáciu.", color = Pal.Accent2, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(10.dp))
        Text("Zmeny vysielača", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        if (vm.cellChanges.isEmpty()) Text("Zatiaľ sa vysielač nezmenil.", color = Pal.Muted, fontSize = 12.sp)
        vm.cellChanges.take(10).forEach { c ->
            Column(Modifier.padding(top = 5.dp)) {
                Text("${fmt.format(Date(c.t))} • ${c.from ?: "?"} → ${c.to ?: "?"}", color = Pal.Text, fontSize = 12.sp)
                Text("${c.band ?: "–"} • ${c.rsrp?.let { "$it dBm" } ?: "–"}", color = Pal.Muted, fontSize = 11.sp)
            }
        }
    }
    if (open) TrackMapDialog(vm.cellPoints) { open = false }
}

@Composable
private fun TrackMapDialog(points: List<CellPoint>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val map = remember {
        Configuration.getInstance().apply {
            userAgentValue = USER_AGENT
            osmdroidBasePath = File(ctx.cacheDir, "osmdroid4")
            osmdroidTileCache = File(ctx.cacheDir, "osmdroid4/tiles")
        }
        MapView(ctx).apply {
            setTileSource(ESRI_TOPO)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(16.0)
        }
    }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) { Lifecycle.Event.ON_RESUME -> map.onResume(); Lifecycle.Event.ON_PAUSE -> map.onPause(); else -> {} }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); map.onDetach() }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Pal.Bg) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill("← Späť", false, Pal.Accent, onClose)
                    Spacer(Modifier.width(12.dp))
                    Text("Pokrytie podľa RSRP", color = Pal.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                AndroidView(
                    factory = { map },
                    modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)),
                    update = { m ->
                        m.overlays.clear()
                        val step = (points.size / 1200).coerceAtLeast(1)
                        points.filterIndexed { i, _ -> i % step == 0 }.forEach { p ->
                            m.overlays.add(Marker(m).apply {
                                position = GeoPoint(p.lat, p.lon)
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                                icon = dot(ctx, rsrpColor(p.rsrp).toArgb(), 14)
                                title = "${p.rsrp ?: "–"} dBm • ${p.band ?: p.tech}"
                            })
                        }
                        m.overlays.add(CopyrightOverlay(ctx).apply { setTextColor(0xFFFFFFFF.toInt()) })
                        if (m.tag == null && points.isNotEmpty()) {
                            m.controller.setCenter(GeoPoint(points.last().lat, points.last().lon)); m.tag = true
                        }
                        m.invalidate()
                    }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("> −80" to -70, "−80…−90" to -85, "−90…−100" to -95, "< −100" to -110).forEach { (t, v) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).then(Modifier), contentAlignment = Alignment.Center) {
                                Surface(color = rsrpColor(v), modifier = Modifier.fillMaxSize()) { }
                            }
                            Spacer(Modifier.width(4.dp)); Text(t, color = Pal.Muted, fontSize = 10.sp)
                        }
                    }
                }
                if (points.isEmpty()) Text("Zatiaľ žiadne body – spusti nahrávanie a pohybuj sa.", color = Pal.Muted, fontSize = 12.sp)
            }
        }
    }
}
