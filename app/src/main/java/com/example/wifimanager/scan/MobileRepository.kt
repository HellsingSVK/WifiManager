package com.example.wifimanager.scan

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.telephony.*
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.example.wifimanager.analysis.CellData
import com.example.wifimanager.analysis.MobileSnapshot
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Mobilná sieť cez TelephonyManager: RSRP/RSRQ/SINR, typ pripojenia, Cell ID a pásmo. */
class MobileRepository(context: Context) {
    private val app = context.applicationContext
    private val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    @Volatile private var overrideType = 0
    private var displayCb: Any? = null

    private fun has(p: String) = ContextCompat.checkSelfPermission(app, p) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------ 5G NSA / LTE+ (TelephonyDisplayInfo, API 31+)
    @SuppressLint("MissingPermission")
    fun startDisplayListener() {
        if (Build.VERSION.SDK_INT < 31 || displayCb != null || !has(Manifest.permission.READ_PHONE_STATE)) return
        register31()
    }

    @RequiresApi(31)
    @SuppressLint("MissingPermission")
    private fun register31() {
        val c = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
            override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) { overrideType = info.overrideNetworkType }
        }
        runCatching { tm.registerTelephonyCallback(ContextCompat.getMainExecutor(app), c); displayCb = c }
    }

    fun stopDisplayListener() {
        if (Build.VERSION.SDK_INT >= 31) (displayCb as? TelephonyCallback)?.let { runCatching { tm.unregisterTelephonyCallback(it) } }
        displayCb = null
    }

    // ------------------------------------------------------------ snapshot
    @SuppressLint("MissingPermission")
    fun snapshot(): MobileSnapshot {
        val loc = has(Manifest.permission.ACCESS_FINE_LOCATION)
        val phone = has(Manifest.permission.READ_PHONE_STATE)
        val netType = if (phone || Build.VERSION.SDK_INT < 30) runCatching { tm.dataNetworkType }.getOrNull() else null
        val infos = if (loc) runCatching { tm.allCellInfo }.getOrNull().orEmpty() else emptyList()
        val cells = infos.mapNotNull { toCell(it) }.sortedByDescending { it.registered }
        val label = connectionLabel(netType, cells)
        val note = when {
            !loc -> "Chýba povolenie na polohu – bez neho Android nevydá údaje o bunkách."
            !phone && Build.VERSION.SDK_INT >= 30 -> "Povoľ „Stav telefónu“ pre presný typ pripojenia (5G SA / NSA)."
            cells.isEmpty() -> "Žiadne údaje o bunkách (SIM chýba, letový režim alebo bez pokrytia)."
            else -> null
        }
        return MobileSnapshot(
            operator = tm.networkOperatorName?.takeIf { it.isNotBlank() },
            mccMnc = tm.networkOperator?.takeIf { it.isNotBlank() },
            connection = label, roaming = tm.isNetworkRoaming, cells = cells,
            hasLocationPermission = loc, hasPhonePermission = phone, note = note
        )
    }

    private fun connectionLabel(type: Int?, cells: List<CellData>): String {
        val nrActive = cells.any { it.tech == "NR" && (it.rsrp ?: -200) > -140 }
        return when {
            type == 20 -> "5G SA"                                                  // NETWORK_TYPE_NR
            type == TelephonyManager.NETWORK_TYPE_LTE || type == 19 -> when {
                overrideType == 3 || overrideType == 4 -> "5G NSA"
                overrideType == 5 -> "5G NSA (5G+)"
                overrideType == 2 -> "LTE-A Pro (5Ge)"
                overrideType == 1 || type == 19 -> "LTE+ (agregácia nosných)"
                nrActive -> "5G NSA (odhad)"
                else -> "LTE (4G)"
            }
            type == TelephonyManager.NETWORK_TYPE_HSPAP -> "3G HSPA+"
            type == TelephonyManager.NETWORK_TYPE_HSDPA || type == TelephonyManager.NETWORK_TYPE_HSUPA ||
                type == TelephonyManager.NETWORK_TYPE_HSPA -> "3G HSPA"
            type == TelephonyManager.NETWORK_TYPE_UMTS -> "3G UMTS"
            type == TelephonyManager.NETWORK_TYPE_EDGE || type == TelephonyManager.NETWORK_TYPE_GPRS -> "2G EDGE/GPRS"
            cells.any { it.tech == "LTE" } -> "LTE (4G)"
            cells.any { it.tech == "NR" } -> "5G"
            else -> "Neznáme"
        }
    }

    private fun ok(v: Int) = v != Int.MAX_VALUE && v != CellInfo.UNAVAILABLE
    private fun n(v: Int): Int? = v.takeIf { ok(it) }

    private fun toCell(ci: CellInfo): CellData? = when {
        ci is CellInfoLte -> lte(ci)
        Build.VERSION.SDK_INT >= 29 && ci is CellInfoNr -> nr(ci)
        ci is CellInfoWcdma -> {
            val s = ci.cellSignalStrength
            CellData("WCDMA", ci.isRegistered, n(ci.cellIdentity.cid)?.toString(), n(ci.cellIdentity.psc), n(ci.cellIdentity.lac),
                n(ci.cellIdentity.uarfcn), null, null, n(s.dbm), null, null, s.level, null)
        }
        ci is CellInfoGsm -> {
            val s = ci.cellSignalStrength
            CellData("GSM", ci.isRegistered, n(ci.cellIdentity.cid)?.toString(), null, n(ci.cellIdentity.lac),
                n(ci.cellIdentity.arfcn), null, null, n(s.dbm), null, null, s.level, n(s.timingAdvance))
        }
        else -> null
    }

    private fun lte(ci: CellInfoLte): CellData {
        val id = ci.cellIdentity
        val s = ci.cellSignalStrength
        val earfcn = n(id.earfcn)
        var band: Int? = null
        if (Build.VERSION.SDK_INT >= 30) band = id.bands.firstOrNull()
        if (band == null && earfcn != null) band = Bands.lteBand(earfcn)
        return CellData(
            "LTE", ci.isRegistered, n(id.ci)?.toString(), n(id.pci), n(id.tac), earfcn,
            band?.let { Bands.lteText(it) }, earfcn?.let { Bands.lteDlMhz(it) },
            n(s.rsrp), n(s.rsrq), n(s.rssnr), s.level, n(s.timingAdvance)
        )
    }

    @RequiresApi(29)
    private fun nr(ci: CellInfoNr): CellData {
        val id = ci.cellIdentity as CellIdentityNr
        val s = ci.cellSignalStrength as CellSignalStrengthNr
        val arfcn = n(id.nrarfcn)
        val freq = arfcn?.let { Bands.nrFreqMhz(it) }
        var band: Int? = null
        if (Build.VERSION.SDK_INT >= 30) band = id.bands.firstOrNull()
        if (band == null && freq != null) band = Bands.nrBand(freq)
        val nci = id.nci.takeIf { it != Long.MAX_VALUE && it != CellInfo.UNAVAILABLE_LONG }
        return CellData(
            "NR", ci.isRegistered, nci?.toString(), n(id.pci), n(id.tac), arfcn,
            band?.let { Bands.nrText(it) }, freq, n(s.ssRsrp), n(s.ssRsrq), n(s.ssSinr), s.level, null
        )
    }

    // ------------------------------------------------------------ mobilná sieť na porovnanie rýchlosti
    /** Vyžiada mobilnú sieť aj keď je telefón na Wi-Fi. Po použití zavolaj [release]. */
    suspend fun acquireCellular(timeoutMs: Int = 8000): Pair<Network, ConnectivityManager.NetworkCallback>? =
        suspendCancellableCoroutine { cont ->
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { if (cont.isActive) cont.resume(network to this) }
                override fun onUnavailable() { if (cont.isActive) cont.resume(null) }
            }
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            try { cm.requestNetwork(req, cb, timeoutMs) } catch (e: Exception) { if (cont.isActive) cont.resume(null) }
            cont.invokeOnCancellation { runCatching { cm.unregisterNetworkCallback(cb) } }
        }

    fun release(cb: ConnectivityManager.NetworkCallback) { runCatching { cm.unregisterNetworkCallback(cb) } }
}

