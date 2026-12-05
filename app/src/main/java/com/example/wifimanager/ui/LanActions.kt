package com.example.wifimanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.model.LanDevice

/** Port scanner otvorený priamo z karty zariadenia v LAN skene (IP je predvyplnená, sken sa spustí hneď). */
@Composable
fun PortScanDialog(vm: ScanViewModel, ip0: String, onClose: () -> Unit) {
    var ip by remember { mutableStateOf(ip0) }
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(ip0) { if (!vm.portRunning) vm.startPortScan(ip0, false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Pal.Bg) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill("← Späť", false, Pal.Accent, onClose)
                    Spacer(Modifier.width(12.dp))
                    Text("🔎 Port scanner", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                GlassCard {
                    ToolField(ip, { ip = it }, "IP adresa zariadenia", KeyboardType.Decimal)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Pill("Rizikové porty", !full, Pal.Accent2) { full = false }
                        Pill("Porty 1–1024", full, Pal.Accent2) { full = true }
                    }
                    Spacer(Modifier.height(8.dp))
                    Pill(if (vm.portRunning) "⏹ Zastaviť" else "▶ Skenovať znova", vm.portRunning, Pal.Accent2) { vm.startPortScan(ip, full) }
                    PortResults(vm)
                }
            }
        }
    }
}

/** Uloženie zariadenia pre Wake-on-LAN (MAC sa dá doplniť ručne, ak ju Android nezverejnil). */
@Composable
fun WolSaveDialog(vm: ScanViewModel, d: LanDevice, onClose: () -> Unit) {
    var name by remember { mutableStateOf(d.displayName) }
    var mac by remember { mutableStateOf(d.mac ?: "") }
    var msg by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Pal.Surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text("⚡ Wake-on-LAN", color = Pal.Text, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${d.ip}", color = Pal.Muted, fontSize = 12.sp)
                if (d.mac == null) Text(
                    "Android 10+ nezverejní MAC adresu iných zariadení – zadaj ju ručne (nájdeš ju v nastaveniach počítača alebo v zozname klientov routera).",
                    color = Pal.Warn, fontSize = 12.sp
                )
                ToolField(name, { name = it }, "Názov")
                ToolField(mac, { mac = it }, "MAC adresa (AA:BB:CC:DD:EE:FF)")
                msg?.let { Text("⚠️ $it", color = Pal.Warn, fontSize = 12.sp) }
                Text("Po uložení ho zobudíš jedným ťuknutím z karty „Uložené zariadenia“.", color = Pal.Muted, fontSize = 11.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val err = vm.saveWolDevice(name, mac)
                if (err != null) msg = err else { vm.sendWol(mac); onClose() }
            }) { Text("Uložiť a zobudiť", color = Pal.Accent, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClose) { Text("Zrušiť", color = Pal.Muted) }
                TextButton(onClick = {
                    val err = vm.saveWolDevice(name, mac)
                    if (err != null) msg = err else onClose()
                }) { Text("Len uložiť", color = Pal.Accent2) }
            }
        }
    )
}

/** Uložené zariadenia – zobudenie jedným ťuknutím (aj keď je počítač vypnutý a v skene sa nezobrazí). */
@Composable
fun WolSavedCard(vm: ScanViewModel) {
    GlassCard {
        CardTitle("⚡ Uložené zariadenia (WoL)", "Zobudenie jedným ťuknutím")
        vm.wolDevices.forEach { d ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.name, color = Pal.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(d.mac, color = Pal.Muted, fontSize = 11.sp)
                }
                Pill("⚡ Zobudiť", false, Pal.Good) { vm.wakeSaved(d) }
                Spacer(Modifier.width(6.dp))
                Pill("🗑", false, Pal.Bad) { vm.deleteWolDevice(d.mac) }
            }
        }
        vm.wolMessage?.let { Text(it, color = if (it.startsWith("✅")) Pal.Good else Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        Text("Cieľové zariadenie musí mať WoL zapnuté v BIOSe a v sieťovej karte a byť pripojené k rovnakej sieti.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
