package com.example.wifimanager.ui

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.scan.GattBrowser
import com.example.wifimanager.scan.GattServiceInfo
import kotlinx.coroutines.delay

/** „Nájdi zariadenie": pípanie a farba podľa sily signálu + graf RSSI. */
@Composable
fun BtFinderDialog(vm: ScanViewModel, address: String, onClose: () -> Unit) {
    val dev = vm.btDevices.firstOrNull { it.address == address }
    val seen = vm.btSeen[address]
    var sound by remember { mutableStateOf(true) }
    val sm = seen?.samples?.takeLast(3)?.map { it.dbm }?.average()?.toInt() ?: dev?.rssi
    val rssiNow by rememberUpdatedState(sm)
    val soundNow by rememberUpdatedState(sound)
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }
    LaunchedEffect(Unit) {
        while (true) {
            val r = rssiNow
            if (r == null) { delay(1000); continue }
            if (soundNow) tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
            delay(when { r >= -50 -> 150L; r >= -60 -> 300L; r >= -70 -> 600L; r >= -80 -> 1000L; else -> 1600L })
        }
    }
    val (word, color) = when {
        sm == null -> "Zariadenie sa nezachytáva" to Pal.Muted
        sm >= -55 -> "🔥 Horúco – je hneď pri tebe" to Pal.Good
        sm >= -65 -> "Teplo – si blízko" to Pal.Good
        sm >= -75 -> "Vlažno – skús iným smerom" to Pal.Warn
        else -> "❄️ Zima – je ďaleko" to Pal.Bad
    }
    val size by animateDpAsState((70 + ((sm ?: -100) + 100).coerceIn(0, 60) / 60f * 130).dp, tween(500), label = "finder")

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Pal.Bg) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Pill("← Späť", false, Pal.Accent, onClose)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${dev?.kindIcon ?: seen?.icon ?: "🔵"} ${dev?.name ?: seen?.name ?: address}", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(address, color = Pal.Muted, fontSize = 12.sp)
                    }
                    Pill(if (sound) "🔊" else "🔇", sound, Pal.Accent2) { sound = !sound }
                }
                Spacer(Modifier.height(24.dp))
                Box(Modifier.height(210.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.3f)), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(size * 0.6f).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                            Text(sm?.let { "$it" } ?: "–", color = Pal.Bg, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        }
                    }
                }
                Text(word, color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                dev?.distanceM?.let { Text("≈ %.1f m".format(it), color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
                Spacer(Modifier.height(16.dp))
                seen?.let { s ->
                    GlassCard {
                        Text("Signál v čase", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(Modifier.height(6.dp))
                        MiniChart(listOf(s.samples.takeLast(120).map { it.dbm.toDouble() } to Pal.Accent2), -100.0, -30.0, "dBm", 110.dp)
                        Text("Min ${s.minRssi} • max ${s.maxRssi} dBm • ${s.samples.size} meraní", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                Text("Pohybuj sa a sleduj, ako sa mení farba a rýchlosť pípania. Zariadenie musí vysielať (zapnuté, v dosahu). Pri zmene adresy zariadenia sa sledovanie preruší.",
                    color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}

/** Prehliadač GATT služieb a hodnôt (zariadenie sa pripojí a prečíta čitateľné vlastnosti). */
@Composable
fun GattDialog(address: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var services by remember { mutableStateOf<List<GattServiceInfo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(address) { GattBrowser(ctx).inspect(address) { s, e -> services = s; error = e } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Pal.Bg) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill("← Späť", false, Pal.Accent, onClose)
                    Spacer(Modifier.width(12.dp))
                    Text("🧬 GATT služby", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                Text(address, color = Pal.Muted, fontSize = 12.sp)
                if (services == null && error == null) {
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = Pal.Accent2, trackColor = Pal.Surface)
                    Text("Pripájam sa a čítam služby (môže trvať až 25 s)…", color = Pal.Muted, fontSize = 12.sp)
                }
                error?.let { AlertCard("Nepodarilo sa", it, Pal.Warn) }
                services?.forEach { s ->
                    GlassCard {
                        Text(s.name ?: "Služba", color = Pal.Accent2, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(s.uuid, color = Pal.Muted, fontSize = 10.sp)
                        s.chars.forEach { c ->
                            Column(Modifier.padding(top = 8.dp)) {
                                Text(c.name ?: c.uuid.take(8), color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(c.props.ifEmpty { "–" }, color = Pal.Muted, fontSize = 11.sp)
                                c.value?.let { Text(it, color = Pal.Good, fontSize = 12.sp) }
                            }
                        }
                    }
                }
                if (services?.isEmpty() == true) Text("Zariadenie nezverejnilo žiadne služby.", color = Pal.Muted, fontSize = 13.sp)
            }
        }
    }
}
