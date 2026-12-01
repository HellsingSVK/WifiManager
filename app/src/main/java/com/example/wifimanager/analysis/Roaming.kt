package com.example.wifimanager.analysis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ConnDetail(val ssid: String, val bssid: String, val rssi: Int, val freq: Int)

data class RoamEvent(
    val time: Long, val ssid: String, val fromBssid: String, val toBssid: String,
    val rssiBefore: Int?, val rssiAfter: Int?, val freqFrom: Int?, val freqTo: Int?
)

/** Záznamník prepnutí medzi BSSID tej istej siete (uložený v SharedPreferences, max 200 udalostí). */
class RoamLog(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("roam", Context.MODE_PRIVATE)
    var events: List<RoamEvent> = load(); private set

    private fun load(): List<RoamEvent> = runCatching {
        val a = JSONArray(prefs.getString("events", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            RoamEvent(o.getLong("t"), o.getString("ssid"), o.getString("from"), o.getString("to"),
                o.optInt("rb", Int.MIN_VALUE).takeIf { v -> v != Int.MIN_VALUE },
                o.optInt("ra", Int.MIN_VALUE).takeIf { v -> v != Int.MIN_VALUE },
                o.optInt("ff", 0).takeIf { v -> v > 0 }, o.optInt("ft", 0).takeIf { v -> v > 0 })
        }
    }.getOrDefault(emptyList())

    fun add(e: RoamEvent) {
        events = (listOf(e) + events).take(200)
        save()
    }

    fun clear() { events = emptyList(); save() }

    private fun save() {
        val a = JSONArray()
        events.forEach {
            a.put(JSONObject().put("t", it.time).put("ssid", it.ssid).put("from", it.fromBssid).put("to", it.toBssid)
                .apply {
                    it.rssiBefore?.let { v -> put("rb", v) }; it.rssiAfter?.let { v -> put("ra", v) }
                    it.freqFrom?.let { v -> put("ff", v) }; it.freqTo?.let { v -> put("ft", v) }
                })
        }
        prefs.edit().putString("events", a.toString()).apply()
    }
}
