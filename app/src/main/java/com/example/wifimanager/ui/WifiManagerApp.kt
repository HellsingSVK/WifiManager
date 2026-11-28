package com.example.wifimanager.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.wifimanager.ScanViewModel
import com.example.wifimanager.model.Category
import com.example.wifimanager.model.Entry

private fun requiredPermissions(): Array<String> {
    val l = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.NEARBY_WIFI_DEVICES
    if (Build.VERSION.SDK_INT >= 31) {
        l += Manifest.permission.BLUETOOTH_SCAN
        l += Manifest.permission.BLUETOOTH_CONNECT
    }
    return l.toTypedArray()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiManagerApp(vm: ScanViewModel = viewModel()) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = res[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (granted) vm.refresh()
    }
    LaunchedEffect(Unit) { launcher.launch(requiredPermissions()) }

    val all = vm.entries()
    val grouped = all.groupBy { it.category }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("WiFi Manažér") },
                actions = {
                    TextButton(onClick = { if (granted) vm.refresh() else launcher.launch(requiredPermissions()) }) {
                        Text(if (vm.scanning) "Skenujem…" else "🔄 Obnoviť")
                    }
                }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (!granted) Banner("Aplikácia potrebuje povolenia (poloha / okolité zariadenia) na vyhľadanie sietí.")
            else {
                if (!vm.wifiOn) Banner("WiFi je vypnuté – zapni ho v nastaveniach.")
                if (vm.btAvailable && !vm.btOn) Banner("Bluetooth je vypnutý – zapni ho pre zobrazenie zariadení.")
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = vm.filter == null,
                        onClick = { vm.filter = null },
                        label = { Text("Všetko (${all.size})") }
                    )
                }
                items(Category.values().toList()) { c ->
                    FilterChip(
                        selected = vm.filter == c,
                        onClick = { vm.filter = if (vm.filter == c) null else c },
                        label = { Text("${c.icon} ${c.title.substringBefore(" /")} (${grouped[c]?.size ?: 0})") }
                    )
                }
            }

            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Category.values().filter { vm.filter == null || vm.filter == it }.forEach { cat ->
                    val list = grouped[cat].orEmpty()
                    item(key = "h-$cat") { SectionHeader(cat, list.size) }
                    if (list.isEmpty()) {
                        item(key = "e-$cat") {
                            Text("Nič nenájdené", color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
                        }
                    } else {
                        items(list, key = { it.id }) { e ->
                            EntryRow(e) {
                                val action = if (e.category == Category.BLUETOOTH)
                                    Settings.ACTION_BLUETOOTH_SETTINGS else Settings.ACTION_WIFI_SETTINGS
                                ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Banner(text: String) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Text(text, Modifier.padding(12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

@Composable
private fun SectionHeader(cat: Category, count: Int) {
    Column(Modifier.padding(top = 10.dp)) {
        Text("${cat.icon} ${cat.title} ($count)", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(cat.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun EntryRow(e: Entry, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(e.icon, fontSize = 24.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, fontWeight = FontWeight.SemiBold)
                Text(e.subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
            Text(e.trailing, fontSize = 12.sp)
        }
    }
}
