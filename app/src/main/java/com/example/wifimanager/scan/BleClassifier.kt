package com.example.wifimanager.scan

import android.bluetooth.BluetoothClass
import android.bluetooth.le.ScanResult
import android.os.ParcelUuid

/** Určuje typ BLE / Bluetooth zariadenia z reklamného paketu, služieb, názvu a triedy zariadenia. */
object BleClassifier {
    data class Info(
        val icon: String, val label: String, val manufacturer: String?,
        val services: List<String>, val tracker: String?
    )

    private val COMPANIES = mapOf(
        0x004C to "Apple", 0x0006 to "Microsoft", 0x0075 to "Samsung", 0x00E0 to "Google",
        0x0087 to "Garmin", 0x012D to "Sony", 0x009E to "Bose", 0x0171 to "Amazon",
        0x038F to "Xiaomi", 0x0157 to "Huami (Amazfit)", 0x02E5 to "Espressif",
        0x0059 to "Nordic Semiconductor", 0x001D to "Qualcomm", 0x0002 to "Intel",
        0x000F to "Broadcom", 0x00C4 to "LG"
    )

    private val SERVICES = mapOf(
        0x180D to "Tep srdca", 0x180F to "Batéria", 0x1812 to "HID (klávesnica/myš)",
        0x181A to "Senzor prostredia", 0x1816 to "Cyklosenzor", 0x1809 to "Teplomer",
        0x1826 to "Fitness stroj", 0xFEAA to "Eddystone", 0xFD6F to "Expozičné oznámenia",
        0xFEED to "Tile", 0xFEEC to "Tile", 0xFD84 to "Tile", 0xFE33 to "Chipolo",
        0xFD5A to "Samsung SmartTag", 0xFE2C to "Google Fast Pair", 0x1802 to "Immediate Alert"
    )

    private const val BASE = "-0000-1000-8000-00805f9b34fb"

    /** 16-bitové UUID z 128-bitového, ak používa Bluetooth base UUID. */
    private fun short(u: ParcelUuid): Int? {
        val s = u.uuid.toString().lowercase()
        return if (s.endsWith(BASE) && s.startsWith("0000")) s.substring(4, 8).toIntOrNull(16) else null
    }

    fun classify(sr: ScanResult, name: String?): Info {
        val rec = sr.scanRecord
        var manu: String? = null
        var appleType: Int? = null
        rec?.manufacturerSpecificData?.let { sd ->
            if (sd.size() > 0) {
                val id = sd.keyAt(0)
                manu = COMPANIES[id] ?: "ID 0x%04X".format(id)
                if (id == 0x004C) appleType = sd.valueAt(0)?.firstOrNull()?.toInt()?.and(0xFF)
            }
        }
        val uuids = buildList {
            rec?.serviceUuids?.forEach { short(it)?.let(::add) }
            rec?.serviceData?.keys?.forEach { short(it)?.let(::add) }
        }.distinct()
        val svcNames = uuids.mapNotNull { SERVICES[it] }
        val ln = (name ?: "").lowercase()

        // Google Find Hub (FMDN) vysiela Eddystone rámec 0x40 / 0x41
        val fmdn = rec?.serviceData?.entries
            ?.firstOrNull { short(it.key) == 0xFEAA }?.value?.firstOrNull()?.toInt()?.and(0xFF)
            ?.let { it == 0x40 || it == 0x41 } == true

        val tracker = when {
            appleType == 0x12 -> "Apple Find My (AirTag / sledovač)"
            0xFD5A in uuids || ln.contains("smarttag") -> "Samsung SmartTag"
            uuids.any { it == 0xFEED || it == 0xFEEC || it == 0xFD84 } || ln.startsWith("tile") -> "Tile"
            0xFE33 in uuids || ln.contains("chipolo") -> "Chipolo"
            fmdn -> "Google Find Hub tag"
            ln.contains("airtag") -> "AirTag"
            else -> null
        }
        if (tracker != null) return Info("📍", "Sledovač", manu, svcNames, tracker)

        when (appleType) {
            0x07 -> return Info("🎧", "Slúchadlá Apple (AirPods)", manu, svcNames, null)
            0x09 -> return Info("📺", "Apple TV / AirPlay", manu, svcNames, null)
            0x02 -> return Info("📍", "Maják (iBeacon)", manu, svcNames, null)
            0x06 -> return Info("🏠", "Zariadenie HomeKit", manu, svcNames, null)
            0x10, 0x0C, 0x0F, 0x0B, 0x05 -> return Info("🍎", "Zariadenie Apple", manu, svcNames, null)
        }
        when {
            0xFEAA in uuids -> return Info("📍", "Maják (Eddystone)", manu, svcNames, null)
            0x180D in uuids -> return Info("⌚", "Hrudný pás / hodinky", manu, svcNames, null)
            0x1812 in uuids -> return Info("⌨", "Klávesnica / myš / ovládač", manu, svcNames, null)
            0x1816 in uuids -> return Info("🚴", "Cyklosenzor", manu, svcNames, null)
            0x181A in uuids || 0x1809 in uuids -> return Info("🌡", "Senzor / teplomer", manu, svcNames, null)
            0xFE2C in uuids -> return Info("🎧", "Slúchadlá / príslušenstvo (Fast Pair)", manu, svcNames, null)
            0xFD6F in uuids -> return Info("📱", "Telefón (expozičné oznámenia)", manu, svcNames, null)
        }
        byName(ln)?.let { return Info(it.first, it.second, manu, svcNames, null) }
        when (manu) {
            "Garmin" -> return Info("⌚", "Garmin zariadenie", manu, svcNames, null)
            "Xiaomi", "Huami (Amazfit)" -> return Info("⌚", "Náramok / hodinky", manu, svcNames, null)
            "Samsung" -> return Info("📱", "Zariadenie Samsung", manu, svcNames, null)
            "Microsoft" -> return Info("💻", "Zariadenie Microsoft", manu, svcNames, null)
            "Google" -> return Info("📱", "Zariadenie Google", manu, svcNames, null)
            "Espressif" -> return Info("💡", "IoT zariadenie", manu, svcNames, null)
        }
        return Info("🔵", "BLE zariadenie", manu, svcNames, null)
    }

