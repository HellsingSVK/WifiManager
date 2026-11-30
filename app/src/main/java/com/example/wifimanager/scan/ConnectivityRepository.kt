package com.example.wifimanager.scan

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import com.example.wifimanager.analysis.ConnectionInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address

/** Sleduje pripojenie k WiFi cez ConnectivityManager.NetworkCallback (TRANSPORT_WIFI). */
class ConnectivityRepository(context: Context) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wm = app.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val _info = MutableStateFlow<ConnectionInfo?>(null)
    val info: StateFlow<ConnectionInfo?> = _info

    private var callback: ConnectivityManager.NetworkCallback? = null
    private var net: Network? = null
    private var lp: LinkProperties? = null
    private var caps: NetworkCapabilities? = null

    fun start() {
        stop()
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { net = network; publish() }
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) { net = network; caps = c; publish() }
            override fun onLinkPropertiesChanged(network: Network, l: LinkProperties) { net = network; lp = l; publish() }
            override fun onLost(network: Network) {
                if (net == network) { net = null; lp = null; caps = null; _info.value = null }
            }
        }
        callback = cb
        runCatching { cm.registerNetworkCallback(request, cb) }
    }

    fun stop() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null; net = null; lp = null; caps = null; _info.value = null
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun publish() {
        val n = net ?: return
        val wi = runCatching { wm.connectionInfo }.getOrNull()
        val ssid = wi?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" } ?: return
        val bssid = wi.bssid?.takeIf { it != "02:00:00:00:00:00" }
        val v4 = lp?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            ?: NetTools.gateway(app)
        _info.value = ConnectionInfo(
            ssid = ssid,
            bssid = bssid,
            network = n,
            ownIp = v4?.address?.hostAddress ?: NetTools.ownIp(app),
            prefix = v4?.prefixLength ?: 24,
            gateway = gateway,
            dns = lp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty(),
            captivePortal = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            linkSpeedMbps = wi.linkSpeed,
            rssi = wi.rssi
        )
    }
}
