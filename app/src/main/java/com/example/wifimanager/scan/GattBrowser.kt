package com.example.wifimanager.scan

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

data class GattCharInfo(val uuid: String, val name: String?, val props: String, val value: String?)
data class GattServiceInfo(val uuid: String, val name: String?, val chars: List<GattCharInfo>)

/** Prehliadač GATT služieb BLE zariadenia (ako nRF Connect): služby, vlastnosti a čitateľné hodnoty. */
class GattBrowser(context: Context) {
    private val app = context.applicationContext
    private val adapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val handler = Handler(Looper.getMainLooper())

    private companion object {
        val SERVICES = mapOf(
            0x1800 to "Generic Access", 0x1801 to "Generic Attribute", 0x180A to "Device Information", 0x180D to "Heart Rate",
            0x180F to "Battery", 0x1812 to "HID", 0x1816 to "Cycling Speed", 0x181A to "Environmental Sensing",
            0x1802 to "Immediate Alert", 0xFE59 to "Nordic DFU", 0xFEAA to "Eddystone"
        )
        val CHARS = mapOf(
            0x2A00 to "Device Name", 0x2A01 to "Appearance", 0x2A19 to "Battery Level", 0x2A24 to "Model Number",
            0x2A25 to "Serial Number", 0x2A26 to "Firmware Revision", 0x2A27 to "Hardware Revision",
            0x2A28 to "Software Revision", 0x2A29 to "Manufacturer Name", 0x2A37 to "Heart Rate Measurement",
            0x2A50 to "PnP ID", 0x2A4D to "HID Report"
        )
        val TEXT = setOf(0x2A00, 0x2A24, 0x2A25, 0x2A26, 0x2A27, 0x2A28, 0x2A29)
        const val BASE = "-0000-1000-8000-00805f9b34fb"
        fun short(u: UUID): Int? { val s = u.toString().lowercase(); return if (s.endsWith(BASE) && s.startsWith("0000")) s.substring(4, 8).toInt(16) else null }
        fun props(p: Int) = buildList {
            if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("čítanie")
            if (p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("zápis")
            if (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("zápis bez odp.")
            if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
            if (p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
        }.joinToString(", ")
    }

    @SuppressLint("MissingPermission")
    fun inspect(address: String, done: (List<GattServiceInfo>?, String?) -> Unit) {
        val device = try { adapter?.getRemoteDevice(address) } catch (_: Exception) { null }
        if (device == null) { done(null, "Zariadenie sa nenašlo"); return }
        var gatt: BluetoothGatt? = null
        var finished = false
        val values = HashMap<String, String>()
        val queue = ArrayDeque<BluetoothGattCharacteristic>()
        var current: BluetoothGattCharacteristic? = null

        fun key(c: BluetoothGattCharacteristic) = "${c.service.uuid}/${c.uuid}"
        fun build(g: BluetoothGatt) = g.services.map { s ->
            GattServiceInfo(s.uuid.toString(), short(s.uuid)?.let { SERVICES[it] },
                s.characteristics.map { c -> GattCharInfo(c.uuid.toString(), short(c.uuid)?.let { CHARS[it] }, props(c.properties), values[key(c)]) })
        }
        fun finish(err: String?) {
            if (finished) return
            finished = true
            handler.post {
                val report = gatt?.takeIf { err == null }?.let { build(it) }
                runCatching { gatt?.disconnect(); gatt?.close() }
                done(report, err)
            }
        }
        fun decode(c: BluetoothGattCharacteristic, v: ByteArray) {
            val id = short(c.uuid)
            values[key(c)] = when {
                id in TEXT -> String(v, Charsets.UTF_8).trim { it <= ' ' }
                id == 0x2A19 && v.isNotEmpty() -> "${v[0].toInt() and 255} %"
                else -> v.take(16).joinToString(" ") { "%02X".format(it) } + if (v.size > 16) " …" else ""
            }
        }
        fun readNext(g: BluetoothGatt) {
            val c = queue.removeFirstOrNull()
            if (c == null) { finish(null); return }
            current = c
            if (!g.readCharacteristic(c)) { readNext(g) }
        }
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
                else if (newState == BluetoothProfile.STATE_DISCONNECTED) finish(if (gatt?.services.isNullOrEmpty()) "Pripojenie zlyhalo alebo zariadenie vyžaduje párovanie" else null)
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                g.services.forEach { s -> s.characteristics.forEach { c ->
                    if (c.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 && queue.size < 15) queue.add(c)
                } }
                readNext(g)
            }
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) decode(c, value)
                readNext(g)
            }
            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                @Suppress("DEPRECATION") val v = c.value
                if (status == BluetoothGatt.GATT_SUCCESS && v != null) decode(c, v)
                readNext(g)
            }
        }
        try {
            gatt = device.connectGatt(app, false, cb, BluetoothDevice.TRANSPORT_LE)
            handler.postDelayed({ finish(if (gatt?.services.isNullOrEmpty()) "Časový limit – zariadenie neodpovedá" else null) }, 25_000)
        } catch (e: Exception) { finish(e.message ?: "Pripojenie zlyhalo") }
    }
}
