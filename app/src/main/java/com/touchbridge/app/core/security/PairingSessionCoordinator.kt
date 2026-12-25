package com.touchbridge.app.core.security

import com.touchbridge.app.core.connectivity.ControlMessage
import com.touchbridge.app.core.connectivity.ControlProtocol
import com.touchbridge.app.core.connectivity.ProtocolErrorCode
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

data class ActivePairingSession(
    val pairingId: String,
    val secretBytes: ByteArray,
    val secretB64u: String,
    val receiverFingerprintHex: String,
    val receiverDisplayName: String,
    val host: String,
    val port: Int,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val qrPayload: String,
    val failedAttempts: Int = 0,
    val locked: Boolean = false,
    val consumed: Boolean = false,
) {
    fun remainingSeconds(nowEpochMs: Long): Long =
        ((expiresAtEpochMs - nowEpochMs).coerceAtLeast(0L) + 999L) / 1000L
}

data class PendingPairingApproval(
    val pairingId: String,
    val controllerFingerprintHex: String,
    val controllerShortFingerprint: String,
    val controllerDisplayName: String,
    val verificationCode: String,
    val requestedAtEpochMs: Long,
    val approvalExpiresAtEpochMs: Long,
)

data class ParsedPairingUri(
    val protocolVersion: Int,
    val host: String,
    val port: Int,
    val receiverFingerprintHex: String,
    val pairingId: String,
    val secretBytes: ByteArray,
    val expiresAtEpochMs: Long,
    val receiverDisplayName: String,
)

sealed interface PairingUriParseResult {
    data class Valid(val payload: ParsedPairingUri) : PairingUriParseResult
    data class Invalid(val reason: String) : PairingUriParseResult
}

sealed interface IncomingPairVerificationResult {
    data class AwaitingOwnerApproval(val request: PendingPairingApproval) : IncomingPairVerificationResult
    data class Rejected(val code: ProtocolErrorCode, val reason: String) : IncomingPairVerificationResult
}

/**
 * Coordinates single-use out-of-band pairing sessions with replay protection, expiry,
 * brute-force rate limiting, and explicit owner approval gating.
 */
