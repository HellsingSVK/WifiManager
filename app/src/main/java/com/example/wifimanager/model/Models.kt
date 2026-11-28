package com.example.wifimanager.model

/** Kategórie, do ktorých sa zoraďujú nájdené siete a zariadenia. */
enum class Category(val title: String, val icon: String, val description: String) {
    SECURE_WIFI("Zabezpečené WiFi", "🔒", "Chránené heslom (WPA2 / WPA3) – bezpečné"),
    WEAK_WIFI("Slabo zabezpečené WiFi", "⚠️", "Zastarané šifrovanie (WEP / WPA) – nie je bezpečné"),
    OPEN_WIFI("Free / otvorené WiFi", "🔓", "Bez hesla – dáta nemusia byť chránené"),
    HOTSPOT("Mobilné hotspoty", "📱", "Siete zdieľané z mobilných telefónov"),
    BLUETOOTH("Bluetooth", "🔵", "Spárované a okolité zariadenia")
}

enum class SecurityLevel { OPEN, WEAK, SECURE }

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
    val category: Category
        get() = when {
            isHotspot -> Category.HOTSPOT
            securityLevel == SecurityLevel.SECURE -> Category.SECURE_WIFI
            securityLevel == SecurityLevel.WEAK -> Category.WEAK_WIFI
            else -> Category.OPEN_WIFI
        }
}

data class BtDevice(
    val name: String,
    val address: String,
    val rssi: Int?,
    val paired: Boolean,
    val type: String
)

/** Jednotný záznam pre zobrazenie v zozname. */
data class Entry(
    val id: String,
    val category: Category,
    val icon: String,
    val title: String,
    val subtitle: String,
    val trailing: String
)
