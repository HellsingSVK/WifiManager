package com.example.wifimanager.data

import android.content.Context
import com.example.wifimanager.model.SavedPoint
import com.example.wifimanager.model.SecurityLevel
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Ukladá históriu miest iba lokálne v telefóne (points.json). */
class PointStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "points.json")

    fun load(): List<SavedPoint> = try {
        if (!file.exists()) emptyList() else {
            val a = JSONArray(file.readText())
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                SavedPoint(
                    o.getString("ssid"), o.getString("sec"),
                    SecurityLevel.valueOf(o.getString("lvl")), o.getBoolean("hot"),
                    o.getDouble("lat"), o.getDouble("lon"), o.getInt("dbm"), o.getLong("t"),
                    o.optInt("f", 2437), o.optBoolean("bt", false), o.optString("addr", "")
                )
            }
        }
    } catch (e: Exception) { emptyList() }

    fun save(list: List<SavedPoint>) {
        runCatching {
            val a = JSONArray()
            list.forEach {
                a.put(JSONObject()
                    .put("ssid", it.ssid).put("sec", it.security).put("lvl", it.level.name)
                    .put("hot", it.hotspot).put("lat", it.lat).put("lon", it.lon)
                    .put("dbm", it.signalDbm).put("t", it.time)
                    .put("f", it.freq).put("bt", it.isBt).put("addr", it.address))
            }
            file.writeText(a.toString())
        }
    }
}
