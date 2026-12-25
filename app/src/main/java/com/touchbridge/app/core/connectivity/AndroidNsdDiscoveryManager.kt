package com.touchbridge.app.core.connectivity

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

sealed interface DiscoveryScanStatus {
    data object Idle : DiscoveryScanStatus
    data object Scanning : DiscoveryScanStatus
    data class TimedOutEmpty(val message: String) : DiscoveryScanStatus
    data class Error(val message: String) : DiscoveryScanStatus
}

sealed interface AdvertisementStatus {
    data object Stopped : AdvertisementStatus
    data class Registered(val serviceName: String, val port: Int) : AdvertisementStatus
    data class Error(val reason: String) : AdvertisementStatus
}

/**
 * Manages Android NsdManager service registration (Receiver) and browsing/resolution (Controller),
 * while safely handling API 34+ ServiceInfoCallback, duplicate/stale cleanup, and Wi-Fi changes.
 */
class AndroidNsdDiscoveryManager(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val registry = DiscoveryRegistry()
    private val mainOrIoExecutor: Executor = Executor { cmd -> scope.launch { cmd.run() } }

    private val _receivers = MutableStateFlow<List<DiscoveredReceiver>>(emptyList())
    val receivers: StateFlow<List<DiscoveredReceiver>> = _receivers.asStateFlow()

    private val _scanStatus = MutableStateFlow<DiscoveryScanStatus>(DiscoveryScanStatus.Idle)
    val scanStatus: StateFlow<DiscoveryScanStatus> = _scanStatus.asStateFlow()

    private val _advertisementStatus = MutableStateFlow<AdvertisementStatus>(AdvertisementStatus.Stopped)
    val advertisementStatus: StateFlow<AdvertisementStatus> = _advertisementStatus.asStateFlow()

    private val lock = Any()
    private var activeDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var activeRegistrationListener: NsdManager.RegistrationListener? = null
    private var scanTimeoutJob: Job? = null
    private var stalePruneJob: Job? = null
    private var ownServiceName: String? = null

    @Suppress("NewApi")
    private val activeInfoCallbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()
    private val pendingLegacyResolve = ArrayDeque<NsdServiceInfo>()
    private var legacyResolveInFlight = false

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var onNetworkLostCallback: (() -> Unit)? = null
    private var onNetworkAvailableCallback: (() -> Unit)? = null

    fun observeNetworkTransitions(
        onNetworkAvailable: () -> Unit,
        onNetworkLost: () -> Unit,
    ) {
        val cm = connectivityManager ?: return
        onNetworkAvailableCallback = onNetworkAvailable
        onNetworkLostCallback = onNetworkLost
        synchronized(lock) {
            if (networkCallback != null) return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onNetworkAvailableCallback?.invoke()
                }

                override fun onLost(network: Network) {
                    registry.clearNsd()
                    _receivers.value = registry.currentReceivers()
                    onNetworkLostCallback?.invoke()
                }
            }
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            try {
                cm.registerNetworkCallback(request, cb)
                networkCallback = cb
            } catch (_: Throwable) {
                // Non-fatal on restricted environments
            }
        }
    }

    fun registerReceiver(
        port: Int,
        displayName: String,
        availability: ReceiverAvailability,
        fingerprintPrefix8: String,
    ) {
        val mgr = nsdManager ?: run {
            _advertisementStatus.value = AdvertisementStatus.Error("NSD service unavailable on device.")
            return
        }
        unregisterReceiver()

        val cleanName = ControlProtocol.sanitizeText(displayName, 24)
            .replace(Regex("[^A-Za-z0-9 _-]"), "")
            .ifBlank { "Receiver" }
        val serviceName = "TB-$cleanName-${fingerprintPrefix8.take(4)}"

        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = DiscoveryRegistry.SERVICE_TYPE
            this.port = port
            setAttribute("v", ControlProtocolConstants.PROTOCOL_VERSION.toString())
            setAttribute("role", "RECEIVER")
            setAttribute("name", ControlProtocol.sanitizeText(displayName, 40).ifBlank { "TouchBridge Receiver" })
            setAttribute("avail", availability.name)
            if (fingerprintPrefix8.length == 8) {
                setAttribute("fp8", fingerprintPrefix8.lowercase())
            }
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(registeredInfo: NsdServiceInfo) {
                ownServiceName = registeredInfo.serviceName
                _advertisementStatus.value = AdvertisementStatus.Registered(
                    serviceName = registeredInfo.serviceName,
                    port = port,
                )
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                _advertisementStatus.value = AdvertisementStatus.Error(
                    "NSD advertisement failed (code $errorCode). Manual IP/port connection remains available."
                )
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                ownServiceName = null
                _advertisementStatus.value = AdvertisementStatus.Stopped
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                ownServiceName = null
                _advertisementStatus.value = AdvertisementStatus.Stopped
            }
        }

        synchronized(lock) {
            activeRegistrationListener = listener
            ownServiceName = serviceName
        }

        try {
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (t: Throwable) {
            synchronized(lock) {
                activeRegistrationListener = null
                ownServiceName = null
            }
            _advertisementStatus.value = AdvertisementStatus.Error(
                t.message ?: "Unable to register local NSD advertisement."
            )
        }
    }

    fun unregisterReceiver() {
        val mgr = nsdManager ?: return
        val listener = synchronized(lock) {
            val l = activeRegistrationListener
            activeRegistrationListener = null
            ownServiceName = null
            l
        }
        if (listener != null) {
            try {
                mgr.unregisterService(listener)
            } catch (_: Throwable) {
                // Already unregistered or system reset
            }
        }
        _advertisementStatus.value = AdvertisementStatus.Stopped
    }

    fun startDiscovery(timeoutMs: Long = DEFAULT_DISCOVERY_TIMEOUT_MS) {
        val mgr = nsdManager ?: run {
            _scanStatus.value = DiscoveryScanStatus.Error("NSD discovery unavailable on device.")
            return
        }
        stopDiscovery()
        registry.clearNsd()
        _receivers.value = registry.currentReceivers()
        _scanStatus.value = DiscoveryScanStatus.Scanning

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _scanStatus.value = DiscoveryScanStatus.Scanning
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType?.contains("_touchbridge") != true) return
                if (service.serviceName == ownServiceName) return
                resolveDiscoveredService(mgr, service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                unregisterInfoCallbackFor(mgr, service.serviceName)
                if (registry.removeByServiceName(service.serviceName)) {
                    _receivers.value = registry.currentReceivers()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                if (_scanStatus.value is DiscoveryScanStatus.Scanning) {
                    _scanStatus.value = DiscoveryScanStatus.Idle
                }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _scanStatus.value = DiscoveryScanStatus.Error(
                    "Local NSD scan failed (code $errorCode). Use Manual IP/Port or QR scan."
                )
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _scanStatus.value = DiscoveryScanStatus.Idle
            }
        }

        synchronized(lock) {
            activeDiscoveryListener = discoveryListener
        }

        try {
            mgr.discoverServices(DiscoveryRegistry.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (t: Throwable) {
            synchronized(lock) { activeDiscoveryListener = null }
            _scanStatus.value = DiscoveryScanStatus.Error(
                t.message ?: "Unable to start local NSD discovery."
            )
            return
        }

        scanTimeoutJob = scope.launch {
            delay(timeoutMs)
            val hasNsd = registry.currentReceivers().any { it.source == DiscoverySource.NSD }
            if (!hasNsd && _scanStatus.value is DiscoveryScanStatus.Scanning) {
                _scanStatus.value = DiscoveryScanStatus.TimedOutEmpty(
                    "No receivers found via mDNS. Some campus/managed Wi-Fi networks block mDNS; use Manual IP/Port or QR scan."
                )
            }
        }

        stalePruneJob = scope.launch {
            while (true) {
                delay(5_000L)
                if (registry.pruneStale() > 0) {
                    _receivers.value = registry.currentReceivers()
                }
            }
        }
    }

    fun stopDiscovery() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        stalePruneJob?.cancel()
        stalePruneJob = null

        val mgr = nsdManager
        val listener = synchronized(lock) {
            pendingLegacyResolve.clear()
            legacyResolveInFlight = false
            val l = activeDiscoveryListener
            activeDiscoveryListener = null
            l
        }

        if (mgr != null) {
            clearAllInfoCallbacks(mgr)
            if (listener != null) {
                try {
                    mgr.stopServiceDiscovery(listener)
                } catch (_: Throwable) {
                    // Already stopped
                }
            }
        }
        if (_scanStatus.value is DiscoveryScanStatus.Scanning) {
            _scanStatus.value = DiscoveryScanStatus.Idle
        }
    }

    fun addManualEndpoint(host: String, port: Int, label: String = "Manual Receiver ($host)"): DiscoveredReceiver? {
        val added = registry.upsertManualEndpoint(host = host, port = port, displayName = label)
        _receivers.value = registry.currentReceivers()
        return added
    }

    fun release() {
        stopDiscovery()
        unregisterReceiver()
        val cm = connectivityManager
        val cb = synchronized(lock) {
            val c = networkCallback
            networkCallback = null
            c
        }
        if (cm != null && cb != null) {
            try {
                cm.unregisterNetworkCallback(cb)
            } catch (_: Throwable) {
            }
        }
    }

    private fun resolveDiscoveredService(mgr: NsdManager, service: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            registerApi34ServiceCallback(mgr, service)
        } else {
            enqueueLegacyResolve(mgr, service)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerApi34ServiceCallback(mgr: NsdManager, service: NsdServiceInfo) {
        unregisterInfoCallbackFor(mgr, service.serviceName)
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                activeInfoCallbacks.remove(service.serviceName)
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                val ipv4 = serviceInfo.hostAddresses
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress }
                    ?: serviceInfo.hostAddresses.firstOrNull { !it.isLoopbackAddress }
                val hostStr = ipv4?.hostAddress ?: return
                val attrs = extractTxtAttributes(serviceInfo)
                if (registry.upsertNsdRecord(serviceInfo.serviceName, hostStr, serviceInfo.port, attrs) != null) {
                    _receivers.value = registry.currentReceivers()
                    if (_scanStatus.value is DiscoveryScanStatus.TimedOutEmpty) {
                        _scanStatus.value = DiscoveryScanStatus.Scanning
                    }
                }
            }

            override fun onServiceLost() {
                if (registry.removeByServiceName(service.serviceName)) {
                    _receivers.value = registry.currentReceivers()
                }
            }

            override fun onServiceInfoCallbackUnregistered() {
                activeInfoCallbacks.remove(service.serviceName)
            }
        }
        activeInfoCallbacks[service.serviceName] = callback
        try {
            mgr.registerServiceInfoCallback(service, mainOrIoExecutor, callback)
        } catch (_: Throwable) {
            activeInfoCallbacks.remove(service.serviceName)
        }
    }

    private fun unregisterInfoCallbackFor(mgr: NsdManager, serviceName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val existing = activeInfoCallbacks.remove(serviceName)
            if (existing != null) {
                try {
                    mgr.unregisterServiceInfoCallback(existing)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun clearAllInfoCallbacks(mgr: NsdManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callbacks = activeInfoCallbacks.values.toList()
            activeInfoCallbacks.clear()
            callbacks.forEach { cb ->
                try {
                    mgr.unregisterServiceInfoCallback(cb)
                } catch (_: Throwable) {
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun enqueueLegacyResolve(mgr: NsdManager, service: NsdServiceInfo) {
        val next: NsdServiceInfo?
        synchronized(lock) {
            pendingLegacyResolve.addLast(service)
            if (legacyResolveInFlight) return
            legacyResolveInFlight = true
            next = pendingLegacyResolve.removeFirstOrNull()
        }
        if (next != null) {
            runLegacyResolve(mgr, next)
        }
    }

    @Suppress("DEPRECATION")
    private fun runLegacyResolve(mgr: NsdManager, target: NsdServiceInfo) {
        try {
            mgr.resolveService(target, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    pumpNextLegacyResolve(mgr)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val hostStr = serviceInfo.host?.hostAddress
                    if (!hostStr.isNullOrBlank()) {
                        val attrs = extractTxtAttributes(serviceInfo)
                        if (registry.upsertNsdRecord(serviceInfo.serviceName, hostStr, serviceInfo.port, attrs) != null) {
                            _receivers.value = registry.currentReceivers()
                        }
                    }
                    pumpNextLegacyResolve(mgr)
                }
            })
        } catch (_: Throwable) {
            pumpNextLegacyResolve(mgr)
        }
    }

    private fun pumpNextLegacyResolve(mgr: NsdManager) {
        val next = synchronized(lock) {
            val item = pendingLegacyResolve.removeFirstOrNull()
            if (item == null) legacyResolveInFlight = false
            item
        }
        if (next != null) {
            runLegacyResolve(mgr, next)
        }
    }

    private fun extractTxtAttributes(serviceInfo: NsdServiceInfo): Map<String, String> {
        val raw = serviceInfo.attributes ?: return emptyMap()
        return raw.entries.mapNotNull { (k, v) ->
            if (k.isNullOrBlank() || v == null) null else k to v.toString(Charsets.UTF_8)
        }.toMap()
    }

    companion object {
        const val DEFAULT_DISCOVERY_TIMEOUT_MS = 10_000L
    }
}