/** Prevod EARFCN / NR-ARFCN na pásmo a frekvenciu (najbežnejšie európske pásma). */
object Bands {
    private val LTE_RANGES = listOf(
        1 to (0..599), 2 to (600..1199), 3 to (1200..1949), 4 to (1950..2399), 5 to (2400..2649),
        7 to (2750..3449), 8 to (3450..3799), 12 to (5010..5179), 13 to (5180..5279), 17 to (5730..5849),
        20 to (6150..6449), 25 to (8040..8689), 26 to (8690..9039), 28 to (9210..9659),
        38 to (37750..38249), 39 to (38250..38649), 40 to (38650..39649), 41 to (39650..41589),
        66 to (66436..67335), 71 to (68586..68935)
    )
    private val LTE_FREQ = mapOf(
        1 to "2100", 2 to "1900", 3 to "1800", 4 to "1700/2100", 5 to "850", 7 to "2600", 8 to "900", 12 to "700",
        13 to "700", 17 to "700", 20 to "800", 25 to "1900", 26 to "850", 28 to "700", 38 to "2600 TDD",
        39 to "1900 TDD", 40 to "2300 TDD", 41 to "2500 TDD", 66 to "1700/2100", 71 to "600"
    )
    private val LTE_DL_START = mapOf(
        1 to (2110.0 to 0), 2 to (1930.0 to 600), 3 to (1805.0 to 1200), 4 to (2110.0 to 1950), 5 to (869.0 to 2400),
        7 to (2620.0 to 2750), 8 to (925.0 to 3450), 12 to (729.0 to 5010), 13 to (746.0 to 5180), 17 to (734.0 to 5730),
        20 to (791.0 to 6150), 25 to (1930.0 to 8040), 26 to (859.0 to 8690), 28 to (758.0 to 9210),
        38 to (2570.0 to 37750), 39 to (1880.0 to 38250), 40 to (2300.0 to 38650), 41 to (2496.0 to 39650),
        66 to (2110.0 to 66436), 71 to (617.0 to 68586)
    )

