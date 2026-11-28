package com.example.wifimanager.scan

import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.wifimanager.model.BtDevice

class BluetoothScanner(context: Context) {
    private val app = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val found = LinkedHashMap<String, BtDevice>()
    private var receiver: BroadcastReceiver? = null

    fun isAvailable() = adapter != null
    fun isEnabled() = adapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun start(onResult: (List<BtDevice>) -> Unit) {
        stop()
        val bt = adapter ?: return
        if (!bt.isEnabled) { onResult(emptyList()); return }
        found.clear()
        try {
            bt.bondedDevices.forEach { d -> found[d.address] = d.toModel(null, true) }
        } catch (_: SecurityException) { }
        onResult(found.values.toList())

        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (i?.action != BluetoothDevice.ACTION_FOUND) return
                val dev = deviceFrom(i) ?: return
                val rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                    .takeIf { it != Short.MIN_VALUE }?.toInt()
                val paired = try { dev.bondState == BluetoothDevice.BOND_BONDED } catch (_: SecurityException) { false }
                found[dev.address] = dev.toModel(rssi, paired)
                onResult(found.values.toList())
            }
        }
        ContextCompat.registerReceiver(
            app, r, IntentFilter(BluetoothDevice.ACTION_FOUND), ContextCompat.RECEIVER_EXPORTED
        )
        receiver = r
        try {
            if (bt.isDiscovering) bt.cancelDiscovery()
            bt.startDiscovery()
        } catch (_: SecurityException) { }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
        runCatching { adapter?.cancelDiscovery() }
    }

    private fun deviceFrom(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33)
            i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.toModel(rssi: Int?, paired: Boolean): BtDevice {
        val kind = try {
            when (bluetoothClass?.majorDeviceClass) {
                BluetoothClass.Device.Major.PHONE -> "Telefón"
                BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio"
                BluetoothClass.Device.Major.COMPUTER -> "Počítač"
                BluetoothClass.Device.Major.PERIPHERAL -> "Periférie"
                BluetoothClass.Device.Major.WEARABLE -> "Nositeľné"
                BluetoothClass.Device.Major.HEALTH -> "Zdravie"
                else -> "Zariadenie"
            }
        } catch (_: SecurityException) { "Zariadenie" }
        val n = try { name } catch (_: SecurityException) { null }
        return BtDevice(n ?: "(bez názvu)", address, rssi, paired, kind)
    }
}
