package com.example.wifimanager.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.analysis.CellData

private fun rsrp(v: Int?): Pair<String, Color>? = v?.let {
    when { it >= -80 -> "Výborný" to Pal.Good; it >= -90 -> "Dobrý" to Pal.Good; it >= -100 -> "Slabší" to Pal.Warn; else -> "Zlý" to Pal.Bad }
}
private fun rsrq(v: Int?): Pair<String, Color>? = v?.let {
    when { it >= -10 -> "Dobrá" to Pal.Good; it >= -15 -> "Stredná" to Pal.Warn; else -> "Zlá" to Pal.Bad }
}
private fun sinr(v: Int?): Pair<String, Color>? = v?.let {
    when { it >= 20 -> "Výborný" to Pal.Good; it >= 13 -> "Dobrý" to Pal.Good; it >= 0 -> "Stredný" to Pal.Warn; else -> "Zlý" to Pal.Bad }
}

/** Záložka „Mobil": kvalita signálu operátora, bunka, pásmo a porovnanie Wi-Fi vs. mobilné dáta. */
fun LazyListScope.mobileSection(vm: ScanViewModel) {
    item(key = "mob-head") { MobileHeader(vm) }
    val snap = vm.mobileSnap
    val primary = snap?.cells?.firstOrNull()
    if (primary != null) {
        item(key = "mob-signal") { SignalMetrics(primary) }
        item(key = "mob-cell") { CellCard(primary) }
        val others = snap.cells.drop(1)
        if (others.isNotEmpty()) item(key = "mob-others") {
            GlassCard {
                Text("Ďalšie bunky (${others.size})", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                others.take(8).forEach { c ->
                    Text("${c.tech} • ${c.bandText ?: "?"} • PCI ${c.pci ?: "–"} • ${c.rsrp ?: "–"} dBm" + if (c.registered) " • pripojená" else "",
                        color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
    item(key = "mob-track") { CellTrackCard(vm) }
    item(key = "mob-compare") { CompareCard(vm) }
    item(key = "mob-ip") { PublicIpCard(vm, viaWifi = false) }
}

@Composable
private fun MobileHeader(vm: ScanViewModel) {
    val ctx = LocalContext.current
    var phoneOk by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        phoneOk = ok
        vm.stopMobile(); vm.startMobile()       // znovu zaregistruje sledovanie 5G NSA
    }
    val s = vm.mobileSnap
    GlassCard {
        Text("📶 Mobilná sieť", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        if (s == null) {
            Text("Načítavam…", color = Pal.Muted, fontSize = 13.sp)
        } else {
            Text(s.connection, color = Pal.Accent2, fontWeight = FontWeight.Bold, fontSize = 26.sp)
            Text(
                (s.operator ?: "Operátor neznámy") + (s.mccMnc?.let { " • $it" } ?: "") + if (s.roaming) " • roaming" else "",
                color = Pal.Muted, fontSize = 13.sp
            )
            s.note?.let { Text("⚠️ $it", color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
        }
        if (!phoneOk) {
            Spacer(Modifier.height(8.dp))
            Pill("Povoliť „Stav telefónu“", false, Pal.Accent) { launcher.launch(Manifest.permission.READ_PHONE_STATE) }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, unit: String, rating: Pair<String, Color>?, hint: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(hint, color = Pal.Muted, fontSize = 11.sp)
        }
        Text("$value $unit", color = Pal.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        rating?.let { Spacer(Modifier.width(8.dp)); Badge(it.first, it.second) }
    }
}

@Composable
private fun SignalMetrics(c: CellData) {
    GlassCard {
        Text("📊 Kvalita signálu (${c.tech})", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        Metric("RSRP", c.rsrp?.toString() ?: "–", "dBm", rsrp(c.rsrp), "sila signálu")
        Metric("RSRQ", c.rsrq?.toString() ?: "–", "dB", rsrq(c.rsrq), "kvalita signálu")
        Metric("SINR", c.sinr?.toString() ?: "–", "dB", sinr(c.sinr), "odstup od rušenia")
        c.level?.let {
            LinearProgressIndicator(progress = { it / 4f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                color = Pal.Accent2, trackColor = Pal.Surface)
            Text("Úroveň v systéme: $it / 4", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(110.dp))
        Text(value, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CellCard(c: CellData) {
    GlassCard {
        Text("🗼 Vysielač", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(6.dp))
        Line("Cell ID", c.cellId ?: "–")
        Line("PCI / TAC", "${c.pci ?: "–"} / ${c.tac ?: "–"}")
        Line("Pásmo", c.bandText ?: "–")
        Line("ARFCN", c.arfcn?.toString() ?: "–")
        Line("Frekvencia", c.freqMhz?.let { "%.1f MHz".format(it) } ?: "–")
        c.timingAdvance?.let { Line("Timing advance", "$it") }
    }
}

@Composable
private fun CompareCard(vm: ScanViewModel) {
    val c = vm.compare
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("⚖️ Wi-Fi vs. mobilné dáta", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Spotrebuje desiatky MB dát", color = Pal.Muted, fontSize = 12.sp)
            }
            Pill(if (c.running) "⏹ Zastaviť" else "▶ Porovnať", c.running, Pal.Accent2) { vm.runCompare() }
        }
        if (c.running) {
            Spacer(Modifier.height(8.dp))
            Text("${c.phase} ${if (c.liveMbps > 0) "%.1f Mb/s".format(c.liveMbps) else ""}", color = Pal.Accent2, fontSize = 13.sp)
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp), color = Pal.Accent2, trackColor = Pal.Surface)
        }
        if (c.wifiMbps != null || c.mobMbps != null) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("Wi-Fi", color = Pal.Accent2, fontWeight = FontWeight.SemiBold)
                    Text(c.wifiMbps?.let { "%.1f Mb/s".format(it) } ?: "nepripojený", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(c.wifiPingMs?.let { "%.0f ms".format(it) } ?: "", color = Pal.Muted, fontSize = 12.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Mobil", color = Pal.Hot, fontWeight = FontWeight.SemiBold)
                    Text(c.mobMbps?.let { "%.1f Mb/s".format(it) } ?: "…", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(c.mobPingMs?.let { "%.0f ms".format(it) } ?: "", color = Pal.Muted, fontSize = 12.sp)
                }
            }
            val w = c.wifiMbps; val m = c.mobMbps
            if (w != null && m != null && !c.running) {
                val (txt, col) = when {
                    w > m * 1.15 -> "Wi-Fi je rýchlejšie (≈ ${"%.0f".format((w / m - 1) * 100)} %)." to Pal.Good
                    m > w * 1.15 -> "Mobilné dáta sú rýchlejšie (≈ ${"%.0f".format((m / w - 1) * 100)} %)." to Pal.Warn
                    else -> "Rýchlosť je približne rovnaká." to Pal.Good
                }
                Spacer(Modifier.height(8.dp))
                Text(txt, color = col, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        c.error?.let { Text("⚠️ $it", color = Pal.Bad, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        if (vm.diag.connection == null) {
            Text("Nie si pripojený k Wi-Fi – zmeria sa len mobilná sieť.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
