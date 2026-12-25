package com.touchbridge.app.core.security

import com.touchbridge.app.core.connectivity.ControlMessage
import com.touchbridge.app.core.connectivity.ProtocolErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingSessionCoordinatorTest {

    private val receiverFp = "a".repeat(64)
    private val controllerFp = "b".repeat(64)
    private val attackerFp = "c".repeat(64)

    @Test
    fun pairingWorkflow_verifiesProofApprovesAndRejectsCleanly() {
        var nowMs = 1_000_000L
        val coord = PairingSessionCoordinator(clockMs = { nowMs })
        val session = coord.startPairingSession("192.168.1.40", 42100, receiverFp, "Tab A8")

        val parsed = PairingSessionCoordinator.parsePairingUri(session.qrPayload, nowEpochMs = nowMs + 500)
        assertTrue(parsed is PairingUriParseResult.Valid)
        val uri = (parsed as PairingUriParseResult.Valid).payload
        assertEquals("192.168.1.40", uri.host)
        assertEquals(42100, uri.port)
        assertEquals(receiverFp, uri.receiverFingerprintHex)

        val nonce = CryptoPrimitives.randomBase64Url(16)
        val proof = CryptoPrimitives.computePairingProofB64u(
            secretBytes = uri.secretBytes,
            pairingId = uri.pairingId,
            receiverFpHex = uri.receiverFingerprintHex,
            controllerFpHex = controllerFp,
            clientNonceB64u = nonce,
        )
        val req = ControlMessage.PairRequest(uri.pairingId, "Galaxy A07", "CONTROLLER", nonce, proof)

        // Wrong TLS peer cert fingerprint must fail channel-bound verification
        val mismatchRes = coord.verifyIncomingPairRequest(req, attackerFp)
        assertTrue(mismatchRes is IncomingPairVerificationResult.Rejected)
        assertEquals(ProtocolErrorCode.PAIR_INVALID_SECRET, (mismatchRes as IncomingPairVerificationResult.Rejected).code)

        // Genuine controller TLS fingerprint succeeds -> enters pending owner approval
        val verifyRes = coord.verifyIncomingPairRequest(req, controllerFp)
        assertTrue(verifyRes is IncomingPairVerificationResult.AwaitingOwnerApproval)
        val pending = (verifyRes as IncomingPairVerificationResult.AwaitingOwnerApproval).request
        assertEquals("Galaxy A07", pending.controllerDisplayName)

        // Replaying the same consumed pairing request must fail immediately
        val replayRes = coord.verifyIncomingPairRequest(req, controllerFp)
        assertTrue(replayRes is IncomingPairVerificationResult.Rejected)
        assertEquals(ProtocolErrorCode.PAIR_REPLAY, (replayRes as IncomingPairVerificationResult.Rejected).code)

        // Owner approves -> clears pending and returns approved details
        assertNotNull(coord.approvePending(uri.pairingId))
        assertNull(coord.approvePending(uri.pairingId))

        // Rejection path cleanly clears session
        val session2 = coord.startPairingSession("192.168.1.40", 42100, receiverFp, "Tab A8")
        val proof2 = CryptoPrimitives.computePairingProofB64u(
            session2.secretBytes, session2.pairingId, receiverFp, controllerFp, "nonce-2"
        )
        assertTrue(
            coord.verifyIncomingPairRequest(
                ControlMessage.PairRequest(session2.pairingId, "A07", "CONTROLLER", "nonce-2", proof2),
                controllerFp,
            ) is IncomingPairVerificationResult.AwaitingOwnerApproval
        )
        assertNotNull(coord.rejectPending(session2.pairingId))
        assertNull(coord.currentSession())
    }

    @Test
    fun pairing_rejectsExpiredAndRateLimitsBruteForceAttempts() {
        var nowMs = 5_000_000L
        val coord = PairingSessionCoordinator(clockMs = { nowMs })
        val session = coord.startPairingSession("10.0.0.5", 41000, receiverFp, "Tab A8", ttlMs = 10_000L)

        // Test expiration both in URI parser and coordinator
        assertTrue(PairingSessionCoordinator.parsePairingUri(session.qrPayload, nowMs + 10_001L) is PairingUriParseResult.Invalid)

        nowMs += 10_001L
        val proofExpired = CryptoPrimitives.computePairingProofB64u(
            session.secretBytes, session.pairingId, receiverFp, controllerFp, "n-exp"
        )
        val expRes = coord.verifyIncomingPairRequest(
            ControlMessage.PairRequest(session.pairingId, "A07", "CONTROLLER", "n-exp", proofExpired),
            controllerFp,
        )
        assertTrue(expRes is IncomingPairVerificationResult.Rejected)
        assertEquals(ProtocolErrorCode.PAIR_EXPIRED, (expRes as IncomingPairVerificationResult.Rejected).code)

        // Start fresh session and brute-force 5 bad credentials -> 5th triggers rate limit lockout
        val s2 = coord.startPairingSession("10.0.0.5", 41000, receiverFp, "Tab A8", ttlMs = 60_000L)
        repeat(PairingSessionCoordinator.MAX_FAILED_ATTEMPTS - 1) { idx ->
            val bad = coord.verifyIncomingPairRequest(
                ControlMessage.PairRequest(s2.pairingId, "A07", "CONTROLLER", "n-$idx", "badproof"),
                controllerFp,
            ) as IncomingPairVerificationResult.Rejected
            assertEquals(ProtocolErrorCode.PAIR_INVALID_SECRET, bad.code)
        }
        val lockedRes = coord.verifyIncomingPairRequest(
            ControlMessage.PairRequest(s2.pairingId, "A07", "CONTROLLER", "n-lock", "badproof"),
            controllerFp,
        ) as IncomingPairVerificationResult.Rejected
        assertEquals(ProtocolErrorCode.PAIR_RATE_LIMITED, lockedRes.code)

        // Even valid proof during active rate-limit cooldown must remain blocked
        val validProof = CryptoPrimitives.computePairingProofB64u(
            s2.secretBytes, s2.pairingId, receiverFp, controllerFp, "n-valid"
        )
        val blockedValid = coord.verifyIncomingPairRequest(
            ControlMessage.PairRequest(s2.pairingId, "A07", "CONTROLLER", "n-valid", validProof),
            controllerFp,
        ) as IncomingPairVerificationResult.Rejected
        assertEquals(ProtocolErrorCode.PAIR_RATE_LIMITED, blockedValid.code)
    }

    @Test
    fun approvalTimeout_clearsPendingApproval() {
        var nowMs = 10_000L
        val coord = PairingSessionCoordinator(clockMs = { nowMs })
        val session = coord.startPairingSession("10.0.0.5", 41000, receiverFp, "Tab A8")
        val proof = CryptoPrimitives.computePairingProofB64u(
            session.secretBytes, session.pairingId, receiverFp, controllerFp, "n-to"
        )
        assertTrue(
            coord.verifyIncomingPairRequest(
                ControlMessage.PairRequest(session.pairingId, "A07", "CONTROLLER", "n-to", proof),
                controllerFp,
            ) is IncomingPairVerificationResult.AwaitingOwnerApproval
        )

        nowMs += PairingSessionCoordinator.APPROVAL_TIMEOUT_MS + 1L
        assertNull(coord.currentPendingApproval())
        assertNull(coord.approvePending(session.pairingId))
    }

    @Test
    fun rateLimitCooldown_persistsAcrossSessionRestartAndConnectionProbes() {
        var nowMs = 20_000L
        val coord = PairingSessionCoordinator(clockMs = { nowMs })
        val s1 = coord.startPairingSession("10.0.0.5", 41000, receiverFp, "Tab A8")

        repeat(PairingSessionCoordinator.MAX_FAILED_ATTEMPTS - 1) { idx ->
            val rej = coord.verifyIncomingPairRequest(
                ControlMessage.PairRequest(s1.pairingId, "Attacker", "CONTROLLER", "n-$idx", "bad"),
                attackerFp,
            ) as IncomingPairVerificationResult.Rejected
            assertEquals(ProtocolErrorCode.PAIR_INVALID_SECRET, rej.code)
        }
        val locked = coord.verifyIncomingPairRequest(
            ControlMessage.PairRequest(s1.pairingId, "Attacker", "CONTROLLER", "n-lock", "bad"),
            attackerFp,
        ) as IncomingPairVerificationResult.Rejected
        assertEquals(ProtocolErrorCode.PAIR_RATE_LIMITED, locked.code)

        // Starting a new QR pairing session while cooldown is active must NOT clear cooldown
        val s2 = coord.startPairingSession("10.0.0.5", 41000, receiverFp, "Tab A8")
        val validS2Proof = CryptoPrimitives.computePairingProofB64u(
            s2.secretBytes, s2.pairingId, receiverFp, controllerFp, "n-bypass"
        )
        val stillBlocked = coord.verifyIncomingPairRequest(
            ControlMessage.PairRequest(s2.pairingId, "A07", "CONTROLLER", "n-bypass", validS2Proof),
            controllerFp,
        ) as IncomingPairVerificationResult.Rejected
        assertEquals(ProtocolErrorCode.PAIR_RATE_LIMITED, stillBlocked.code)

        // After cooldown elapses, genuine controller can pair cleanly
        nowMs += PairingSessionCoordinator.RATE_LIMIT_COOLDOWN_MS + 1L
        val afterS2Proof = CryptoPrimitives.computePairingProofB64u(
            s2.secretBytes, s2.pairingId, receiverFp, controllerFp, "n-after"
        )
        val okRes = coord.verifyIncomingPairRequest(
            ControlMessage.PairRequest(s2.pairingId, "A07", "CONTROLLER", "n-after", afterS2Proof),
            controllerFp,
        )
        assertTrue(okRes is IncomingPairVerificationResult.AwaitingOwnerApproval)
    }
}
