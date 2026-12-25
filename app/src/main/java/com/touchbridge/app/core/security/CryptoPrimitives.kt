package com.touchbridge.app.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object CryptoPrimitives {
    private val secureRandom = SecureRandom()

    fun randomBytes(count: Int): ByteArray {
        require(count > 0) { "Random byte count must be positive." }
        return ByteArray(count).also { secureRandom.nextBytes(it) }
    }

    fun randomBase64Url(byteCount: Int): String = base64UrlEncode(randomBytes(byteCount))

    fun base64UrlEncode(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun base64UrlDecode(encoded: String): ByteArray? = try {
        Base64.getUrlDecoder().decode(encoded)
    } catch (_: IllegalArgumentException) {
        null
    }

    fun sha256Bytes(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(bytes: ByteArray): String =
        bytesToHex(sha256Bytes(bytes))

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    fun hexToBytes(hex: String): ByteArray? {
        val clean = hex.trim().lowercase()
        if (clean.length % 2 != 0 || clean.isEmpty()) return null
        return try {
            ByteArray(clean.length / 2) { i ->
                clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    fun formatShortFingerprint(sha256Hex: String): String {
        val upper = sha256Hex.trim().uppercase().take(16)
        return upper.chunked(4).joinToString("-")
    }

    fun prefix8(sha256Hex: String): String =
        sha256Hex.trim().lowercase().take(8)

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
        MessageDigest.isEqual(a, b)

    /**
     * Channel-bound HMAC proof tying the single-use pairing secret to both endpoints'
     * authenticated TLS leaf certificate SHA-256 fingerprints and the client nonce.
     */
    fun computePairingProofB64u(
        secretBytes: ByteArray,
        pairingId: String,
        receiverFpHex: String,
        controllerFpHex: String,
        clientNonceB64u: String,
    ): String {
        val transcript = "TB_PAIR_V1|$pairingId|${receiverFpHex.lowercase()}|${controllerFpHex.lowercase()}|$clientNonceB64u"
        return base64UrlEncode(hmacSha256(secretBytes, transcript.toByteArray(Charsets.UTF_8)))
    }

    fun verifyPairingProof(
        secretBytes: ByteArray,
        pairingId: String,
        receiverFpHex: String,
        controllerFpHex: String,
        clientNonceB64u: String,
        candidateProofB64u: String,
    ): Boolean {
        val candidateBytes = base64UrlDecode(candidateProofB64u) ?: return false
        if (candidateBytes.size != 32) return false
        val expected = hmacSha256(
            secretBytes,
            "TB_PAIR_V1|$pairingId|${receiverFpHex.lowercase()}|${controllerFpHex.lowercase()}|$clientNonceB64u"
                .toByteArray(Charsets.UTF_8),
        )
        return constantTimeEquals(expected, candidateBytes)
    }

    /**
     * Short human-readable SAS code derived symmetrically from both peer TLS fingerprints and pairingId
     * so owner approval screens can confirm the same channel binding visually.
     */
    fun computeVerificationCode(
        receiverFpHex: String,
        controllerFpHex: String,
        pairingId: String,
    ): String {
        val digest = sha256Hex(
            "TB_SAS_V1|${receiverFpHex.lowercase()}|${controllerFpHex.lowercase()}|$pairingId"
                .toByteArray(Charsets.UTF_8),
        )
        return formatShortFingerprint(digest.take(8))
    }
}