    fun lteBand(earfcn: Int): Int? = LTE_RANGES.firstOrNull { earfcn in it.second }?.first
    fun lteDlMhz(earfcn: Int): Double? {
        val b = lteBand(earfcn) ?: return null
        val (f0, n0) = LTE_DL_START[b] ?: return null
        return f0 + 0.1 * (earfcn - n0)
    }
    fun lteText(b: Int) = "B$b" + (LTE_FREQ[b]?.let { " ($it MHz)" } ?: "")

    private val NR_FREQ = mapOf(
        1 to "2100", 3 to "1800", 5 to "850", 7 to "2600", 8 to "900", 20 to "800", 28 to "700", 38 to "2600 TDD",
        40 to "2300 TDD", 41 to "2500 TDD", 66 to "2100", 71 to "600", 75 to "1500 SDL", 77 to "3700 TDD",
        78 to "3500 TDD", 257 to "28 GHz mmWave", 258 to "26 GHz mmWave", 260 to "39 GHz mmWave", 261 to "28 GHz mmWave"
    )
    /** NR-ARFCN → MHz (3GPP TS 38.104 – globálna rastrová mriežka). */
    fun nrFreqMhz(n: Int): Double? = when {
        n in 0..599999 -> 0.005 * n
        n in 600000..2016666 -> 3000.0 + 0.015 * (n - 600000)
        n in 2016667..3279165 -> 24250.08 + 0.06 * (n - 2016667)
        else -> null
    }
    fun nrBand(mhz: Double): Int? = when {
        mhz in 2110.0..2170.0 -> 1; mhz in 1805.0..1880.0 -> 3; mhz in 869.0..894.0 -> 5
        mhz in 2620.0..2690.0 -> 7; mhz in 925.0..960.0 -> 8; mhz in 791.0..821.0 -> 20
        mhz in 758.0..803.0 -> 28; mhz in 2570.0..2620.0 -> 38; mhz in 2300.0..2400.0 -> 40
        mhz in 2496.0..2690.0 -> 41; mhz in 617.0..652.0 -> 71; mhz in 1432.0..1517.0 -> 75
        mhz in 3300.0..3800.0 -> 78; mhz in 3800.0..4200.0 -> 77
        mhz in 24250.0..27500.0 -> 258; mhz in 27500.0..29500.0 -> 261; mhz in 37000.0..40000.0 -> 260
        else -> null
    }
    fun nrText(b: Int) = "n$b" + (NR_FREQ[b]?.let { if (it.contains("GHz")) " ($it)" else " ($it MHz)" } ?: "")
}
