package com.example.wifimanager.analysis

/** História zachytených Bluetooth zariadení počas relácie. */
data class BtSeen(
    val address: String, val name: String, val icon: String,
    val first: Long, val last: Long, val minRssi: Int, val maxRssi: Int,
    val samples: List<RssiSample>
)

/** Uložené zariadenie pre Wake-on-LAN (zobudenie jedným ťuknutím). */
data class WolDevice(val name: String, val mac: String)

/** Jeden riadok spektrálneho vodopádu: intenzita 0–100 pre každý kanál (2,4 GHz: 1–13, 5 GHz: 25 kanálov). */
data class WaterfallRow(val t: Long, val i24: List<Int>, val i5: List<Int>)
