package com.itsyourap.rustone.jio

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.LinkProperties
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Discovers only the gateway on the currently connected Wi-Fi; it does not scan the LAN. */
object JioGatewayDiscovery {
    data class Result(
        val wifiConnected: Boolean,
        val gateway: String?,
        val reachableHttp8080: Boolean,
        val reachableHttps8443: Boolean,
        val message: String
    )

    fun discover(context: Context): Result {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork ?: return Result(false, null, false, false, "No active network")
        val caps = cm.getNetworkCapabilities(network)
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            return Result(false, null, false, false, "Connect to your JioAirFiber Wi-Fi first")
        }
        val lp: LinkProperties = cm.getLinkProperties(network)
            ?: return Result(true, null, false, false, "Wi-Fi is connected, but Android did not expose gateway details")
        val gateway = lp.routes.firstOrNull { it.isDefaultRoute }?.gateway
        val gatewayIp = gateway?.hostAddress
        if (gatewayIp.isNullOrBlank() || gateway !is Inet4Address) {
            return Result(true, gatewayIp, false, false, "Could not determine an IPv4 router gateway")
        }
        val http = canConnect(gateway, 8080)
        val https = canConnect(gateway, 8443)
        val msg = when {
            http || https -> "Jio gateway detected at $gatewayIp. Provisioning ports respond; router model/API compatibility still needs verification."
            else -> "Router detected at $gatewayIp, but the expected local provisioning ports did not respond. This may be a different AirFiber gateway firmware or voice service state."
        }
        return Result(true, gatewayIp, http, https, msg)
    }

    private fun canConnect(host: InetAddress, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), 1200) }
        true
    } catch (_: Exception) { false }
}
