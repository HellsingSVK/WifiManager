package com.example.wifimanager.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// ------------------------------------------------------------ heatmapa signálu
data class HeatPoint(val x: Float, val y: Float, val rssi: Int, val ssid: String, val bssid: String, val time: Long)

class HeatStore(context: Context) {
    private val dir = context.applicationContext.filesDir
    private val pts = File(dir, "heat.json")
    private val plan = File(dir, "floorplan.jpg")

    fun load(): List<HeatPoint> = runCatching {
        val a = JSONArray(pts.readText())
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            HeatPoint(o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getInt("r"), o.getString("s"), o.optString("b"), o.getLong("t"))
        }
    }.getOrDefault(emptyList())

    fun save(list: List<HeatPoint>) = runCatching {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("r", it.rssi).put("s", it.ssid).put("b", it.bssid).put("t", it.time)) }
        pts.writeText(a.toString())
    }

    fun loadPlan(): Bitmap? = if (plan.exists()) runCatching { BitmapFactory.decodeFile(plan.path) }.getOrNull() else null

    /** Uloží vybraný obrázok pôdorysu (max. ~2000 px). */
    fun importPlan(ctx: Context, uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2000) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
        bmp?.also { b -> plan.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
    }.getOrNull()

    fun removePlan() { plan.delete() }
}

// ------------------------------------------------------------ dlhodobý záznam kvality
data class QualitySample(val t: Long, val gw: Double?, val net: Double?, val rssi: Int?, val linkMbps: Int?)

class QualityStore(context: Context) {
    val file = File(context.applicationContext.filesDir, "quality.csv")

    fun load(max: Int = 1500): List<QualitySample> = runCatching {
        file.readLines().takeLast(max).mapNotNull { l ->
            val p = l.split(',')
            if (p.size < 5) null else QualitySample(p[0].toLong(), p[1].toDoubleOrNull(), p[2].toDoubleOrNull(), p[3].toIntOrNull(), p[4].toIntOrNull())
        }
    }.getOrDefault(emptyList())

    fun append(s: QualitySample) = runCatching {
        file.appendText("${s.t},${s.gw ?: ""},${s.net ?: ""},${s.rssi ?: ""},${s.linkMbps ?: ""}\n")
    }

    fun clear() { file.delete() }

    /** CSV s hlavičkou pre export. */
    fun exportTo(dest: File): File {
        dest.parentFile?.mkdirs()
        dest.writeText("cas_ms,ping_brana_ms,ping_internet_ms,rssi_dbm,linka_mbps\n" + (if (file.exists()) file.readText() else ""))
        return dest
    }
}

// ------------------------------------------------------------ záznam mobilnej trasy a zmien buniek
data class CellPoint(val t: Long, val lat: Double, val lon: Double, val rsrp: Int?, val tech: String, val band: String?, val cellId: String?)
data class CellChange(val t: Long, val from: String?, val to: String?, val band: String?, val rsrp: Int?)

class TrackStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "celltrack.json")

    fun load(): Pair<List<CellPoint>, List<CellChange>> = runCatching {
        val j = JSONObject(file.readText())
        val pa = j.getJSONArray("p"); val ca = j.getJSONArray("c")
        (0 until pa.length()).map {
            val o = pa.getJSONObject(it)
            CellPoint(o.getLong("t"), o.getDouble("la"), o.getDouble("lo"), o.optInt("r", Int.MIN_VALUE).takeIf { v -> v != Int.MIN_VALUE },
                o.getString("k"), o.optString("b").ifBlank { null }, o.optString("i").ifBlank { null })
        } to (0 until ca.length()).map {
            val o = ca.getJSONObject(it)
            CellChange(o.getLong("t"), o.optString("f").ifBlank { null }, o.optString("n").ifBlank { null }, o.optString("b").ifBlank { null },
                o.optInt("r", Int.MIN_VALUE).takeIf { v -> v != Int.MIN_VALUE })
        }
    }.getOrDefault(emptyList<CellPoint>() to emptyList())

    fun save(points: List<CellPoint>, changes: List<CellChange>) = runCatching {
        val pa = JSONArray(); val ca = JSONArray()
        points.takeLast(3000).forEach { pa.put(JSONObject().put("t", it.t).put("la", it.lat).put("lo", it.lon).put("k", it.tech)
            .apply { it.rsrp?.let { v -> put("r", v) }; it.band?.let { v -> put("b", v) }; it.cellId?.let { v -> put("i", v) } }) }
        changes.take(300).forEach { ca.put(JSONObject().put("t", it.t)
            .apply { it.from?.let { v -> put("f", v) }; it.to?.let { v -> put("n", v) }; it.band?.let { v -> put("b", v) }; it.rsrp?.let { v -> put("r", v) } }) }
        file.writeText(JSONObject().put("p", pa).put("c", ca).toString())
    }
}
