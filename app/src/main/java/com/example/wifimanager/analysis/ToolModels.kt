package com.example.wifimanager.analysis

/** História zachytených Bluetooth zariadení počas relácie. */
data class BtSeen(
    val address: String, val name: String, val icon: String,
    val first: Long, val last: Long, val minRssi: Int, val maxRssi: Int,
    val samples: List<RssiSample>
)
