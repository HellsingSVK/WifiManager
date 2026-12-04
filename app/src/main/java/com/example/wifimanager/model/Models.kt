package com.example.wifimanager.model

/** Kategórie, do ktorých sa zoraďujú nájdené siete a zariadenia. */
enum class Category(val title: String, val chip: String, val icon: String, val description: String) {
    SECURE_WIFI("Zabezpečené WiFi", "Zabezpečené", "🔒", "Chránené heslom (WPA2 / WPA3) – bezpečné"),
    WEAK_WIFI("Slabo zabezpečené WiFi", "Slabé", "⚠️", "Zastarané šifrovanie (WEP / WPA) – nie je bezpečné"),
    OPEN_WIFI("Free / otvorené WiFi", "Free", "🔓", "Bez hesla – dáta nemusia byť chránené"),
    HOTSPOT("Mobilné hotspoty", "Hotspoty", "📱", "Siete zdieľané z mobilných telefónov"),
    BT_PAIRED("Spárované Bluetooth", "Spárované", "🔗", "Zariadenia spárované s telefónom"),
    BT_NEARBY("Bluetooth v okolí", "V okolí", "🔍", "Nespárované zariadenia v dosahu – môžeš ich spárovať"),
    /** Všetky Bluetooth zariadenia dohromady (radar, mapa, súhrn) – v zozname sa nezobrazuje. */
    BLUETOOTH("Bluetooth", "Bluetooth", "🔵", "Spárované a okolité zariadenia")
}

fun Category.isBluetooth() = this == Category.BLUETOOTH || this == Category.BT_PAIRED || this == Category.BT_NEARBY

enum class SecurityLevel { OPEN, WEAK, SECURE }

enum class ViewMode(val label: String) { LIST("📋 Zoznam"), RADAR("📡 Radar"), MAP("🗺 Mapa"), LAN("🖧 LAN"), MOBILE("📶 Mobil"), TOOLS("🧰 Nástroje") }

enum class Sort(val label: String) { SIGNAL("Signál"), NAME("Názov A–Z") }

data class WifiNet(
    val ssid: String,
    val bssid: String,
    val signalDbm: Int,
    val frequencyMhz: Int,
    val securityLabel: String,
    val securityLevel: SecurityLevel,
    val isHotspot: Boolean,
    val capabilities: String = ""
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
    val type: String,
    val isBle: Boolean = false,
    val txPower: Int? = null,                 // vysielací výkon z reklamného paketu (dBm)
    val kindIcon: String = "🔵",
    val kindLabel: String? = null,            // slúchadlá, hodinky, TV, sledovač…
    val manufacturer: String? = null,
    val services: List<String> = emptyList(),
    val trackerName: String? = null,          // AirTag / SmartTag / Tile…
    val battery: Int? = null,                 // % (prečítané cez GATT Battery Service)
    val connectable: Boolean = false,
    val connected: Boolean = false            // aktuálne pripojené (ACL / profil / GATT)
) {
    val signalPercent: Int? get() = rssi?.let { ((it + 100) * 2).coerceIn(0, 100) }
    val isTracker: Boolean get() = trackerName != null

    /** Výkon v 1 m ≈ Tx Power − 41 dB (voľný priestor, 2,4 GHz); bez Tx Power sa použije −59 dBm. */
    val distanceM: Double?
        get() {
            val r = rssi ?: return null
            val at1m = txPower?.let { it - 41 } ?: -59
            return Math.pow(10.0, (at1m - r) / 20.0).coerceIn(0.1, 100.0)
        }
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

enum class TwinRisk { NONE, HAS_OPEN_TWIN, SUSPECT, HIGH }

/** Zariadenie nájdené pri skene lokálnej siete. */
data class LanDevice(
    val ip: String,
    val mac: String? = null,
    val vendor: String? = null,
    val hostname: String? = null,
    val services: List<String> = emptyList(),
    val ports: List<Int> = emptyList(),
    val info: String? = null,
    val isGateway: Boolean = false,
    val isSelf: Boolean = false
) {
    /** (ikona, popis typu) – odhad podľa portov, služieb a výrobcu. */
    val kind: Pair<String, String>
        get() {
            val s = services.joinToString(" ").lowercase()
            val v = (vendor ?: "").lowercase()
            return when {
                isSelf -> "📱" to "Tento telefón"
                isGateway -> "📡" to "Router / brána"
                9100 in ports || 631 in ports || "ipp" in s || "printer" in s -> "🖨" to "Tlačiareň"
                8009 in ports || "googlecast" in s -> "📺" to "Chromecast / TV"
                "airplay" in s || "raop" in s || 7000 in ports -> "📺" to "AirPlay zariadenie"
                554 in ports || "camera" in v || "hikvision" in v || "dahua" in v || "axis" in v -> "📷" to "Kamera"
                62078 in ports || "apple" in v -> "🍎" to "Zariadenie Apple"
                445 in ports || 139 in ports || "smb" in s -> "💻" to "Počítač / NAS"
                "espressif" in v || "iot" in v -> "💡" to "IoT zariadenie"
                22 in ports -> "🖥" to "Server (SSH)"
                80 in ports || 443 in ports || 8080 in ports -> "🌐" to "Zariadenie s webovým rozhraním"
                else -> "🔌" to "Zariadenie"
            }
        }
    val displayName: String get() = hostname ?: info?.take(32) ?: vendor ?: kind.second
}

fun portLabel(p: Int): String = when (p) {
    21 -> "FTP"; 22 -> "SSH"; 23 -> "Telnet"; 53 -> "DNS"; 80 -> "HTTP"; 139 -> "NetBIOS"
    443 -> "HTTPS"; 445 -> "SMB"; 548 -> "AFP"; 554 -> "RTSP"; 631 -> "IPP"; 3389 -> "RDP"
    5000 -> "UPnP/NAS"; 7000 -> "AirPlay"; 8009 -> "Cast"; 8080 -> "HTTP-alt"; 8443 -> "HTTPS-alt"
    9100 -> "Tlač"; 62078 -> "iOS sync"; else -> "$p"
}