class PairingSessionCoordinator(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private var activeSession: ActivePairingSession? = null
    private var pendingApproval: PendingPairingApproval? = null
    private val usedPairingIds = LinkedHashSet<String>()
    private val seenNonces = LinkedHashSet<String>()
    private var rateLimitCooldownUntilMs: Long = 0L
    private var globalFailedAttempts: Int = 0

    fun currentSession(): ActivePairingSession? = synchronized(lock) { activeSession }

    fun currentPendingApproval(): PendingPairingApproval? = synchronized(lock) {
        val pending = pendingApproval ?: return@synchronized null
        if (clockMs() > pending.approvalExpiresAtEpochMs) {
            pendingApproval = null
            null
        } else {
            pending
        }
    }

    fun startPairingSession(
        host: String,
        port: Int,
        receiverFingerprintHex: String,
        receiverDisplayName: String,
        ttlMs: Long = DEFAULT_PAIRING_TTL_MS,
    ): ActivePairingSession {
        require(host.isNotBlank()) { "Host is required to generate a pairing session." }
        require(port in 1..65535) { "Valid port is required for pairing session." }
        require(receiverFingerprintHex.length == 64) { "Receiver SHA-256 fingerprint must be 64 hex chars." }
        require(ttlMs > 0L) { "Pairing TTL must be positive." }

        val now = clockMs()
        val sanitizedName = ControlProtocol.sanitizeText(receiverDisplayName, 40).ifBlank { "TouchBridge Receiver" }
        val pairingId = CryptoPrimitives.randomBase64Url(12)
        val secretBytes = CryptoPrimitives.randomBytes(32)
        val secretB64u = CryptoPrimitives.base64UrlEncode(secretBytes)
        val fpBytes = CryptoPrimitives.hexToBytes(receiverFingerprintHex)
            ?: error("Invalid receiver fingerprint hex.")
        val fpB64u = CryptoPrimitives.base64UrlEncode(fpBytes)
        val expiresAt = now + ttlMs

        val uri = buildString {
            append("touchbridge://pair?v=1")
            append("&ip=").append(urlEncode(host.trim()))
            append("&port=").append(port)
            append("&fp=").append(urlEncode(fpB64u))
            append("&pid=").append(urlEncode(pairingId))
            append("&sec=").append(urlEncode(secretB64u))
            append("&exp=").append(expiresAt)
            append("&name=").append(urlEncode(sanitizedName))
        }

        val session = ActivePairingSession(
            pairingId = pairingId,
            secretBytes = secretBytes,
            secretB64u = secretB64u,
            receiverFingerprintHex = receiverFingerprintHex.lowercase(),
            receiverDisplayName = sanitizedName,
            host = host.trim(),
            port = port,
            createdAtEpochMs = now,
            expiresAtEpochMs = expiresAt,
            qrPayload = uri,
        )

        synchronized(lock) {
            activeSession = session
            pendingApproval = null
            // Preserve any active rateLimitCooldownUntilMs across QR rotations so attackers
            // cannot bypass brute-force lockout by triggering or racing session regeneration.
        }
        return session
    }

    fun cancelPairingSession() {
        synchronized(lock) {
            activeSession = null
            pendingApproval = null
        }
    }

    fun verifyIncomingPairRequest(
        request: ControlMessage.PairRequest,
        authenticatedControllerFpHex: String,
    ): IncomingPairVerificationResult {
        val now = clockMs()
        synchronized(lock) {
            if (rateLimitCooldownUntilMs > 0L && now >= rateLimitCooldownUntilMs) {
                rateLimitCooldownUntilMs = 0L
                globalFailedAttempts = 0
            }
            if (now < rateLimitCooldownUntilMs) {
                return IncomingPairVerificationResult.Rejected(
                    ProtocolErrorCode.PAIR_RATE_LIMITED,
                    "Too many failed pairing attempts. Wait before retrying.",
                )
            }

            val session = activeSession
            if (session == null) {
                if (request.pairingId in usedPairingIds) {
                    return IncomingPairVerificationResult.Rejected(
                        ProtocolErrorCode.PAIR_REPLAY,
                        "Pairing credential was already consumed.",
                    )
                }
                if (recordFailureWithoutSession(now)) {
                    return IncomingPairVerificationResult.Rejected(
                        ProtocolErrorCode.PAIR_RATE_LIMITED,
                        "Too many failed pairing attempts. Wait before retrying.",
                    )
                }
                return IncomingPairVerificationResult.Rejected(
                    ProtocolErrorCode.PAIR_EXPIRED,
                    "No active pairing session on receiver.",
                )
            }

            if (now > session.expiresAtEpochMs) {
                activeSession = null
                pendingApproval = null
                return IncomingPairVerificationResult.Rejected(
                    ProtocolErrorCode.PAIR_EXPIRED,
                    "Pairing session expired. Generate a new QR code on receiver.",
                )
            }

            if (session.locked) {
                return IncomingPairVerificationResult.Rejected(
                    ProtocolErrorCode.PAIR_RATE_LIMITED,
                    "Pairing session locked after too many failed attempts.",
                )
            }

            if (request.pairingId != session.pairingId) {
                return if (request.pairingId in usedPairingIds) {
                    IncomingPairVerificationResult.Rejected(
                        ProtocolErrorCode.PAIR_REPLAY,
                        "Pairing credential replay rejected.",
                    )
                } else {
                    recordFailedAttempt(session, now)
                    IncomingPairVerificationResult.Rejected(
                        ProtocolErrorCode.PAIR_INVALID_SECRET,
                        "Pairing session mismatch.",
                    )
                }
            }

            if (session.consumed || pendingApproval != null) {
                return IncomingPairVerificationResult.Rejected(
                    ProtocolErrorCode.PAIR_REPLAY,
                    "Pairing credential is single-use and already pending or consumed.",
                )
            }

            if (request.clientNonce in seenNonces) {
                return IncomingPairVerificationResult.Rejected(
                    ProtocolErrorCode.PAIR_REPLAY,
                    "Duplicate pairing nonce rejected.",
                )
            }

            val proofOk = CryptoPrimitives.verifyPairingProof(
                secretBytes = session.secretBytes,
                pairingId = session.pairingId,
                receiverFpHex = session.receiverFingerprintHex,
                controllerFpHex = authenticatedControllerFpHex,
                clientNonceB64u = request.clientNonce,
                candidateProofB64u = request.hmacProof,
            )

            if (!proofOk) {
                val nowLocked = recordFailedAttempt(session, now)
                return if (nowLocked) {
                    IncomingPairVerificationResult.Rejected(
                        ProtocolErrorCode.PAIR_RATE_LIMITED,
                        "Pairing locked due to repeated invalid credentials.",
                    )
                } else {
                    IncomingPairVerificationResult.Rejected(
                        ProtocolErrorCode.PAIR_INVALID_SECRET,
                        "Invalid pairing verification proof.",
                    )
                }
            }

            seenNonces.add(request.clientNonce)
            if (seenNonces.size > MAX_REMEMBERED_NONCES) {
                seenNonces.remove(seenNonces.first())
            }
            usedPairingIds.add(session.pairingId)
            if (usedPairingIds.size > MAX_REMEMBERED_NONCES) {
                usedPairingIds.remove(usedPairingIds.first())
            }

            activeSession = session.copy(consumed = true)
            globalFailedAttempts = 0
            val verificationCode = CryptoPrimitives.computeVerificationCode(
                receiverFpHex = session.receiverFingerprintHex,
                controllerFpHex = authenticatedControllerFpHex,
                pairingId = session.pairingId,
            )
            val approval = PendingPairingApproval(
                pairingId = session.pairingId,
                controllerFingerprintHex = authenticatedControllerFpHex.lowercase(),
                controllerShortFingerprint = CryptoPrimitives.formatShortFingerprint(authenticatedControllerFpHex),
                controllerDisplayName = ControlProtocol.sanitizeText(request.deviceName, 40)
                    .ifBlank { "TouchBridge Controller" },
                verificationCode = verificationCode,
                requestedAtEpochMs = now,
                approvalExpiresAtEpochMs = now + APPROVAL_TIMEOUT_MS,
            )
            pendingApproval = approval
            return IncomingPairVerificationResult.AwaitingOwnerApproval(approval)
        }
    }

    private fun recordFailureWithoutSession(now: Long): Boolean {
        globalFailedAttempts += 1
        val locked = globalFailedAttempts >= MAX_FAILED_ATTEMPTS
        if (locked) {
            rateLimitCooldownUntilMs = now + RATE_LIMIT_COOLDOWN_MS
        }
        return locked
    }

    private fun recordFailedAttempt(session: ActivePairingSession, now: Long): Boolean {
        val nextCount = session.failedAttempts + 1
        globalFailedAttempts += 1
        val locked = nextCount >= MAX_FAILED_ATTEMPTS || globalFailedAttempts >= MAX_FAILED_ATTEMPTS
        activeSession = session.copy(failedAttempts = nextCount, locked = locked)
        if (locked) {
            rateLimitCooldownUntilMs = now + RATE_LIMIT_COOLDOWN_MS
        }
        return locked
    }

    fun approvePending(pairingId: String): PendingPairingApproval? {
        synchronized(lock) {
            val pending = pendingApproval ?: return null
            if (pending.pairingId != pairingId) return null
            if (clockMs() > pending.approvalExpiresAtEpochMs) {
                pendingApproval = null
                activeSession = null
                return null
            }
            pendingApproval = null
            activeSession = null
            return pending
        }
    }

    fun rejectPending(pairingId: String): PendingPairingApproval? {
        synchronized(lock) {
            val pending = pendingApproval ?: return null
            if (pending.pairingId != pairingId) return null
            pendingApproval = null
            activeSession = null
            return pending
        }
    }

    companion object {
        const val DEFAULT_PAIRING_TTL_MS = 120_000L
        const val APPROVAL_TIMEOUT_MS = 45_000L
        const val MAX_FAILED_ATTEMPTS = 5
        const val RATE_LIMIT_COOLDOWN_MS = 30_000L
        private const val MAX_REMEMBERED_NONCES = 256

        fun parsePairingUri(
            rawInput: String,
            nowEpochMs: Long = System.currentTimeMillis(),
        ): PairingUriParseResult {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) {
                return PairingUriParseResult.Invalid("Pairing QR payload is empty.")
            }
            val parsed = try {
                URI(trimmed)
            } catch (_: Exception) {
                return PairingUriParseResult.Invalid("Invalid pairing URI syntax.")
            }
            if (!"touchbridge".equals(parsed.scheme, ignoreCase = true) ||
                !"pair".equals(parsed.host, ignoreCase = true)
            ) {
                return PairingUriParseResult.Invalid("Unrecognized TouchBridge pairing QR format.")
            }
            val query = parsed.rawQuery ?: return PairingUriParseResult.Invalid("Missing pairing parameters.")
            val params = query.split("&").mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null else {
                    val k = urlDecode(pair.substring(0, idx))
                    val v = urlDecode(pair.substring(idx + 1))
                    k to v
                }
            }.toMap()

            val version = params["v"]?.toIntOrNull()
            if (version != 1) {
                return PairingUriParseResult.Invalid("Unsupported pairing payload version.")
            }
            val ip = params["ip"]?.trim().orEmpty()
            if (ip.isEmpty() || ip.length > 64) {
                return PairingUriParseResult.Invalid("Missing receiver IP address in pairing payload.")
            }
            val port = params["port"]?.toIntOrNull()
            if (port == null || port !in 1..65535) {
                return PairingUriParseResult.Invalid("Invalid receiver port in pairing payload.")
            }
            val fpBytes = params["fp"]?.let { CryptoPrimitives.base64UrlDecode(it) }
            if (fpBytes == null || fpBytes.size != 32) {
                return PairingUriParseResult.Invalid("Invalid receiver certificate fingerprint.")
            }
            val pid = params["pid"]?.trim().orEmpty()
            if (pid.length < 8 || pid.length > 128) {
                return PairingUriParseResult.Invalid("Invalid pairing identifier.")
            }
            val secretBytes = params["sec"]?.let { CryptoPrimitives.base64UrlDecode(it) }
            if (secretBytes == null || secretBytes.size != 32) {
                return PairingUriParseResult.Invalid("Invalid pairing secret material.")
            }
            val exp = params["exp"]?.toLongOrNull()
                ?: return PairingUriParseResult.Invalid("Missing expiration timestamp.")
            if (nowEpochMs > exp) {
                return PairingUriParseResult.Invalid("Pairing QR code has expired.")
            }
            val name = ControlProtocol.sanitizeText(params["name"].orEmpty(), 40)
                .ifBlank { "TouchBridge Receiver" }

            return PairingUriParseResult.Valid(
                ParsedPairingUri(
                    protocolVersion = version,
                    host = ip,
                    port = port,
                    receiverFingerprintHex = CryptoPrimitives.bytesToHex(fpBytes),
                    pairingId = pid,
                    secretBytes = secretBytes,
                    expiresAtEpochMs = exp,
                    receiverDisplayName = name,
                )
            )
        }

        private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")
        private fun urlDecode(value: String): String = URLDecoder.decode(value, "UTF-8")
    }
}
