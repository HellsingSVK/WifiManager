package com.example.wifimanager.model

/** Kategórie, do ktorých sa zoraďujú nájdené siete a zariadenia. */
enum class Category(val title: String, val chip: String, val icon: String, val description: String) {
    SECURE_WIFI("Zabezpečené WiFi", "Zabezpečené", "🔒", "Chránené heslom (WPA2 / WPA3) – bezpečné"),
    WEAK_WIFI("Slabo zabezpečené WiFi", "Slabé", "⚠️", "Zastarané šifrovanie (WEP / WPA) – nie je bezpečné"),
    OPEN_WIFI("Free / otvorené WiFi", "Free", "🔓", "Bez hesla – dáta nemusia byť chránené"),
    HOTSPOT("Mobilné hotspoty", "Hotspoty", "📱", "Siete zdieľané z mobilných telefónov"),
    BLUETOOTH("Bluetooth", "Bluetooth", "🔵", "Spárované a okolité zariadenia")
}

enum class SecurityLevel { OPEN, WEAK, SECURE }

enum class ViewMode(val label: String) { LIST("📋 Zoznam"), RADAR("📡 Radar"), MAP("🗺 Mapa") }

enum class Sort(val label: String) { SIGNAL("Signál"), NAME("Názov A–Z") }

data class WifiNet(
    val ssid: String,
    val bssid: String,
    val signalDbm: Int,
    val frequencyMhz: Int,
    val securityLabel: String,
    val securityLevel: SecurityLevel,
    val isHotspot: Boolean
) {
    val signalPercent: Int get() = ((signalDbm + 100) * 2).coerceIn(0, 100)
    val band: String
        get() = when {
            frequencyMhz < 3000 -> "2.4 GHz"
            frequencyMhz < 5925 -> "5 GHz"
            else -> "6 GHz"
        }
    val channel: Int
        get() = when {
            frequencyMhz in 2412..2472 -> (frequencyMhz - 2412) / 5 + 1
            frequencyMhz == 2484 -> 14
            frequencyMhz in 5000..5895 -> (frequencyMhz - 5000) / 5
            frequencyMhz >= 5955 -> (frequencyMhz - 5950) / 5
            else -> 0
        }
    val category: Category
        get() = when {
            isHotspot -> Category.HOTSPOT
            securityLevel == SecurityLevel.SECURE -> Category.SECURE_WIFI
            securityLevel == SecurityLevel.WEAK -> Category.WEAK_WIFI
            else -> Category.OPEN_WIFI
        }
}

data class ConnectedWifi(val ssid: String, val speedMbps: Int, val signalDbm: Int, val ip: String)

data class BtDevice(
    val name: String,
    val address: String,
    val rssi: Int?,
    val paired: Boolean,
    val type: String
) {
    val signalPercent: Int? get() = rssi?.let { ((it + 100) * 2).coerceIn(0, 100) }
}

/** Miesto, kde bol zachytený najsilnejší signál siete / Bluetooth zariadenia. */
data class SavedPoint(
    val ssid: String,
    val security: String,
    val level: SecurityLevel,
    val hotspot: Boolean,
    val lat: Double,
    val lon: Double,
    val signalDbm: Int,
    val time: Long,
    val freq: Int = 2437,
    val isBt: Boolean = false,
    val address: String = ""
) {
    val key: String get() = if (isBt) "bt|$address" else "$ssid|$security"
    val category: Category
        get() = when {
            isBt -> Category.BLUETOOTH
            hotspot -> Category.HOTSPOT
            level == SecurityLevel.SECURE -> Category.SECURE_WIFI
            level == SecurityLevel.WEAK -> Category.WEAK_WIFI
            else -> Category.OPEN_WIFI
        }
}
