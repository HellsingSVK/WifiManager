package com.example.wifimanager.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.wifimanager.BuildConfig
import com.example.wifimanager.model.SavedPoint
import com.example.wifimanager.model.SecurityLevel
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos

// User-Agent sa skladá automaticky: applicationId/verzia (kontakt). Kontakt nastav v gradle.properties (appContact=...).
private val USER_AGENT = "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME} (${BuildConfig.CONTACT})"

/** Satelitné snímky Esri World Imagery – bez API kľúča (poradie v URL je z/y/x). */
private val ESRI_SAT = object : OnlineTileSourceBase(
    "EsriSat", 0, 19, 256, ".jpg",
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"),
    "Tiles © Esri – Esri, Maxar, Earthstar Geographics"
) {
    override fun getTileURLString(pMapTileIndex: Long): String =
        baseUrl + MapTileIndex.getZoom(pMapTileIndex) + "/" +
            MapTileIndex.getY(pMapTileIndex) + "/" + MapTileIndex.getX(pMapTileIndex)
}

/** Tmavé mapové dlaždice CARTO (dáta © OpenStreetMap contributors, © CARTO). */
private val CARTO_DARK = XYTileSource(
    "CartoDark", 0, 20, 256, ".png",
    arrayOf(
        "https://a.basemaps.cartocdn.com/dark_all/",
        "https://b.basemaps.cartocdn.com/dark_all/",
        "https://c.basemaps.cartocdn.com/dark_all/"
    ),
    "© OpenStreetMap contributors © CARTO"
)

private val STYLE_NAMES = listOf("🛰 Satelit", "🌙 Tmavá", "🗺 Štandardná")

private fun dot(ctx: Context, color: Int, sizeDp: Int): Drawable {
    val d = ctx.resources.displayMetrics.density
    val px = (sizeDp * d).toInt()
    return GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke((2 * d).toInt(), 0xFFFFFFFF.toInt())
        setSize(px, px)
    }
}

/**
 * Poloha bodu = miesto, kde sa zachytil najsilnejší signál, posunuté o odhadnutú
 * vzdialenosť (z RSSI) v stabilnom smere – inak by sa všetky body prekrývali na jednom mieste.
 */
private fun displayPos(p: SavedPoint): GeoPoint {
    val d = distanceM(p.signalDbm, p.freq)
    val a = Math.toRadians(angleOf(p.key).toDouble())
    val dLat = d * cos(a) / 111_320.0
    val dLon = d * kotlin.math.sin(a) / (111_320.0 * cos(Math.toRadians(p.lat)))
    return GeoPoint(p.lat + dLat, p.lon + dLon)
}

/** Mapa (satelit / tmavá / OpenStreetMap) s uloženými WiFi a Bluetooth bodmi a tvojou polohou. */
@Composable
fun NetworkMap(points: List<SavedPoint>, me: Location?, onPoint: (SavedPoint) -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    val mapView = remember {
        Configuration.getInstance().apply {
            userAgentValue = USER_AGENT
            osmdroidBasePath = File(ctx.cacheDir, "osmdroid2")
            osmdroidTileCache = File(ctx.cacheDir, "osmdroid2/tiles")
        }
        MapView(ctx).apply {
            setTileSource(ESRI_SAT)
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(18.0)
            setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
        }
    }

    var style by remember { mutableStateOf(0) }          // 0 satelit, 1 tmavá, 2 OSM
    val applied = remember { intArrayOf(0) }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); mapView.onDetach() }
    }

    Box(Modifier.fillMaxWidth().height(460.dp).clip(RoundedCornerShape(28.dp)).background(Pal.Surface)) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize(),
            update = { map ->
                if (applied[0] != style) {
                    when (style) {
                        0 -> { map.setTileSource(ESRI_SAT); map.overlayManager.tilesOverlay.setColorFilter(null) }
                        1 -> { map.setTileSource(CARTO_DARK); map.overlayManager.tilesOverlay.setColorFilter(null) }
                        else -> {
                            map.setTileSource(TileSourceFactory.MAPNIK)
                            map.overlayManager.tilesOverlay.setColorFilter(TilesOverlay.INVERT_COLORS)
                        }
                    }
                    applied[0] = style
                }
                map.overlays.clear()
                points.forEach { p ->
                    map.overlays.add(Marker(map).apply {
                        position = displayPos(p)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        icon = dot(ctx, p.category.color().toArgb(), 22)
                        title = p.ssid
                        setOnMarkerClickListener { _, _ -> onPoint(p); true }
                    })
                }
                me?.let {
                    map.overlays.add(Marker(map).apply {
                        position = GeoPoint(it.latitude, it.longitude)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        icon = dot(ctx, Pal.Accent.toArgb(), 18)
                        title = "Ty"
                        setOnMarkerClickListener { _, _ -> true }
                    })
                }
                map.overlays.add(CopyrightOverlay(ctx).apply { setTextColor(0xFFFFFFFF.toInt()) })
                if (map.tag == null) {
                    val first = me?.let { GeoPoint(it.latitude, it.longitude) }
                        ?: points.firstOrNull()?.let { displayPos(it) }
                    if (first != null) {
                        map.controller.setZoom(18.0)
                        map.controller.setCenter(first)
                        map.tag = true
                    }
                }
                map.invalidate()
            }
        )
        Text(
            "${points.size} bodov", color = Pal.Text, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                .clip(RoundedCornerShape(10.dp)).background(Pal.Bg.copy(alpha = 0.75f))
                .padding(horizontal = 10.dp, vertical = 5.dp)
        )
        Text(
            STYLE_NAMES[style], color = Pal.Text, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                .clip(RoundedCornerShape(10.dp)).background(Pal.Bg.copy(alpha = 0.75f))
                .clickable { style = (style + 1) % STYLE_NAMES.size }
                .padding(horizontal = 10.dp, vertical = 5.dp)
        )
        Box(
            Modifier.align(Alignment.BottomEnd).padding(12.dp).size(48.dp)
                .clip(RoundedCornerShape(16.dp)).background(Pal.Accent)
                .clickable {
                    me?.let {
                        mapView.controller.setZoom(18.0)
                        mapView.controller.animateTo(GeoPoint(it.latitude, it.longitude))
                    }
                },
            contentAlignment = Alignment.Center
        ) { Text("📍", fontSize = 22.sp) }
    }
}

