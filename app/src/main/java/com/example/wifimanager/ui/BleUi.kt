package com.example.wifimanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.wifimanager.analysis.TrackerAlert
import com.example.wifimanager.model.BtDevice

@Composable
fun TrackerAlertCard(a: TrackerAlert, onIgnore: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AlertCard(
            "📍 Možné sledovacie zariadenie: ${a.name}",
            "Zachytávaš ho už ${a.minutes} min na ${a.places} rôznych miestach (vzdialenosť ~${a.distanceM} m, ${a.sightings} zachytení)." +
                (a.lastRssi?.let { " Signál $it dBm – je pri tebe." } ?: "") +
                " Ak nie je tvoje, skontroluj tašku, oblečenie a vozidlo.",
            Pal.Bad
        )
        Pill("Ignorovať – je moje", false, Pal.Muted, onIgnore)
    }
}

@Composable
private fun BLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(104.dp))
        Text(value, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** Detail Bluetooth / BLE zariadenia: typ, výrobca, Tx Power, vzdialenosť, batéria. */
@Composable
fun BtDetailDialog(
    d: BtDevice, vendor: String?, batteryBusy: Boolean, batteryMsg: String?,
    onReadBattery: () -> Unit, onFind: () -> Unit, onGatt: () -> Unit,
    actionBusy: Boolean, actionMsg: String?, onPair: () -> Unit, onConnect: () -> Unit, onDisconnect: () -> Unit,
    onDismiss: () -> Unit, onSettings: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Pal.Surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text("${d.kindIcon} ${d.name}", color = Pal.Text, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                if (d.isTracker) {
                    AlertCard("📍 ${d.trackerName}", "Sledovacie zariadenie. Ak ho stále zachytávaš a nie je tvoje, môže ťa sledovať.", Pal.Bad)
                    Spacer(Modifier.height(8.dp))
                }
                BLine("Typ", d.kindLabel ?: d.type)
                BLine("Technológia", if (d.isBle) "Bluetooth Low Energy" else "Bluetooth Classic")
                (d.manufacturer ?: vendor)?.let { BLine("Výrobca", it) }
                if (d.manufacturer != null && vendor != null && vendor != d.manufacturer) BLine("Podľa MAC", vendor)
                BLine("Adresa", d.address)
                BLine("Stav", (if (d.paired) "Spárované" else "Nespárované (v okolí)") + if (d.connected) " • pripojené" else "")
                BLine("Signál", d.rssi?.let { "${d.signalPercent}% ($it dBm)" } ?: "–")
                BLine("Tx Power", d.txPower?.let { "$it dBm" } ?: "zariadenie ho neuvádza")
                d.distanceM?.let {
                    BLine("Vzdialenosť", "≈ %.1f m (%s)".format(it, if (d.txPower != null) "podľa Tx Power" else "hrubý odhad"))
                }
                if (d.services.isNotEmpty()) BLine("Služby", d.services.joinToString(", "))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("🔎 Nájsť", false, Pal.Accent2) { onFind() }
                    if (d.isBle) Pill("🧬 Služby", false, Pal.Accent) { onGatt() }
                }
                Spacer(Modifier.height(8.dp))
                when {
                    !d.paired -> Pill(if (actionBusy) "Párujem…" else "🔗 Spárovať", actionBusy, Pal.Good) { if (!actionBusy) onPair() }
                    d.connected && d.isBle -> Pill("⛔ Odpojiť", false, Pal.Warn) { onDisconnect() }
                    d.isBle && d.connectable && d.rssi != null ->
                        Pill(if (actionBusy) "Pripájam…" else "🔗 Pripojiť (BLE)", actionBusy, Pal.Good) { if (!actionBusy) onConnect() }
                    else -> {}
                }
                if (d.paired && !d.isBle) {
                    Text("Klasické zariadenie (napr. slúchadlá, reproduktor) sa pripája v nastaveniach Bluetooth – Android to aplikáciám nedovoľuje.",
                        color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
                actionMsg?.let { Text(it, color = Pal.Accent2, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
                if (d.isBle) {
                    Spacer(Modifier.height(6.dp))
                    if (d.battery != null) BLine("Batéria", "🔋 ${d.battery} %")
                    else if (d.connectable) {
                        Pill(if (batteryBusy) "Pripájam…" else "🔋 Zistiť batériu", batteryBusy, Pal.Accent2) { if (!batteryBusy) onReadBattery() }
                    } else Text("Zariadenie nepodporuje pripojenie – batériu nezistíš.", color = Pal.Muted, fontSize = 12.sp)
                    batteryMsg?.let { Text("⚠️ $it", color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
                    Text("Batériu vie prečítať len zariadenie so štandardnou službou Battery Service; pripojenie môže chvíľu trvať.",
                        color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onSettings() }) { Text("Otvoriť Bluetooth", color = Pal.Accent, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zavrieť", color = Pal.Muted) } }
    )
}
