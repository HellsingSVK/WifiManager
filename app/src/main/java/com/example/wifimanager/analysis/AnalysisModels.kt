package com.example.wifimanager.analysis

import android.net.Network
import com.example.wifimanager.model.LanDevice

/** Surový záznam jedného prístupového bodu (BSSID) zo ScanResult. */
data class ApInfo(
    val ssid: String,
    val bssid: String,
    val level: Int,
    val freq: Int,
    val centerFreq: Int,
    val widthMhz: Int,
    val wifiStandard: Int,          // ScanResult.wifiStandard (API 30+), inak 0
    val capabilities: String,
    val timestampUs: Long           // kedy bol AP naposledy zachytený (µs od štartu systému)
) {
    val hidden get() = ssid == "(skrytá sieť)"
}

data class RssiSample(val timeMs: Long, val dbm: Int)

enum class RiskLevel(val label: String) { CRITICAL("Kritické"), MEDIUM("Stredné riziko"), SECURE("Bezpečné") }

/** [risk] = SECURE znamená pozitívnu informáciu (napr. „WPA3“). */
data class SecurityIssue(val risk: RiskLevel, val text: String)

data class EvilTwinWarning(
    val targetIsSuspect: Boolean,        // true = práve zobrazený AP je ten podozrivý
    val suspectBssids: List<String>,
    val legitBssids: List<String>,
    val strongSignal: Boolean,           // podozrivý AP má porovnateľný alebo silnejší signál
    val ouiMismatch: Boolean             // podozrivý AP má iného výrobcu než ostatné AP s týmto názvom
)

enum class LoadLevel(val label: String) { LOW("Nízke"), MEDIUM("Stredné"), HIGH("Vysoké") }

data class ChannelLoad(
    val channel: Int,
    val sameChannel: Int,
    val overlapping: Int,
    val level: LoadLevel,
    val suggestion: String?
)

data class MeshInfo(val nodes: Int, val radios: Int)

data class NetworkSecurityReport(
    val ssid: String,
    val bssid: String,
    val signalDbm: Int,
    val band: String,
    val risk: RiskLevel,
    val securityLabel: String,
    val issues: List<SecurityIssue>,
    val evilTwin: EvilTwinWarning?,
    val channel: ChannelLoad,
    val channelWidthMhz: Int,
    val wifiStandard: String,
    val vendor: String?,
    val mesh: MeshInfo?,
    val bssidCountForSsid: Int
)

// ------------------------------------------------------------------ aktívna diagnostika

data class ConnectionInfo(
    val ssid: String,
    val bssid: String?,
    val network: Network,
    val ownIp: String?,
    val prefix: Int,
    val gateway: String?,
    val dns: List<String>,
    val captivePortal: Boolean,
    val validated: Boolean,
    val linkSpeedMbps: Int,
    val rssi: Int
)

data class PingStats(
    val avgMs: Double?, val jitterMs: Double?, val minMs: Double?, val maxMs: Double?,
    val lossPercent: Int, val sent: Int, val received: Int
)

data class TlsCheck(
    val host: String, val ok: Boolean, val certProblem: Boolean,
    val issuer: String?, val validUntil: Long?, val error: String?
)

data class DnsTlsResult(
    val dnsServers: List<String>,
    val expectedRecordOk: Boolean?,      // one.one.one.one musí vracať 1.1.1.1 / 1.0.0.1
    val resolvedProbe: List<String>,
    val resolvedExample: List<String>,
    val privateAnswer: Boolean,          // verejná doména sa preložila na privátnu adresu
    val tls: List<TlsCheck>
) {
    val suspicious get() = expectedRecordOk == false || privateAnswer || tls.any { it.certProblem }
}

enum class SpeedPhase { IDLE, DOWNLOAD, UPLOAD, DONE, ERROR }

data class ActiveDiagnosticsState(
    val connection: ConnectionInfo? = null,
    val unlocked: Boolean = false,
    val captivePortal: Boolean = false,
    val validated: Boolean? = null,

    val pingRunning: Boolean = false,
    val gatewayPing: PingStats? = null,
    val internetPing: PingStats? = null,

    val speedPhase: SpeedPhase = SpeedPhase.IDLE,
    val liveMbps: Double = 0.0,
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val speedError: String? = null,

    val dnsRunning: Boolean = false,
    val dnsTls: DnsTlsResult? = null,

    val lanScanning: Boolean = false,
    val lanProgress: Float = 0f,
    val lanDevices: List<LanDevice> = emptyList(),
    val lanMacAvailable: Boolean = true,
    val lanError: String? = null
)
