package com.example.wifimanager.analysis

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

data class ChannelScore(val channel: Int, val load: Int, val apCount: Int)   // load 0–100
data class ApCurve(val ssid: String, val channel: Double, val rssi: Int, val widthMhz: Int)
data class ChannelAdvice(
    val ch24: List<ChannelScore>, val ch5: List<ChannelScore>,
    val best24: Int?, val best5: Int?, val curves24: List<ApCurve>,
    val abs24: List<Int> = emptyList(),     // absolútna intenzita 0–100 (pre vodopád), poradie kanálov 1–13
    val abs5: List<Int> = emptyList()       // poradie podľa [ALL_5]
)

/** Zaťaženie kanálov a odporúčanie najvoľnejšieho kanála (2,4 a 5 GHz). */
object ChannelAnalyzer {
    private val NON_DFS_5 = listOf(36, 40, 44, 48, 149, 153, 157, 161, 165)
    val ALL_5 = listOf(36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144, 149, 153, 157, 161, 165)

    private fun w(rssi: Int) = 10.0.pow((rssi + 100) / 20.0)

    fun analyze(aps: List<ApInfo>): ChannelAdvice {
        val a24 = aps.filter { it.freq < 3000 }
        val a5 = aps.filter { it.freq in 4900..5900 }

        // 2,4 GHz: kanály sú po 5 MHz, 20 MHz signál zasahuje ±4 kanály
        val raw24 = (1..13).associateWith { c ->
            a24.sumOf { ap ->
                val center = if (ap.widthMhz > 20 && ap.centerFreq > 0) ap.centerFreq else ap.freq
                val ch = (center - 2407) / 5.0
                w(ap.level) * maxOf(0.0, 1 - abs(c - ch) / 4.0)
            }
        }
        val max24 = raw24.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val ch24 = raw24.map { (c, v) ->
            ChannelScore(c, (v / max24 * 100).toInt(), a24.count { abs(((it.freq - 2407) / 5) - c) <= 2 })
        }
        val best24 = listOf(1, 6, 11).minByOrNull { raw24[it] ?: 0.0 }

        // 5 GHz: AP zaberá celú šírku kanála
        val raw5 = ALL_5.associateWith { c ->
            val f = 5000 + 5 * c
            a5.sumOf { ap ->
                val center = if (ap.widthMhz > 20 && ap.centerFreq > 0) ap.centerFreq else ap.freq
                val half = maxOf(ap.widthMhz, 20) / 2.0
                if (abs(f - center) < half) w(ap.level) else 0.0
            }
        }
        val max5 = raw5.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val ch5 = ALL_5.map { c ->
            val f = 5000 + 5 * c
            ChannelScore(c, ((raw5[c] ?: 0.0) / max5 * 100).toInt(),
                a5.count { abs(f - (if (it.widthMhz > 20 && it.centerFreq > 0) it.centerFreq else it.freq)) < maxOf(it.widthMhz, 20) / 2.0 })
        }
        val best5 = if (a5.isEmpty()) null else NON_DFS_5.minByOrNull { raw5[it] ?: 0.0 }

        val curves = a24.map { ApCurve(it.ssid, (it.freq - 2407) / 5.0, it.level, it.widthMhz) }
        // absolútna škála: 20·log10(súčet výkonov) ≈ dB nad šumom, 70 dB = plná intenzita
        fun level(v: Double) = if (v <= 0.0) 0 else (20 * log10(v) / 70.0 * 100).toInt().coerceIn(0, 100)
        return ChannelAdvice(ch24, ch5, best24, best5, curves, raw24.values.map(::level), ALL_5.map { level(raw5[it] ?: 0.0) })
    }
}
