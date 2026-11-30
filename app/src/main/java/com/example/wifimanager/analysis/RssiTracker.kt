package com.example.wifimanager.analysis

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Uchováva posledných 60 s meraní RSSI pre každé BSSID (StateFlow). */
class RssiTracker {
    private val window = 60_000L
    private val lastTs = HashMap<String, Long>()
    private val _history = MutableStateFlow<Map<String, List<RssiSample>>>(emptyMap())
    val history: StateFlow<Map<String, List<RssiSample>>> = _history

    /** Pridá merania zo skenu; duplicitné (nezmenené) záznamy z cache Androidu preskočí. */
    fun addScan(aps: List<ApInfo>) {
        val now = System.currentTimeMillis()
        val bootUs = SystemClock.elapsedRealtime() * 1000
        val cur = _history.value.toMutableMap()
        aps.forEach { ap ->
            if (ap.timestampUs != 0L && lastTs[ap.bssid] == ap.timestampUs) return@forEach
            lastTs[ap.bssid] = ap.timestampUs
            val ageMs = ((bootUs - ap.timestampUs) / 1000).coerceAtLeast(0)
            cur[ap.bssid] = (cur[ap.bssid].orEmpty() + RssiSample(now - ageMs, ap.level))
        }
        publish(cur, now)
    }

    /** Živé meranie (WifiInfo.rssi) pre sieť, ku ktorej je telefón pripojený. */
    fun addLive(bssid: String, dbm: Int) {
        val now = System.currentTimeMillis()
        val cur = _history.value.toMutableMap()
        cur[bssid] = cur[bssid].orEmpty() + RssiSample(now, dbm)
        publish(cur, now)
    }

    private fun publish(map: MutableMap<String, List<RssiSample>>, now: Long) {
        val pruned = map.mapValues { (_, v) -> v.filter { it.timeMs >= now - window }.sortedBy { it.timeMs } }
            .filterValues { it.isNotEmpty() }
        _history.value = pruned
    }
}
