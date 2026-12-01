package com.example.wifimanager.scan

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.wifimanager.model.BtDevice
import java.util.UUID

/** Klasický Bluetooth discovery + BLE sken (Tx Power, typ zariadenia, sledovače) + čítanie batérie cez GATT. */
class BluetoothScanner(context: Context) {
    private val app = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val found = LinkedHashMap<String, BtDevice>()
    private val seen = HashMap<String, Long>()
    private var receiver: BroadcastReceiver? = null
    private var leCallback: ScanCallback? = null
    private var onResult: ((List<BtDevice>) -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private var flushPending = false
    private val flush = Runnable { flushPending = false; publishNow() }

    fun isAvailable() = adapter != null
    fun isEnabled() = adapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun start(cb: (List<BtDevice>) -> Unit) {
        onResult = cb
        val bt = adapter ?: return
        if (!bt.isEnabled) { found.clear(); cb(emptyList()); return }
        try {
            bt.bondedDevices.forEach { d ->
                if (!found.containsKey(d.address)) { found[d.address] = d.toClassic(null, true) }
            }
        } catch (_: SecurityException) { }
        startClassic(bt)
        if (leCallback == null) startLe(bt)      // BLE sken beží nepretržite (reštart by zahodil sledovanie)
        publishNow()
    }

    @SuppressLint("MissingPermission")
    private fun startClassic(bt: BluetoothAdapter) {
        stopClassic()
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (i?.action != BluetoothDevice.ACTION_FOUND) return
                val dev = deviceFrom(i) ?: return
                val rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                    .takeIf { it != Short.MIN_VALUE }?.toInt()
                val paired = try { dev.bondState == BluetoothDevice.BOND_BONDED } catch (_: SecurityException) { false }
                val old = found[dev.address]
                found[dev.address] = if (old != null && old.isBle) old.copy(rssi = rssi ?: old.rssi, paired = paired)
                else dev.toClassic(rssi, paired)
                seen[dev.address] = System.currentTimeMillis()
                schedule()
            }
        }
        ContextCompat.registerReceiver(app, r, IntentFilter(BluetoothDevice.ACTION_FOUND), ContextCompat.RECEIVER_EXPORTED)
        receiver = r
        try { if (bt.isDiscovering) bt.cancelDiscovery(); bt.startDiscovery() } catch (_: SecurityException) { }
    }

    @SuppressLint("MissingPermission")
    private fun stopClassic() {
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
        runCatching { adapter?.cancelDiscovery() }
    }

    @SuppressLint("MissingPermission")
    private fun startLe(bt: BluetoothAdapter) {
        val scanner = bt.bluetoothLeScanner ?: return
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) { handleLe(result); schedule() }
            override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach(::handleLe); schedule() }
        }
        leCallback = cb
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build(), cb)
        } catch (_: SecurityException) { leCallback = null } catch (_: Exception) { leCallback = null }
    }

    @SuppressLint("MissingPermission")
    private fun handleLe(r: ScanResult) {
        val dev = r.device
        val addr = dev.address ?: return
        val advName = r.scanRecord?.deviceName
        val devName = try { dev.name } catch (_: SecurityException) { null }
        val name = advName ?: devName
        val info = BleClassifier.classify(r, name)
        val tx = r.scanRecord?.txPowerLevel?.takeIf { it != Int.MIN_VALUE }
            ?: if (Build.VERSION.SDK_INT >= 26) r.txPower.takeIf { it != 127 } else null
        val old = found[addr]
        val paired = old?.paired ?: try { dev.bondState == BluetoothDevice.BOND_BONDED } catch (_: SecurityException) { false }
        found[addr] = BtDevice(
            name = name ?: old?.name?.takeIf { it != "(bez názvu)" } ?: "(bez názvu)",
            address = addr, rssi = r.rssi, paired = paired,
            type = info.label, isBle = true, txPower = tx ?: old?.txPower,
            kindIcon = info.icon, kindLabel = info.label, manufacturer = info.manufacturer,
            services = info.services, trackerName = info.tracker, battery = old?.battery,
            connectable = if (Build.VERSION.SDK_INT >= 26) r.isConnectable else true
        )
        seen[addr] = System.currentTimeMillis()
    }

    /** Zlučuje časté BLE udalosti – UI sa aktualizuje najviac raz za ~0,7 s. */
    private fun schedule() {
        if (flushPending) return
        flushPending = true
        handler.postDelayed(flush, 700)
    }

    private fun publishNow() {
        val now = System.currentTimeMillis()
        val it = found.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            val age = now - (seen[e.key] ?: 0L)
            if (age > 90_000L) {
                if (e.value.paired) e.setValue(e.value.copy(rssi = null)) else it.remove()
            }
        }
        onResult?.invoke(found.values.toList())
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        handler.removeCallbacks(flush); flushPending = false
        stopClassic()
        leCallback?.let { cb -> runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) } }
        leCallback = null
    }

    // ------------------------------------------------------------ batéria (GATT Battery Service)
    private val BATTERY_SERVICE = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val BATTERY_LEVEL = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

    /** Pripojí sa na zariadenie a prečíta úroveň batérie. [done] dostane chybovú správu alebo null. */
    @SuppressLint("MissingPermission")
    fun readBattery(address: String, done: (String?) -> Unit) {
        val device = try { adapter?.getRemoteDevice(address) } catch (_: Exception) { null }
        if (device == null) { done("Zariadenie sa nenašlo"); return }
        var finished = false
        var gattRef: BluetoothGatt? = null
        fun finish(err: String?) {
            if (finished) return
            finished = true
            handler.post {
                runCatching { gattRef?.disconnect(); gattRef?.close() }
                if (err == null) publishNow()
                done(err)
            }
        }
        fun store(level: Int) {
            found[address]?.let { found[address] = it.copy(battery = level.coerceIn(0, 100)) }
            finish(null)
        }
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
                else if (newState == BluetoothProfile.STATE_DISCONNECTED) finish("Pripojenie zlyhalo alebo zariadenie vyžaduje párovanie")
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val ch = g.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)
                if (ch == null) finish("Zariadenie nezverejňuje úroveň batérie") else g.readCharacteristic(ch)
            }
            // API 33+
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) store(value[0].toInt() and 0xFF)
                else finish("Čítanie batérie zlyhalo")
            }
            // API < 33
            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                @Suppress("DEPRECATION") val v = c.value
                if (status == BluetoothGatt.GATT_SUCCESS && v != null && v.isNotEmpty()) store(v[0].toInt() and 0xFF)
                else finish("Čítanie batérie zlyhalo")
            }
        }
        try {
            gattRef = device.connectGatt(app, false, cb, BluetoothDevice.TRANSPORT_LE)
            handler.postDelayed({ finish("Časový limit – zariadenie neodpovedá") }, 10_000)
        } catch (e: Exception) { finish(e.message ?: "Pripojenie zlyhalo") }
    }

    private fun deviceFrom(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33)
            i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.toClassic(rssi: Int?, paired: Boolean): BtDevice {
        val (icon, label) = try { BleClassifier.classic(bluetoothClass) } catch (_: SecurityException) { "🔵" to "Zariadenie" }
        val n = try { name } catch (_: SecurityException) { null }
        return BtDevice(n ?: "(bez názvu)", address, rssi, paired, label, kindIcon = icon, kindLabel = label)
    }
}