@Composable
fun MapFooter(count: Int, accuracy: Float?, onClear: () -> Unit) {
    Column(Modifier.padding(horizontal = 4.dp)) {
        Text(
            if (accuracy != null)
                "Poloha: presnosť ±${accuracy.toInt()} m. Body ukazujú, kde si zachytil najsilnejší signál " +
                    "WiFi alebo Bluetooth zariadenia; vzdialenosť od teba je odhad zo sily signálu, takže poloha je približná. " +
                    "Prechádzaním okolím sa mapa dopĺňa."
            else
                "Čakám na GPS polohu – zapni polohu v telefóne a choď von alebo k oknu. Body sa uložia hneď po získaní polohy.",
            color = Pal.Muted, fontSize = 11.sp
        )
        Text(
            "Dlaždice mapy vyžadujú internet. História sa ukladá len v tvojom telefóne.",
            color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)
        )
        if (count > 0) {
            Spacer(Modifier.height(8.dp))
            Pill("🗑 Vymazať históriu ($count)", false, Pal.Bad, onClear)
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(104.dp))
        Text(value, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun PointDialog(p: SavedPoint, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val color = if (p.isBt) Pal.Bt else when (p.level) {
        SecurityLevel.SECURE -> Pal.Good
        SecurityLevel.WEAK -> Pal.Warn
        SecurityLevel.OPEN -> Pal.Bad
    }
    val whenText = SimpleDateFormat("d.M.yyyy HH:mm", Locale.getDefault()).format(Date(p.time))
    val pos = displayPos(p)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Pal.Surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text(p.ssid, color = Pal.Text, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Box(Modifier.padding(bottom = 8.dp)) { Badge(if (p.isBt) "Bluetooth • ${p.security}" else p.security, color) }
                Line("Najsilnejší signál", "${p.signalDbm} dBm (~${distanceM(p.signalDbm, p.freq).toInt()} m)")
                Line("Zachytené", whenText)
                Line("Odhad polohy", "%.5f, %.5f".format(pos.latitude, pos.longitude))
                if (p.isBt) Line("Adresa", p.address)
                if (p.hotspot) Line("Typ", "Pravdepodobne mobilný hotspot")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val uri = Uri.parse("geo:${pos.latitude},${pos.longitude}?q=${pos.latitude},${pos.longitude}(${Uri.encode(p.ssid)})")
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) { Text("Navigovať", color = Pal.Accent, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zavrieť", color = Pal.Muted) } }
    )
}

@Composable
fun ClearDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Pal.Surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Vymazať históriu?", color = Pal.Text, fontWeight = FontWeight.Bold) },
        text = { Text("Všetky uložené body sa natrvalo odstránia z telefónu.", color = Pal.Muted) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text("Vymazať", color = Pal.Bad, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zrušiť", color = Pal.Muted) } }
    )
}
