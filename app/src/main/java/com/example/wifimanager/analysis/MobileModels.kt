package com.example.wifimanager.analysis

data class CellData(
    val tech: String,               // LTE / NR / WCDMA / GSM
    val registered: Boolean,
    val cellId: String?,
    val pci: Int?, val tac: Int?, val arfcn: Int?,
    val bandText: String?,          // napr. "B20 (800 MHz)" alebo "n78 (3500 MHz)"
    val freqMhz: Double?,
    val rsrp: Int?, val rsrq: Int?, val sinr: Int?,
    val level: Int?,                // 0–4
    val timingAdvance: Int?
)

data class MobileSnapshot(
    val operator: String?,
    val mccMnc: String?,
    val connection: String,         // 5G SA / 5G NSA / LTE+ / LTE / 3G / 2G
    val roaming: Boolean,
    val cells: List<CellData>,
    val hasLocationPermission: Boolean,
    val hasPhonePermission: Boolean,
    val note: String? = null
)

data class CompareState(
    val running: Boolean = false,
    val phase: String = "",
    val liveMbps: Double = 0.0,
    val wifiMbps: Double? = null,
    val mobMbps: Double? = null,
    val wifiPingMs: Double? = null,
    val mobPingMs: Double? = null,
    val error: String? = null
)
