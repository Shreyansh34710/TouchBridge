package com.touchbridge.app.core.connectivity

enum class ReceiverAvailability(val label: String) {
    READY("Available"),
    PAIRING("Pairing Open"),
    BUSY("Busy"),
}

enum class DiscoverySource {
    NSD,
    MANUAL,
}

data class DiscoveredReceiver(
    val id: String,
    val serviceName: String,
    val displayName: String,
    val host: String,
    val port: Int,
    val protocolVersion: Int,
    val availability: ReceiverAvailability,
    val fingerprintPrefix8: String,
    val lastSeenEpochMs: Long,
    val source: DiscoverySource = DiscoverySource.NSD,
)

/**
 * Thread-safe pure-Kotlin registry deduplicating NSD receiver records, evicting lost endpoints,
 * pruning stale entries, and supporting manual IP/port fallbacks.
 */
class DiscoveryRegistry(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val records = LinkedHashMap<String, DiscoveredReceiver>()

    fun currentReceivers(): List<DiscoveredReceiver> = synchronized(lock) {
        records.values
            .sortedWith(compareBy<DiscoveredReceiver> { it.source != DiscoverySource.NSD }.thenByDescending { it.lastSeenEpochMs })
    }

    fun upsertNsdRecord(
        serviceName: String,
        host: String,
        port: Int,
        txtAttributes: Map<String, String>,
    ): DiscoveredReceiver? {
        val cleanHost = host.trim().removePrefix("/")
        if (cleanHost.isEmpty() || cleanHost == "127.0.0.1" || cleanHost == "::1" || cleanHost == "0.0.0.0") {
            return null
        }
        if (port !in 1..65535) return null

        val protoVersion = txtAttributes["v"]?.toIntOrNull() ?: return null
        if (protoVersion != ControlProtocolConstants.PROTOCOL_VERSION) return null

        val role = txtAttributes["role"]?.trim()?.uppercase()
        if (role != "RECEIVER") return null

        val fp8 = txtAttributes["fp8"]?.trim()?.lowercase().orEmpty()
        if (fp8.isNotEmpty() && (!fp8.all { it in '0'..'9' || it in 'a'..'f' } || fp8.length != 8)) {
            return null
        }

        val name = ControlProtocol.sanitizeText(txtAttributes["name"].orEmpty(), ControlProtocolConstants.MAX_NAME_LENGTH)
            .ifBlank { serviceName.take(40).ifBlank { "TouchBridge Receiver" } }
        val availability = ReceiverAvailability.entries.firstOrNull {
            it.name.equals(txtAttributes["avail"]?.trim(), ignoreCase = true)
        } ?: ReceiverAvailability.READY

        val canonicalId = if (fp8.isNotEmpty()) "nsd:$fp8" else "nsd:${serviceName.trim()}"
        val now = clockMs()
        val entry = DiscoveredReceiver(
            id = canonicalId,
            serviceName = serviceName.trim(),
            displayName = name,
            host = cleanHost,
            port = port,
            protocolVersion = protoVersion,
            availability = availability,
            fingerprintPrefix8 = fp8,
            lastSeenEpochMs = now,
            source = DiscoverySource.NSD,
        )

        synchronized(lock) {
            // Remove any earlier NSD entry matching the same serviceName if fp8 changed or merged
            records.entries.removeIf { (_, v) ->
                v.source == DiscoverySource.NSD && v.serviceName == entry.serviceName && v.id != canonicalId
            }
            records[canonicalId] = entry
        }
        return entry
    }

    fun upsertManualEndpoint(
        host: String,
        port: Int,
        displayName: String = "Manual Receiver ($host)",
    ): DiscoveredReceiver? {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535) return null
        val id = "manual:$cleanHost:$port"
        val entry = DiscoveredReceiver(
            id = id,
            serviceName = id,
            displayName = ControlProtocol.sanitizeText(displayName, ControlProtocolConstants.MAX_NAME_LENGTH)
                .ifBlank { "Manual Receiver ($cleanHost)" },
            host = cleanHost,
            port = port,
            protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
            availability = ReceiverAvailability.READY,
            fingerprintPrefix8 = "",
            lastSeenEpochMs = clockMs(),
            source = DiscoverySource.MANUAL,
        )
        synchronized(lock) {
            records[id] = entry
        }
        return entry
    }

    fun removeByServiceName(serviceName: String): Boolean = synchronized(lock) {
        val before = records.size
        records.entries.removeIf { (_, v) -> v.source == DiscoverySource.NSD && v.serviceName == serviceName.trim() }
        records.size != before
    }

    fun pruneStale(ttlMs: Long = DEFAULT_RECORD_TTL_MS): Int = synchronized(lock) {
        val cutoff = clockMs() - ttlMs
        val before = records.size
        records.entries.removeIf { (_, v) -> v.source == DiscoverySource.NSD && v.lastSeenEpochMs < cutoff }
        before - records.size
    }

    fun clearNsd() = synchronized(lock) {
        records.entries.removeIf { (_, v) -> v.source == DiscoverySource.NSD }
    }

    fun clearAll() = synchronized(lock) {
        records.clear()
    }

    companion object {
        const val SERVICE_TYPE = "_touchbridge._tcp."
        const val DEFAULT_RECORD_TTL_MS = 30_000L
    }
}
