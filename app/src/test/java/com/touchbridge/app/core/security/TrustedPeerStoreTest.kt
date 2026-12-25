package com.touchbridge.app.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TrustedPeerStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class TestXorCipher : PayloadCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        override fun decrypt(ciphertext: ByteArray): ByteArray {
            if (ciphertext.isEmpty()) error("empty")
            return ciphertext.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }
    }

    @Test
    fun store_persistsRevokesForgetsAndFailsClosedOnCorruption() {
        val file = File(tempFolder.root, "peers.enc")
        val cipher = TestXorCipher()
        val store1 = TrustedPeerStore(file, cipher)

        val fp = "12ab".repeat(16)
        store1.upsertTrustedPeer(
            TrustedPeerRecord(
                fingerprintSha256 = fp,
                displayName = "Galaxy Tab A8",
                role = "RECEIVER",
                lastKnownHost = "192.168.1.40",
                lastKnownPort = 42000,
                pairedAtEpochMs = 100L,
                lastConnectedAtEpochMs = 100L,
            )
        )

        // Reload from encrypted persistence
        val store2 = TrustedPeerStore(file, cipher)
        assertTrue(store2.isTrustedAndActive(fp))
        assertFalse(store2.isRevoked(fp))
        assertEquals(1, store2.getTrustedPeers().size)

        store2.updateEndpoint(fp, "192.168.1.44", 43000, 200L)
        assertEquals(43000, store2.findPeer(fp)?.lastKnownPort)

        // Revocation marks tombstoned revoked peer and removes from active trusted list
        assertTrue(store2.revokePeer(fp))
        val store3 = TrustedPeerStore(file, cipher)
        assertFalse(store3.isTrustedAndActive(fp))
        assertTrue(store3.isRevoked(fp))
        assertTrue(store3.getTrustedPeers().isEmpty())

        // Forgetting removes completely
        assertTrue(store3.forgetPeer(fp))
        assertFalse(store3.isRevoked(fp))

        // Corrupted file fails closed safely (zero trusted peers)
        file.writeText("corrupted-garbage-not-json")
        val storeCorrupt = TrustedPeerStore(file, cipher)
        assertTrue(storeCorrupt.getTrustedPeers().isEmpty())
    }
}
