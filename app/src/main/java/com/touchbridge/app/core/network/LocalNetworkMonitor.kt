package com.touchbridge.app.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

data class LocalNetworkSnapshot(
    val isLocalNetworkAvailable: Boolean = false,
    val transportLabel: String = "No active Wi-Fi or Ethernet",
    val ipv4Addresses: List<String> = emptyList(),
)

/**
 * Read-only local network interface and transport observer used by Controller and Receiver
 * readiness views. Opens no sockets and exposes no network endpoints.
 */
object LocalNetworkMonitor {

    fun getSnapshot(context: Context): LocalNetworkSnapshot {
        val ipv4 = enumerateLocalIpv4Addresses()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val capabilities = if (activeNetwork != null) cm.getNetworkCapabilities(activeNetwork) else null

        val hasWifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasEthernet = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        val transport = when {
            hasWifi -> "Wi-Fi connected"
            hasEthernet -> "Ethernet connected"
            ipv4.isNotEmpty() -> "Local interface active"
            else -> "No active Wi-Fi or LAN interface"
        }

        return LocalNetworkSnapshot(
            isLocalNetworkAvailable = hasWifi || hasEthernet || ipv4.isNotEmpty(),
            transportLabel = transport,
            ipv4Addresses = ipv4,
        )
    }

    fun enumerateLocalIpv4Addresses(): List<String> {
        return try {
            val addresses = mutableListOf<String>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val inetAddresses = iface.inetAddresses
                while (inetAddresses.hasMoreElements()) {
                    val addr = inetAddresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val hostAddress = addr.hostAddress
                        if (!hostAddress.isNullOrBlank()) {
                            addresses.add("${iface.displayName}: $hostAddress")
                        }
                    }
                }
            }
            addresses.sorted()
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