    /** Odhad podľa názvu (malé písmená). */
    fun byName(ln: String): Pair<String, String>? = when {
        ln.isBlank() -> null
        listOf("airpods", "buds", "headphone", "headset", "wh-1000", "wf-1000", "jabra", "earbud", "earphone", "soundcore").any { ln.contains(it) } ->
            "🎧" to "Slúchadlá"
        listOf("watch", "band", "fitbit", "amazfit", "garmin", "forerunner", "vivo", "mi smart").any { ln.contains(it) } ->
            "⌚" to "Hodinky / náramok"
        listOf("tv", "bravia", "roku", "chromecast", "fire tv", "[lg]", "webos").any { ln.contains(it) } ->
            "📺" to "TV / streamovacie zariadenie"
        listOf("speaker", "soundbar", "jbl", "sonos", "echo", "homepod", "boombox", "flip", "charge").any { ln.contains(it) } ->
            "🔊" to "Reproduktor"
        listOf("mouse", "keyboard", "mx master", "mx keys", "trackpad").any { ln.contains(it) } -> "⌨" to "Myš / klávesnica"
        listOf("bulb", "hue", "light", "led", "lamp").any { ln.contains(it) } -> "💡" to "Svetlo / LED"
        listOf("car", "auto", "carplay", "bmw", "audi", "skoda", "škoda", "toyota").any { ln.contains(it) } -> "🚗" to "Auto / handsfree"
        listOf("printer", "canon", "epson", "hp ").any { ln.contains(it) } -> "🖨" to "Tlačiareň"
        listOf("scale", "thermo", "oximeter", "glucose", "bp").any { ln.contains(it) } -> "❤️" to "Zdravotný senzor"
        else -> null
    }

    /** Klasické Bluetooth zariadenie podľa BluetoothClass. */
    fun classic(bc: BluetoothClass?): Pair<String, String> {
        if (bc == null) return "🔵" to "Zariadenie"
        return when (bc.deviceClass) {
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES, BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
            BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> "🎧" to "Slúchadlá / handsfree"
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO -> "🔊" to "Reproduktor"
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_MONITOR, BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER ->
                "📺" to "TV / monitor"
            BluetoothClass.Device.WEARABLE_WRIST_WATCH -> "⌚" to "Hodinky"
            else -> when (bc.majorDeviceClass) {
                BluetoothClass.Device.Major.PHONE -> "📱" to "Telefón"
                BluetoothClass.Device.Major.COMPUTER -> "💻" to "Počítač"
                BluetoothClass.Device.Major.PERIPHERAL -> "⌨" to "Periférie"
                BluetoothClass.Device.Major.WEARABLE -> "⌚" to "Nositeľné"
                BluetoothClass.Device.Major.HEALTH -> "❤️" to "Zdravie"
                BluetoothClass.Device.Major.AUDIO_VIDEO -> "🔊" to "Audio / video"
                else -> "🔵" to "Zariadenie"
            }
        }
    }
}
