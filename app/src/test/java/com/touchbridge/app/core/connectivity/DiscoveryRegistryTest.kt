package com.touchbridge.app.core.connectivity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryRegistryTest {

    @Test
    fun registry_deduplicatesFiltersInvalidAndPrunesStaleRecords() {
        var nowMs = 10_000L
        val registry = DiscoveryRegistry(clockMs = { nowMs })

        // Reject invalid / loopback / non-receiver / wrong protocol records
        assertNull(registry.upsertNsdRecord("TB-Loop", "127.0.0.1", 4000, mapOf("v" to "1", "role" to "RECEIVER")))
        assertNull(registry.upsertNsdRecord("TB-Old", "10.0.0.10", 4000, mapOf("v" to "9", "role" to "RECEIVER")))
        assertNull(registry.upsertNsdRecord("TB-Ctrl", "10.0.0.10", 4000, mapOf("v" to "1", "role" to "CONTROLLER")))

        // Insert valid receiver record
        val first = registry.upsertNsdRecord(
            serviceName = "TB-TabA8-abcd",
            host = "192.0.2.190",
            port = 41000,
            txtAttributes = mapOf(
                "v" to "1",
                "role" to "RECEIVER",
                "name" to "Galaxy Tab A8",
                "avail" to "READY",
                "fp8" to "abcd1234",
            ),
        )
        assertNotNull(first)
        assertEquals(1, registry.currentReceivers().size)

        // Duplicate discovery with updated IP/port replaces cleanly instead of duplicating
        nowMs = 15_000L
        registry.upsertNsdRecord(
            serviceName = "TB-TabA8-abcd (2)",
            host = "192.0.2.191",
            port = 41005,
            txtAttributes = mapOf(
                "v" to "1",
                "role" to "RECEIVER",
                "name" to "Galaxy Tab A8",
                "avail" to "PAIRING",
                "fp8" to "abcd1234",
            ),
        )
        val afterUpdate = registry.currentReceivers()
        assertEquals(1, afterUpdate.size)
        assertEquals(41005, afterUpdate.first().port)
        assertEquals(ReceiverAvailability.PAIRING, afterUpdate.first().availability)

        // Add manual fallback entry -> stays even when stale NSD entries are pruned
        assertNotNull(registry.upsertManualEndpoint("192.0.2.199", 45000, "Manual Tab"))
        nowMs = 60_000L
        val pruned = registry.pruneStale(ttlMs = 30_000L)
        assertEquals(1, pruned)
        assertEquals(1, registry.currentReceivers().size)
        assertEquals(DiscoverySource.MANUAL, registry.currentReceivers().first().source)

        // Service lost removal
        registry.upsertNsdRecord(
            serviceName = "TB-Lost-1111",
            host = "192.0.2.50",
            port = 42000,
            txtAttributes = mapOf("v" to "1", "role" to "RECEIVER", "fp8" to "1111aaaa"),
        )
        assertTrue(registry.removeByServiceName("TB-Lost-1111"))
    }
}
