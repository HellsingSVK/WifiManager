package com.example.wifimanager.analysis

import android.location.Location
import com.example.wifimanager.model.BtDevice

data class Sighting(val t: Long, val lat: Double, val lon: Double, val rssi: Int)

data class TrackerAlert(
    val key: String, val name: String, val icon: String, val isTracker: Boolean,
    val minutes: Int, val places: Int, val distanceM: Int, val sightings: Int, val lastRssi: Int?
)

/**
 * Detektor sledovacích zariadení: nepárované BLE zariadenie (najmä AirTag / SmartTag / Tile),
 * ktoré vidíš dlho a na viacerých miestach. Beží len kým je aplikácia otvorená.
 * Adresy BLE zariadení sa po čase menia, preto môže detektor niektoré sledovače stratiť.
 */
class TrackerWatch {
    private class Track(val name: String, val icon: String, val tracker: Boolean) {
        val points = ArrayList<Sighting>()
        var lastRecorded = 0L
    }

    private val tracks = HashMap<String, Track>()
    private val ignored = HashSet<String>()

    fun ignore(key: String) { ignored += key; tracks.remove(key) }

    fun record(devices: List<BtDevice>, loc: Location?, now: Long) {
        if (loc == null || loc.accuracy > 100f) return
        devices.forEach { d ->
            val rssi = d.rssi ?: return@forEach
            if (!d.isBle || d.paired || d.address in ignored) return@forEach
            val unknownGeneric = d.name == "(bez názvu)" && d.kindLabel == "BLE zariadenie"
            if (!d.isTracker && !unknownGeneric) return@forEach
            val t = tracks.getOrPut(d.address) {
                Track(if (d.isTracker) d.trackerName ?: "Sledovač" else "Neznáme BLE zariadenie", d.kindIcon, d.isTracker)
            }
            if (now - t.lastRecorded < 30_000) return@forEach
            t.lastRecorded = now
            t.points += Sighting(now, loc.latitude, loc.longitude, rssi)
            if (t.points.size > 400) t.points.removeAt(0)
        }
        // zabudni staré záznamy (3 h)
        tracks.entries.removeAll { (_, t) -> t.points.isEmpty() || now - t.points.last().t > 3 * 3600_000L }
    }

    private fun dist(a: Sighting, b: Sighting): Float {
        val r = FloatArray(1)
        Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, r)
        return r[0]
    }

    fun alerts(now: Long): List<TrackerAlert> = tracks.mapNotNull { (key, t) ->
        val p = t.points
        if (p.size < 5) return@mapNotNull null
        val spanMin = ((p.last().t - p.first().t) / 60_000).toInt()
        // rôzne miesta: zhluky s polomerom 100 m
        val centers = ArrayList<Sighting>()
        p.forEach { s -> if (centers.none { dist(it, s) < 100f }) centers += s }
        val maxDist = p.maxOf { dist(p.first(), it) }.toInt()
        val median = p.map { it.rssi }.sorted()[p.size / 2]
        val minSpan = if (t.tracker) 10 else 20
        val minPlaces = if (t.tracker) 2 else 3
        if (spanMin >= minSpan && centers.size >= minPlaces && median >= -90) {
            TrackerAlert(key, t.name, t.icon, t.tracker, spanMin, centers.size, maxDist, p.size, p.last().rssi)
        } else null
    }.sortedByDescending { it.minutes }
}
