package com.example.wifimanager.data

import android.content.Context

/** Offline vyhľadávanie výrobcu podľa prvých 3 bajtov MAC adresy (OUI) z assets/oui.csv. */
object OuiDb {
    @Volatile private var map: Map<String, String>? = null

    fun init(ctx: Context) {
        if (map != null) return
        map = runCatching {
            ctx.applicationContext.assets.open("oui.csv").bufferedReader().useLines { lines ->
                lines.mapNotNull {
                    val i = it.indexOf(',')
                    if (i == 6) it.substring(0, 6).uppercase() to it.substring(7).trim() else null
                }.toMap()
            }
        }.getOrDefault(emptyMap())
    }

    /** Bit "locally administered" – MAC je súkromná/náhodná alebo virtuálna. */
    private fun isLocallyAdministered(clean: String): Boolean =
        ((clean.take(2).toIntOrNull(16) ?: 0) and 0x02) != 0

    /**
     * @param isAccessPoint true pre BSSID routerov: tam bit znamená virtuálnu (napr. guest) sieť,
     * preto sa výrobca hľadá po vynulovaní bitu. Pre klientov / Bluetooth ide o náhodnú MAC.
     */
    fun vendor(mac: String?, isAccessPoint: Boolean): String? {
        if (mac.isNullOrBlank()) return null
        val clean = mac.replace(":", "").replace("-", "").uppercase()
        if (clean.length < 6) return null
        val db = map ?: return null
        if (isLocallyAdministered(clean)) {
            if (!isAccessPoint) return "Náhodná (súkromná) MAC"
            val first = (clean.take(2).toInt(16) and 0x02.inv()).toString(16).padStart(2, '0').uppercase()
            val v = db[first + clean.substring(2, 6)]
            return if (v != null) "$v (virtuálna sieť)" else "Súkromná / virtuálna MAC"
        }
        return db[clean.take(6)]
    }
}
