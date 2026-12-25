package com.touchbridge.app.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class TrustedPeerRecord(
    val fingerprintSha256: String,
    val displayName: String,
    val role: String,
    val lastKnownHost: String,
    val lastKnownPort: Int,
    val pairedAtEpochMs: Long,
    val lastConnectedAtEpochMs: Long,
    val revoked: Boolean = false,
) {
    val shortFingerprint: String
        get() = CryptoPrimitives.formatShortFingerprint(fingerprintSha256)
}

interface PayloadCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
}

class AndroidKeyStoreAesGcmCipher(
    private val keyAlias: String,
) : PayloadCipher {
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        require(iv.size == GCM_IV_LEN) { "Unexpected GCM IV length ${iv.size}." }
        val enc = cipher.doFinal(plaintext)
        return ByteArray(1 + iv.size + enc.size).apply {
            this[0] = iv.size.toByte()
            System.arraycopy(iv, 0, this, 1, iv.size)
            System.arraycopy(enc, 0, this, 1 + iv.size, enc.size)
        }
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size > 1 + GCM_IV_LEN) { "Ciphertext truncated." }
        val ivLen = ciphertext[0].toInt() and 0xFF
        require(ivLen == GCM_IV_LEN && ciphertext.size > 1 + ivLen) { "Invalid IV header." }
        val iv = ciphertext.copyOfRange(1, 1 + ivLen)
        val payload = ciphertext.copyOfRange(1 + ivLen, ciphertext.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(payload)
    }

    companion object {
        private const val GCM_IV_LEN = 12
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Encrypted, tamper-protected store for pinned peer identities and revocation tombstones.
 */
class TrustedPeerStore(
    private val storageFile: File,
    private val cipher: PayloadCipher,
) {
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var cachedRecords: MutableList<TrustedPeerRecord>? = null

    private fun loadLocked(): MutableList<TrustedPeerRecord> {
        cachedRecords?.let { return it }
        val loaded = if (!storageFile.exists() || storageFile.length() == 0L) {
            mutableListOf()
        } else {
            try {
                val decrypted = cipher.decrypt(storageFile.readBytes())
                json.decodeFromString<List<TrustedPeerRecord>>(decrypted.toString(Charsets.UTF_8))
                    .toMutableList()
            } catch (_: Throwable) {
                // Fail closed on corrupted/tampered storage rather than silently trusting unverified bytes.
                mutableListOf()
            }
        }
        cachedRecords = loaded
        return loaded
    }

    private fun persistLocked(records: List<TrustedPeerRecord>) {
        storageFile.parentFile?.mkdirs()
        val encoded = json.encodeToString(records).toByteArray(Charsets.UTF_8)
        val encrypted = cipher.encrypt(encoded)
        val tempFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tempFile.writeBytes(encrypted)
        if (!tempFile.renameTo(storageFile)) {
            storageFile.writeBytes(encrypted)
            tempFile.delete()
        }
    }

    fun getTrustedPeers(): List<TrustedPeerRecord> = synchronized(lock) {
        loadLocked().filter { !it.revoked }.sortedByDescending { it.lastConnectedAtEpochMs }
    }

    fun getAllPeers(): List<TrustedPeerRecord> = synchronized(lock) {
        loadLocked().toList()
    }

    fun findPeer(fingerprintSha256: String): TrustedPeerRecord? = synchronized(lock) {
        val norm = fingerprintSha256.trim().lowercase()
        loadLocked().firstOrNull { it.fingerprintSha256 == norm }
    }

    fun isTrustedAndActive(fingerprintSha256: String): Boolean = synchronized(lock) {
        val rec = findPeer(fingerprintSha256) ?: return@synchronized false
        !rec.revoked
    }

    fun isRevoked(fingerprintSha256: String): Boolean = synchronized(lock) {
        val rec = findPeer(fingerprintSha256) ?: return@synchronized false
        rec.revoked
    }

    fun upsertTrustedPeer(record: TrustedPeerRecord) = synchronized(lock) {
        val normFp = record.fingerprintSha256.trim().lowercase()
        val normalized = record.copy(
            fingerprintSha256 = normFp,
            displayName = record.displayName.trim().take(40).ifBlank { "TouchBridge Peer" },
            revoked = false,
        )
        val list = loadLocked()
        val idx = list.indexOfFirst { it.fingerprintSha256 == normFp }
        if (idx >= 0) {
            list[idx] = normalized
        } else {
            list.add(normalized)
        }
        persistLocked(list)
    }

    fun updateEndpoint(
        fingerprintSha256: String,
        host: String,
        port: Int,
        connectedAtEpochMs: Long,
    ) = synchronized(lock) {
        val normFp = fingerprintSha256.trim().lowercase()
        val list = loadLocked()
        val idx = list.indexOfFirst { it.fingerprintSha256 == normFp }
        if (idx >= 0 && !list[idx].revoked) {
            list[idx] = list[idx].copy(
                lastKnownHost = host.trim(),
                lastKnownPort = port,
                lastConnectedAtEpochMs = connectedAtEpochMs,
            )
            persistLocked(list)
        }
    }

    /**
     * Marks a peer revoked while keeping its fingerprint tombstoned so stale reconnect
     * attempts are rejected explicitly with PEER_REVOKED instead of unknown peer.
     */
    fun revokePeer(fingerprintSha256: String): Boolean = synchronized(lock) {
        val normFp = fingerprintSha256.trim().lowercase()
        val list = loadLocked()
        val idx = list.indexOfFirst { it.fingerprintSha256 == normFp }
        if (idx < 0) return@synchronized false
        list[idx] = list[idx].copy(revoked = true)
        persistLocked(list)
        true
    }

    fun forgetPeer(fingerprintSha256: String): Boolean = synchronized(lock) {
        val normFp = fingerprintSha256.trim().lowercase()
        val list = loadLocked()
        val removed = list.removeAll { it.fingerprintSha256 == normFp }
        if (removed) persistLocked(list)
        removed
    }
}
