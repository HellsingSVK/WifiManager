package com.example.wifimanager.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.model.LanDevice
import com.example.wifimanager.model.portLabel
import com.example.wifimanager.scan.NetTools

/** Záložka „LAN": zoznam zariadení v aktuálnej WiFi sieti. */
fun LazyListScope.lanSection(vm: ScanViewModel, onSelect: (LanDevice) -> Unit) {
    item(key = "lan-head") { LanHeader(vm) }
    if (vm.lanDevices.isEmpty() && !vm.lanScanning) {
        item(key = "lan-empty") {
            Text("Zatiaľ žiadne zariadenia – spusti sken.", color = Pal.Muted, fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp))
        }
    }
    if (vm.wolDevices.isNotEmpty()) item(key = "lan-wol") { WolSavedCard(vm) }
    items(vm.lanDevices, key = { "lan${it.ip}" }) { d ->
        val saved = vm.wolFor(d)
        LanRow(
            d, saved != null,
            onPorts = { vm.portDialogIp = d.ip },
            onWol = { if (saved != null) vm.wakeSaved(saved) else vm.wolDialogDevice = d }
        ) { onSelect(d) }
    }
}

@Composable
private fun LanHeader(vm: ScanViewModel) {
    val ctx = LocalContext.current
    val own = NetTools.ownIp(ctx)
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🖧 Zariadenia v sieti", color = Pal.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    if (own != null) "Podsieť ${own.substringBeforeLast('.')}.0/24 • ty: $own • nájdených: ${vm.lanDevices.size}"
                    else "Nie si pripojený k WiFi sieti",
                    color = Pal.Muted, fontSize = 12.sp
                )
            }
            Pill(if (vm.lanScanning) "⏹ Zastaviť" else "🔍 Skenovať", vm.lanScanning, Pal.Accent2) {
                if (vm.lanScanning) vm.stopLan() else vm.startLan()
            }
        }
        if (vm.lanScanning) {
            LinearProgressIndicator(
                progress = { vm.lanProgress },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                color = Pal.Accent2, trackColor = Pal.Surface
            )
        }
        vm.lanError?.let { Text("⚠️ $it", color = Pal.Bad, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
        vm.wolMessage?.let { Text(it, color = if (it.startsWith("✅")) Pal.Good else Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        if (!vm.lanScanning && vm.lanDevices.isNotEmpty() && !vm.lanMacAvailable) {
            Text(
                "Android 10+ neposkytuje MAC adresy iných zariadení, preto sa výrobca nezobrazuje. " +
                    "Typ zariadenia sa určuje podľa otvorených portov a služieb (mDNS / SSDP).",
                color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp)
            )
        }
        Text(
            "Skenuj len vlastnú sieť alebo sieť, na ktorú máš povolenie.",
            color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
fun LanRow(d: LanDevice, wolSaved: Boolean = false, onPorts: (() -> Unit)? = null, onWol: (() -> Unit)? = null, onClick: () -> Unit) {
    GlassCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBubble(d.kind.first, Pal.Accent2)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.displayName, color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(d.ip + (d.vendor?.let { " • $it" } ?: ""), color = Pal.Muted, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (d.ports.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(d.ports.take(5).joinToString(" • ") { portLabel(it) } + if (d.ports.size > 5) " …" else "",
                        color = Pal.Accent2, fontSize = 11.sp)
                }
            }
            Badge(d.kind.second.substringBefore(" /").take(14), Pal.Accent)
        }
        if (onPorts != null || onWol != null) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onPorts?.let { Pill("🔎 Skenovať porty", false, Pal.Accent2, it) }
                onWol?.let { Pill(if (wolSaved) "⚡ Zobudiť" else "⚡ WoL", false, if (wolSaved) Pal.Good else Pal.Accent, it) }
            }
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(96.dp))
        Text(value, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun LanDialog(d: LanDevice, onPorts: (() -> Unit)? = null, onWol: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val web = listOf(443, 8443, 80, 8080).firstOrNull { it in d.ports }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Pal.Surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text("${d.kind.first} ${d.displayName}", color = Pal.Text, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                if (onPorts != null || onWol != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        onPorts?.let { Pill("🔎 Skenovať porty", false, Pal.Accent2) { onDismiss(); it() } }
                        onWol?.let { Pill("⚡ WoL", false, Pal.Accent) { onDismiss(); it() } }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Line("Typ", d.kind.second)
                Line("IP adresa", d.ip)
                Line("MAC", d.mac ?: "nedostupná (Android 10+)")
                Line("Výrobca", d.vendor ?: "–")
                d.hostname?.let { Line("Názov", it) }
                if (d.services.isNotEmpty()) Line("Služby", d.services.joinToString(", "))
                d.info?.let { Line("SSDP", it) }
                Line("Otvorené porty", if (d.ports.isEmpty()) "žiadne zo skenovaných" else d.ports.joinToString(", ") { "$it (${portLabel(it)})" })
                if (23 in d.ports || 21 in d.ports) {
                    Spacer(Modifier.height(8.dp))
                    Text("⚠️ Otvorený nezabezpečený protokol (Telnet/FTP) – posiela údaje bez šifrovania.",
                        color = Pal.Warn, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            if (web != null) {
                TextButton(onClick = {
                    onDismiss()
                    val scheme = if (web == 443 || web == 8443) "https" else "http"
                    openUrl(ctx, "$scheme://${d.ip}:$web")
                }) { Text("Otvoriť", color = Pal.Accent, fontWeight = FontWeight.Bold) }
            } else TextButton(onClick = onDismiss) { Text("Zavrieť", color = Pal.Accent) }
        },
        dismissButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(d.ip)); onDismiss() }) { Text("Kopírovať IP", color = Pal.Muted) }
        }
    )
}

private fun openUrl(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
