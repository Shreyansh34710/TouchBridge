package com.touchbridge.app.core.connectivity

import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.security.CryptoPrimitives
import com.touchbridge.app.core.security.DeviceIdentity
import com.touchbridge.app.core.security.DeviceIdentityProvider
import com.touchbridge.app.core.security.PairingSessionCoordinator
import com.touchbridge.app.core.security.PairingUriParseResult
import com.touchbridge.app.core.security.PayloadCipher
import com.touchbridge.app.core.security.PinnedClientSslConfig
import com.touchbridge.app.core.security.PinnedCertificateTrustManager
import com.touchbridge.app.core.security.SelfSignedClientPresenceTrustManager
import com.touchbridge.app.core.security.TrustedPeerRecord
import com.touchbridge.app.core.security.TrustedPeerStore
import com.touchbridge.app.core.session.SessionPhase
import com.touchbridge.app.core.session.SessionStateMachine
import com.touchbridge.app.core.streaming.MediaFramePacket
import com.touchbridge.app.core.streaming.MediaFrameWire
import com.touchbridge.app.core.streaming.PinnedTlsMediaClient
import com.touchbridge.app.core.streaming.PinnedTlsMediaServer
import com.touchbridge.app.core.streaming.SelectedLocalFile
import com.touchbridge.app.core.streaming.StreamControlAction
import android.net.Uri
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream as JvmByteArrayInputStream
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager

class M2TransportIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class NoOpTestCipher : PayloadCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext
        override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext
    }

    /**
     * Pure-JDK in-memory EC P-256 identity provider for exercising real TLS 1.3/1.2 mutual
     * certificate verification in JVM integration tests without AndroidKeyStore hardware dependencies.
     */
    private class JvmEcIdentityProvider(private val alias: String) : DeviceIdentityProvider {
        private val keyStore: KeyStore
        private val identity: DeviceIdentity

        init {
            val kpg = KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"))
            }
            val kp = kpg.generateKeyPair()
            val cert = buildSelfSignedX509(alias, kp)
            val pass = charArrayOf()
            keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, pass)
                setKeyEntry(alias, kp.private, pass, arrayOf(cert))
            }
            val fpHex = CryptoPrimitives.sha256Hex(cert.encoded)
            identity = DeviceIdentity(
                alias = alias,
                fingerprintSha256 = fpHex,
                shortFingerprint = CryptoPrimitives.formatShortFingerprint(fpHex),
                prefix8 = CryptoPrimitives.prefix8(fpHex),
                certificate = cert,
            )
        }

        override fun getOrCreateIdentity(): DeviceIdentity = identity

        override fun createServerSslContext(): SSLContext {
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore, charArrayOf())
            }
            return SSLContext.getInstance("TLS").apply {
                init(kmf.getKeyManagers(), arrayOf<TrustManager>(SelfSignedClientPresenceTrustManager()), null)
            }
        }

        override fun createPinnedClientSslConfig(expectedServerFingerprintHex: String): PinnedClientSslConfig {
            val expectedBytes = CryptoPrimitives.hexToBytes(expectedServerFingerprintHex)!!
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore, charArrayOf())
            }
            val tm = PinnedCertificateTrustManager(expectedBytes)
            val ctx = SSLContext.getInstance("TLS").apply {
                init(kmf.getKeyManagers(), arrayOf<TrustManager>(tm), null)
            }
            val verifier = HostnameVerifier { _, session ->
                val cert = session.peerCertificates.firstOrNull() as? X509Certificate ?: return@HostnameVerifier false
                CryptoPrimitives.constantTimeEquals(CryptoPrimitives.sha256Bytes(cert.encoded), expectedBytes)
            }
            return PinnedClientSslConfig(ctx.socketFactory, tm, verifier)
        }

        private fun buildSelfSignedX509(cn: String, kp: java.security.KeyPair): X509Certificate {
            val sigAlgOid = derOid(intArrayOf(1, 2, 840, 10045, 4, 3, 2)) // ecdsa-with-SHA256
            val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
            val now = System.currentTimeMillis()
            val name = derSequence(
                derSet(
                    derSequence(
                        derOid(intArrayOf(2, 5, 4, 3)), // CN
                        derUtf8("TouchBridge-$cn"),
                    )
                )
            )
            val validity = derSequence(
                derUtcTime(Date(now - 60_000L)),
                derUtcTime(Date(now + 3_600_000L)),
            )
            val tbs = derSequence(
                derExplicit(0, derInteger(BigInteger.valueOf(2))), // v3
                derInteger(serial),
                derSequence(sigAlgOid),
                name,
                validity,
                name,
                kp.public.encoded,
            )
            val sigBytes = Signature.getInstance("SHA256withECDSA").run {
                initSign(kp.private)
                update(tbs)
                sign()
            }
            val certDer = derSequence(
                tbs,
                derSequence(sigAlgOid),
                derBitString(sigBytes),
            )
            val cf = CertificateFactory.getInstance("X.509")
            return cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        }

        private fun derTag(tag: Int, content: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            val len = content.size
            when {
                len < 128 -> out.write(len)
                len < 256 -> { out.write(0x81); out.write(len) }
                else -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xFF) }
            }
            out.write(content)
            return out.toByteArray()
        }

        private fun derSequence(vararg parts: ByteArray) = derTag(0x30, concat(*parts))
        private fun derSet(vararg parts: ByteArray) = derTag(0x31, concat(*parts))
        private fun derExplicit(tagNum: Int, inner: ByteArray) = derTag(0xA0 or tagNum, inner)
        private fun derInteger(v: BigInteger) = derTag(0x02, v.toByteArray())
        private fun derBitString(bytes: ByteArray) = derTag(0x03, byteArrayOf(0) + bytes)
        private fun derUtf8(s: String) = derTag(0x0C, s.toByteArray(Charsets.UTF_8))
        private fun derUtcTime(d: Date): ByteArray {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'").apply { timeZone = TimeZone.getTimeZone("UTC") }
            return derTag(0x17, fmt.format(d).toByteArray(Charsets.US_ASCII))
        }
        private fun derOid(nodes: IntArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(nodes[0] * 40 + nodes[1])
            for (i in 2 until nodes.size) {
                var v = nodes[i]
                val tmp = ByteArrayOutputStream()
                tmp.write(v and 0x7F)
                v = v ushr 7
                while (v > 0) {
                    tmp.write((v and 0x7F) or 0x80)
                    v = v ushr 7
                }
                val b = tmp.toByteArray().reversedArray()
                out.write(b)
            }
            return derTag(0x06, out.toByteArray())
        }
        private fun concat(vararg parts: ByteArray): ByteArray = ByteArrayOutputStream().apply {
            parts.forEach { write(it) }
        }.toByteArray()
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, cond: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!cond()) {
                kotlinx.coroutines.delay(25L)
            }
        }
    }

    @Test
    fun endToEndTlsPairingApprovalRejectionRevocationAndPinMismatch() = runBlocking {
        val receiverId = JvmEcIdentityProvider("rx")
        val controllerId = JvmEcIdentityProvider("ctrl")

        val rxStore = TrustedPeerStore(File(tempFolder.root, "rx.enc"), NoOpTestCipher())
        val ctrlStore = TrustedPeerStore(File(tempFolder.root, "ctrl.enc"), NoOpTestCipher())
        val pairingCoord = PairingSessionCoordinator()
        val rxSm = SessionStateMachine()
        val ctrlSm = SessionStateMachine()

        val server = ReceiverControlServer(
            identityProvider = receiverId,
            trustedPeerStore = rxStore,
            pairingCoordinator = pairingCoord,
            sessionStateMachine = rxSm,
            displayNameProvider = { "Test Tablet" },
        )
        val client = ControllerSessionClient(
            identityProvider = controllerId,
            trustedPeerStore = ctrlStore,
            sessionStateMachine = ctrlSm,
            displayNameProvider = { "Test Phone" },
        )

        val port = server.start(0)
        try {
            assertTrue(port in 1..65535)

            // 1. Untrusted peer cannot establish a session before pairing
            val fakeTrusted = TrustedPeerRecord(
                fingerprintSha256 = receiverId.getOrCreateIdentity().fingerprintSha256,
                displayName = "Test Tablet",
                role = "RECEIVER",
                lastKnownHost = "127.0.0.1",
                lastKnownPort = port,
                pairedAtEpochMs = 1L,
                lastConnectedAtEpochMs = 1L,
            )
            ctrlStore.upsertTrustedPeer(fakeTrusted)
            client.connectToTrustedPeer(fakeTrusted)
            waitUntil { ctrlSm.state.value.phase == SessionPhase.REJECTED }
            assertFalse(ctrlSm.state.value.isConnected)
            assertFalse(rxSm.state.value.isConnected)
            ctrlStore.forgetPeer(fakeTrusted.fingerprintSha256)

            // 2. Pinning a mismatched certificate fingerprint fails TLS immediately
            val wrongFp = "f".repeat(64)
            val mismatched = fakeTrusted.copy(fingerprintSha256 = wrongFp)
            ctrlStore.upsertTrustedPeer(mismatched)
            client.connectToTrustedPeer(mismatched)
            waitUntil { ctrlSm.state.value.phase == SessionPhase.ERROR }
            assertFalse(ctrlSm.state.value.isConnected)
            ctrlStore.forgetPeer(wrongFp)

            // 3. Rejection flow: Receiver rejects incoming pairing request cleanly
            val sReject = pairingCoord.startPairingSession(
                host = "127.0.0.1",
                port = port,
                receiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                receiverDisplayName = "Test Tablet",
            )
            val parsedReject = (PairingSessionCoordinator.parsePairingUri(sReject.qrPayload) as PairingUriParseResult.Valid).payload
            client.pairWithReceiver(parsedReject)
            waitUntil { server.pendingApproval.value != null }
            server.rejectIncomingPairing(sReject.pairingId)
            waitUntil { ctrlSm.state.value.phase == SessionPhase.REJECTED }
            assertTrue(rxStore.getTrustedPeers().isEmpty())
            assertTrue(ctrlStore.getTrustedPeers().isEmpty())

            // 4. Full successful pairing -> Receiver approval -> Authenticated TLS session
            val sAccept = pairingCoord.startPairingSession(
                host = "127.0.0.1",
                port = port,
                receiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                receiverDisplayName = "Test Tablet",
            )
            val parsedAccept = (PairingSessionCoordinator.parsePairingUri(sAccept.qrPayload) as PairingUriParseResult.Valid).payload
            client.pairWithReceiver(parsedAccept)
            waitUntil { server.pendingApproval.value != null }
            val approval = server.pendingApproval.value!!
            assertEquals("Test Phone", approval.controllerDisplayName)
            assertEquals(controllerId.getOrCreateIdentity().shortFingerprint, approval.controllerShortFingerprint)

            server.approveIncomingPairing(approval.pairingId)
            waitUntil { ctrlSm.state.value.isConnected && rxSm.state.value.isConnected }
            assertNotNull(client.activeSessionInfo.value)

            // Clean disconnect + trusted reconnect
            client.disconnect("Done testing")
            waitUntil { ctrlSm.state.value.phase == SessionPhase.DISCONNECTED && !rxSm.state.value.isConnected }

            val pairedReceiver = ctrlStore.getTrustedPeers().first()
            client.connectToTrustedPeer(pairedReceiver)
            waitUntil { ctrlSm.state.value.isConnected && rxSm.state.value.isConnected }

            // Simulate abrupt transport drop -> client enters Reconnecting & recovers automatically via backoff
            server.simulateAbruptDropForTest()
            waitUntil { ctrlSm.state.value.phase == SessionPhase.RECONNECTING }
            waitUntil(timeoutMs = 8_000L) { ctrlSm.state.value.isConnected && rxSm.state.value.isConnected }

            // 5. Revocation disconnects active session & refuses future SESSION_INIT
            server.revokeTrustedController(controllerId.getOrCreateIdentity().fingerprintSha256)
            waitUntil { !rxSm.state.value.isConnected && ctrlSm.state.value.phase == SessionPhase.REJECTED }

            // Attempting to connect using old credentials fails permanently
            ctrlStore.upsertTrustedPeer(pairedReceiver)
            client.connectToTrustedPeer(pairedReceiver)
            waitUntil { ctrlSm.state.value.phase == SessionPhase.REJECTED }
            assertFalse(rxSm.state.value.isConnected)
        } finally {
            client.release()
            server.stop()
        }
    }

    @Test
    fun heartbeatTimeout_closesStaleConnectionCleanly() = runBlocking {
        val receiverId = JvmEcIdentityProvider("rx-hb")
        val controllerId = JvmEcIdentityProvider("ctrl-hb")
        val rxStore = TrustedPeerStore(File(tempFolder.root, "rx_hb.enc"), NoOpTestCipher())
        val rxSm = SessionStateMachine()

        // Pair a raw silent WebSocket via trusted cert so server watchdog detects missing PONG/activity
        val controllerFp = controllerId.getOrCreateIdentity().fingerprintSha256
        rxStore.upsertTrustedPeer(
            TrustedPeerRecord(
                fingerprintSha256 = controllerFp,
                displayName = "Silent Peer",
                role = "CONTROLLER",
                lastKnownHost = "127.0.0.1",
                lastKnownPort = 1234,
                pairedAtEpochMs = 1L,
                lastConnectedAtEpochMs = 1L,
            )
        )
        val server = ReceiverControlServer(
            identityProvider = receiverId,
            trustedPeerStore = rxStore,
            pairingCoordinator = PairingSessionCoordinator(),
            sessionStateMachine = rxSm,
            displayNameProvider = { "Tab HB" },
            heartbeatIntervalMs = 80L,
            heartbeatTimeoutMs = 200L,
        )
        val port = server.start(0)
        val ssl = controllerId.createPinnedClientSslConfig(receiverId.getOrCreateIdentity().fingerprintSha256)
        val okClient = okhttp3.OkHttpClient.Builder()
            .sslSocketFactory(ssl.sslSocketFactory, ssl.trustManager)
            .hostnameVerifier(ssl.hostnameVerifier)
            .build()
        try {
            val req = okhttp3.Request.Builder().url("wss://127.0.0.1:$port/").build()
            val closedSignal = java.util.concurrent.CountDownLatch(1)
            val ws = okClient.newWebSocket(
                req,
                object : okhttp3.WebSocketListener() {
                    override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) {
                        webSocket.send(
                            ControlProtocol.encode(
                                ControlMessage.SessionInit("Silent Peer", "CONTROLLER", "nonce-hb")
                            )
                        )
                    }

                    override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                        closedSignal.countDown()
                    }

                    override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        closedSignal.countDown()
                    }

                    override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) {
                        closedSignal.countDown()
                    }
                },
            )
            waitUntil { rxSm.state.value.isConnected }
            // Do not answer server's PINGs -> heartbeat watchdog must disconnect within timeout
            assertTrue(closedSignal.await(3, java.util.concurrent.TimeUnit.SECONDS))
            waitUntil { !rxSm.state.value.isConnected }
            ws.cancel()
        } finally {
            okClient.dispatcher.executorService.shutdown()
            server.stop()
        }
    }

    @Test
    fun unauthenticatedCapabilitiesOversizedFramesAndConnectionCapAreRejected() = runBlocking {
        val receiverId = JvmEcIdentityProvider("rx-sec")
        val rogueId = JvmEcIdentityProvider("rogue-sec")
        val rxStore = TrustedPeerStore(File(tempFolder.root, "rx_sec.enc"), NoOpTestCipher())
        val server = ReceiverControlServer(
            identityProvider = receiverId,
            trustedPeerStore = rxStore,
            pairingCoordinator = PairingSessionCoordinator(),
            sessionStateMachine = SessionStateMachine(),
            displayNameProvider = { "Test Tablet" },
        )
        val port = server.start(0)
        val ssl = rogueId.createPinnedClientSslConfig(receiverId.getOrCreateIdentity().fingerprintSha256)
        val okClient = okhttp3.OkHttpClient.Builder()
            .sslSocketFactory(ssl.sslSocketFactory, ssl.trustManager)
            .hostnameVerifier(ssl.hostnameVerifier)
            .build()
        val extraSockets = mutableListOf<okhttp3.WebSocket>()
        try {
            // 1. Unauthenticated CapabilityNegotiation must be rejected with UNTRUSTED_PEER and closed
            val receivedErr = java.util.concurrent.CountDownLatch(1)
            val closedUnauth = java.util.concurrent.CountDownLatch(1)
            var errCode: ProtocolErrorCode? = null
            val wsUnauth = okClient.newWebSocket(
                okhttp3.Request.Builder().url("wss://127.0.0.1:$port/").build(),
                object : okhttp3.WebSocketListener() {
                    override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) {
                        webSocket.send(
                            ControlProtocol.encode(
                                ControlMessage.CapabilityNegotiation("Rogue", "CONTROLLER")
                            )
                        )
                    }

                    override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                        val decoded = ControlProtocol.decode(text)
                        if (decoded is ControlDecodeResult.Valid && decoded.message is ControlMessage.Error) {
                            errCode = (decoded.message as ControlMessage.Error).code
                            receivedErr.countDown()
                        }
                    }

                    override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                        closedUnauth.countDown()
                    }

                    override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        closedUnauth.countDown()
                    }
                },
            )
            assertTrue(receivedErr.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(ProtocolErrorCode.UNTRUSTED_PEER, errCode)
            assertTrue(closedUnauth.await(3, java.util.concurrent.TimeUnit.SECONDS))
            wsUnauth.cancel()

            // 2. Oversized WebSocket frame (> 16,384 bytes) must be rejected by Draft_6455 maxFrameSize
            val oversizedClosed = java.util.concurrent.CountDownLatch(1)
            var closeCodeObserved = -1
            val wsOversized = okClient.newWebSocket(
                okhttp3.Request.Builder().url("wss://127.0.0.1:$port/").build(),
                object : okhttp3.WebSocketListener() {
                    override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) {
                        webSocket.send("X".repeat(ControlProtocolConstants.MAX_MESSAGE_BYTES + 256))
                    }

                    override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        closeCodeObserved = code
                        webSocket.close(code, reason)
                        oversizedClosed.countDown()
                    }

                    override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        closeCodeObserved = code
                        oversizedClosed.countDown()
                    }

                    override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) {
                        oversizedClosed.countDown()
                    }
                },
            )
            assertTrue(oversizedClosed.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("Expected close code 1009 or transport abort, got $closeCodeObserved", closeCodeObserved == 1009 || closeCodeObserved == -1)
            wsOversized.cancel()

            // 3. Concurrent socket cap (MAX_CONCURRENT_CONNECTIONS = 4): 5th open socket must be closed immediately
            val openedFour = java.util.concurrent.CountDownLatch(ReceiverControlServer.MAX_CONCURRENT_CONNECTIONS)
            repeat(ReceiverControlServer.MAX_CONCURRENT_CONNECTIONS) {
                extraSockets += okClient.newWebSocket(
                    okhttp3.Request.Builder().url("wss://127.0.0.1:$port/").build(),
                    object : okhttp3.WebSocketListener() {
                        override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) {
                            openedFour.countDown()
                        }
                    },
                )
            }
            assertTrue(openedFour.await(3, java.util.concurrent.TimeUnit.SECONDS))

            val rejectedFifth = java.util.concurrent.CountDownLatch(1)
            var fifthCloseCode = -1
            val fifthWs = okClient.newWebSocket(
                okhttp3.Request.Builder().url("wss://127.0.0.1:$port/").build(),
                object : okhttp3.WebSocketListener() {
                    override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        fifthCloseCode = code
                        webSocket.close(code, reason)
                        rejectedFifth.countDown()
                    }

                    override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                        fifthCloseCode = code
                        rejectedFifth.countDown()
                    }
                },
            )
            assertTrue(rejectedFifth.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(1008, fifthCloseCode)
            fifthWs.cancel()

            // 4. Fragmented WebSocket message exceeding 16,384 bytes (3 fragments of 5,600B each = 16,800B)
            // must be aborted by Draft_6455 checkBufferLimit() before full message reassembly
            extraSockets.forEach { it.cancel() }
            extraSockets.clear()
            waitUntil { true }
            kotlinx.coroutines.delay(150L)

            val fragClosed = java.util.concurrent.CountDownLatch(1)
            var fragCloseCode = -1
            val fragClient = object : org.java_websocket.client.WebSocketClient(
                java.net.URI("wss://127.0.0.1:$port/"),
            ) {
                override fun onOpen(handshakedata: org.java_websocket.handshake.ServerHandshake) {
                    val chunk = java.nio.ByteBuffer.wrap("F".repeat(5_600).toByteArray(Charsets.UTF_8))
                    sendFragmentedFrame(org.java_websocket.enums.Opcode.TEXT, chunk.duplicate(), false)
                    sendFragmentedFrame(org.java_websocket.enums.Opcode.TEXT, chunk.duplicate(), false)
                    sendFragmentedFrame(org.java_websocket.enums.Opcode.TEXT, chunk.duplicate(), true)
                }

                override fun onMessage(message: String) {}

                override fun onClose(code: Int, reason: String, remote: Boolean) {
                    fragCloseCode = code
                    fragClosed.countDown()
                }

                override fun onError(ex: Exception) {
                    fragClosed.countDown()
                }
            }
            fragClient.setSocketFactory(ssl.sslSocketFactory)
            fragClient.connect()
            assertTrue(fragClosed.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(1009, fragCloseCode)
            runCatching { fragClient.close() }
            Unit
        } finally {
            extraSockets.forEach { it.cancel() }
            okClient.dispatcher.executorService.shutdown()
            server.stop()
        }
    }

    @Test
    fun m3RemoteControl_enforcesAuthorizationOrderingCancelAccessibilityReconnectAndM2Compat(): Unit = runBlocking {
        val receiverId = JvmEcIdentityProvider("rx-m3")
        val controllerId = JvmEcIdentityProvider("ctrl-m3")
        val rxStore = TrustedPeerStore(File(tempFolder.root, "rx_m3.enc"), NoOpTestCipher())
        val ctrlStore = TrustedPeerStore(File(tempFolder.root, "ctrl_m3.enc"), NoOpTestCipher())
        val pairingCoord = PairingSessionCoordinator()
        val rxSm = SessionStateMachine()
        val ctrlSm = SessionStateMachine()

        val executedLog = java.util.Collections.synchronizedList(mutableListOf<String>())
        var fakeA11yReady = true
        var fakeInteractive = true
        var cancelCalls = 0
        var sessionActive = false

        val fakeExecutor = object : com.touchbridge.app.core.control.RemoteInputExecutor {
            override fun snapshot() = com.touchbridge.app.core.control.ReceiverDisplaySnapshot(
                accessibilityReady = fakeA11yReady,
                screenInteractive = fakeInteractive,
                cursorVisible = sessionActive,
                widthPx = 1200,
                heightPx = 1920,
                cursorXNorm = 0.5f,
                cursorYNorm = 0.5f,
            )

            override fun setRemoteSessionActive(active: Boolean, controllerName: String?) {
                sessionActive = active
            }

            override suspend fun executeDiscrete(request: ControlMessage.RemoteInputRequest): com.touchbridge.app.core.control.InputExecutionResult {
                executedLog.add(request.action.name)
                return com.touchbridge.app.core.control.InputExecutionResult(true)
            }

            override suspend fun applyRelativeMove(dxNorm: Float, dyNorm: Float, isDrag: Boolean): com.touchbridge.app.core.control.InputExecutionResult {
                executedLog.add(if (isDrag) "DRAG_MOVE" else "MOVE")
                return com.touchbridge.app.core.control.InputExecutionResult(true)
            }

            override fun cancelActiveGestures(reason: String) {
                cancelCalls += 1
            }
        }

        val server = ReceiverControlServer(
            identityProvider = receiverId,
            trustedPeerStore = rxStore,
            pairingCoordinator = pairingCoord,
            sessionStateMachine = rxSm,
            displayNameProvider = { "Test Tablet" },
            remoteInputExecutor = fakeExecutor,
            supportsRemoteControl = true,
        )
        val client = ControllerSessionClient(
            identityProvider = controllerId,
            trustedPeerStore = ctrlStore,
            sessionStateMachine = ctrlSm,
            displayNameProvider = { "Test Phone" },
            supportsRemoteControl = true,
        )

        val port = server.start(0)
        try {
            // Pair & approve
            val session = pairingCoord.startPairingSession(
                host = "127.0.0.1",
                port = port,
                receiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                receiverDisplayName = "Test Tablet",
            )
            val parsed = (PairingSessionCoordinator.parsePairingUri(session.qrPayload) as PairingUriParseResult.Valid).payload
            client.pairWithReceiver(parsed)
            waitUntil { server.pendingApproval.value != null }
            server.approveIncomingPairing(server.pendingApproval.value!!.pairingId)
            waitUntil { ctrlSm.state.value.isConnected && rxSm.state.value.isConnected }
            waitUntil { client.remoteControlState.value.receiverSupportsRemoteControl }

            // Pairing alone must NOT grant remote input authorization
            assertFalse(server.remoteControlAuthorized.value)
            assertFalse(client.remoteControlState.value.authorized)
            assertFalse(client.sendRemoteInput(RemoteInputAction.TAP))
            assertTrue(executedLog.isEmpty())

            // Receiver explicitly authorizes remote control
            assertTrue(server.setRemoteControlAuthorized(true))
            waitUntil { client.remoteControlState.value.authorized && sessionActive }
            assertEquals(1200, client.remoteControlState.value.displayWidthPx)

            // Execute full suite of gestures & nav
            assertTrue(client.sendRemoteInput(RemoteInputAction.MOVE, dxNorm = 0.04f, dyNorm = -0.02f))
            assertTrue(client.sendRemoteInput(RemoteInputAction.TAP))
            assertTrue(client.sendRemoteInput(RemoteInputAction.DOUBLE_TAP))
            assertTrue(client.sendRemoteInput(RemoteInputAction.LONG_PRESS, durationMs = 600L))
            assertTrue(client.sendRemoteInput(RemoteInputAction.DRAG_START))
            assertTrue(client.sendRemoteInput(RemoteInputAction.DRAG_MOVE, dxNorm = 0.05f, dyNorm = 0.05f))
            assertTrue(client.sendRemoteInput(RemoteInputAction.DRAG_END))
            assertTrue(client.sendRemoteInput(RemoteInputAction.SWIPE, swipeDir = RemoteSwipeDirection.LEFT))
            assertTrue(client.sendRemoteInput(RemoteInputAction.SCROLL, scrollDxNorm = 0f, scrollDyNorm = -0.3f))
            assertTrue(client.sendRemoteInput(RemoteInputAction.NAV_BACK))
            assertTrue(client.sendRemoteInput(RemoteInputAction.NAV_HOME))
            assertTrue(client.sendRemoteInput(RemoteInputAction.NAV_RECENTS))

            waitUntil { executedLog.contains("NAV_RECENTS") && client.remoteControlState.value.lastCommandRttMs != null }
            assertTrue(executedLog.contains("MOVE"))
            assertTrue(executedLog.contains("DRAG_MOVE"))

            // Cancel resets active gestures cleanly
            val prevCancels = cancelCalls
            assertTrue(client.sendRemoteInput(RemoteInputAction.CANCEL))
            waitUntil { cancelCalls > prevCancels }

            // Losing Accessibility immediately revokes remote control & pauses cursor
            fakeA11yReady = false
            server.notifyRuntimeEnvironmentChanged()
            waitUntil { !server.remoteControlAuthorized.value && !client.remoteControlState.value.authorized && !sessionActive }
            assertFalse(client.sendRemoteInput(RemoteInputAction.TAP))

            // Restoring Accessibility still requires explicit re-authorization
            fakeA11yReady = true
            server.notifyRuntimeEnvironmentChanged()
            kotlinx.coroutines.delay(150L)
            assertFalse(server.remoteControlAuthorized.value)
            assertTrue(server.setRemoteControlAuthorized(true))
            waitUntil { client.remoteControlState.value.authorized }

            // Disconnect & trusted reconnect must NOT silently restore remote control authorization
            client.disconnect("Restart test")
            waitUntil { !rxSm.state.value.isConnected && !sessionActive }
            assertFalse(server.remoteControlAuthorized.value)

            client.connectToTrustedPeer(ctrlStore.getTrustedPeers().first())
            waitUntil { ctrlSm.state.value.isConnected && rxSm.state.value.isConnected }
            waitUntil { client.remoteControlState.value.receiverSupportsRemoteControl }
            assertFalse(server.remoteControlAuthorized.value)
            assertFalse(client.remoteControlState.value.authorized)

            // Authorizing then revoking trust must terminate session & block remote control permanently
            assertTrue(server.setRemoteControlAuthorized(true))
            waitUntil { client.remoteControlState.value.authorized }
            server.revokeTrustedController(controllerId.getOrCreateIdentity().fingerprintSha256)
            waitUntil { !rxSm.state.value.isConnected && ctrlSm.state.value.phase == SessionPhase.REJECTED }
            assertFalse(server.remoteControlAuthorized.value)
            assertFalse(sessionActive)

            // M2-only peer (supportsRemoteControl = false) remains compatible for M2 session without M3 remote control
            val m2Id = JvmEcIdentityProvider("m2-legacy")
            val m2Store = TrustedPeerStore(File(tempFolder.root, "m2_legacy.enc"), NoOpTestCipher())
            val m2Sm = SessionStateMachine()
            val m2Client = ControllerSessionClient(
                identityProvider = m2Id,
                trustedPeerStore = m2Store,
                sessionStateMachine = m2Sm,
                displayNameProvider = { "Legacy M2" },
                supportsRemoteControl = false,
            )
            try {
                val sM2 = pairingCoord.startPairingSession(
                    host = "127.0.0.1",
                    port = port,
                    receiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                    receiverDisplayName = "Test Tablet",
                )
                val pM2 = (PairingSessionCoordinator.parsePairingUri(sM2.qrPayload) as PairingUriParseResult.Valid).payload
                m2Client.pairWithReceiver(pM2)
                waitUntil { server.pendingApproval.value != null }
                server.approveIncomingPairing(server.pendingApproval.value!!.pairingId)
                waitUntil { m2Sm.state.value.isConnected && rxSm.state.value.isConnected }
                assertFalse(server.peerRemoteControlSupported.value)
                assertFalse(m2Client.sendRemoteInput(RemoteInputAction.TAP))
            } finally {
                m2Client.release()
            }
        } finally {
            client.release()
            server.stop()
        }
    }

    @Test
    fun pinnedTlsMediaTransport_streamsFramesAndRejectsWrongTokenOrCert(): Unit = runBlocking {
        val receiverId = JvmEcIdentityProvider("media-rx")
        val controllerId = JvmEcIdentityProvider("media-ctrl")
        val rogueId = JvmEcIdentityProvider("media-rogue")
        val mediaServer = PinnedTlsMediaServer(receiverId)
        val mediaClient = PinnedTlsMediaClient(controllerId)
        val badTokenClient = PinnedTlsMediaClient(controllerId)
        val rogueClient = PinnedTlsMediaClient(rogueId)

        try {
            val port = mediaServer.start(
                expectedControllerFingerprintHex = controllerId.getOrCreateIdentity().fingerprintSha256,
                streamToken = "valid-stream-token-m4",
            )

            // 1. Rogue cert must be rejected cleanly
            var rogueClosed = false
            rogueClient.connect(
                host = "127.0.0.1",
                port = port,
                expectedReceiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                streamToken = "valid-stream-token-m4",
                onFrame = {},
                onStats = {},
                onClosed = { rogueClosed = true },
            )
            waitUntil { rogueClosed }

            // 2. Wrong token from trusted cert must be rejected cleanly
            var badTokenClosed = false
            badTokenClient.connect(
                host = "127.0.0.1",
                port = port,
                expectedReceiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                streamToken = "wrong-token",
                onFrame = {},
                onStats = {},
                onClosed = { badTokenClosed = true },
            )
            waitUntil { badTokenClosed }

            // 3. Valid cert + token delivers SPS/PPS + keyframe in order
            val received = mutableListOf<MediaFramePacket>()
            var connected = false
            mediaClient.connect(
                host = "127.0.0.1",
                port = port,
                expectedReceiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                streamToken = "valid-stream-token-m4",
                onFrame = { pkt -> synchronized(received) { received.add(pkt) } },
                onStats = { st -> if (st.connected) connected = true },
                onClosed = {},
            )
            waitUntil { connected }

            val sps = MediaFramePacket(720, 1280, 0, MediaFrameWire.FLAG_CODEC_CONFIG, 0L, byteArrayOf(0, 0, 0, 1, 103))
            val key = MediaFramePacket(720, 1280, 0, MediaFrameWire.FLAG_KEY_FRAME, 1000L, byteArrayOf(0, 0, 0, 1, 101))
            mediaServer.offerFrame(sps)
            mediaServer.offerFrame(key)

            waitUntil { synchronized(received) { received.size >= 2 } }
            synchronized(received) {
                assertEquals(sps, received[0])
                assertEquals(key, received[1])
            }
        } finally {
            rogueClient.disconnect()
            badTokenClient.disconnect()
            mediaClient.disconnect()
            mediaServer.stop()
        }
    }

    @Test
    fun streamControl_gatesOnConsentAndHaltsImmediatelyOnStop(): Unit = runBlocking {
        val receiverId = JvmEcIdentityProvider("m4-rx")
        val controllerId = JvmEcIdentityProvider("m4-ctrl")
        val rxStore = TrustedPeerStore(File(tempFolder.root, "m4_rx.enc"), NoOpTestCipher())
        val ctrlStore = TrustedPeerStore(File(tempFolder.root, "m4_ctrl.enc"), NoOpTestCipher())
        val pairingCoord = PairingSessionCoordinator()
        val rxSm = SessionStateMachine()
        val ctrlSm = SessionStateMachine()

        val server = ReceiverControlServer(
            identityProvider = receiverId,
            trustedPeerStore = rxStore,
            pairingCoordinator = pairingCoord,
            sessionStateMachine = rxSm,
            displayNameProvider = { "M4 Tablet" },
            supportsScreenStream = true,
        )
        val client = ControllerSessionClient(
            identityProvider = controllerId,
            trustedPeerStore = ctrlStore,
            sessionStateMachine = ctrlSm,
            displayNameProvider = { "M4 Phone" },
            supportsScreenStream = true,
        )

        try {
            val port = server.start(0)
            val s = pairingCoord.startPairingSession(
                host = "127.0.0.1",
                port = port,
                receiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                receiverDisplayName = "M4 Tablet",
            )
            val parsed = (PairingSessionCoordinator.parsePairingUri(s.qrPayload) as PairingUriParseResult.Valid).payload
            client.pairWithReceiver(parsed)
            waitUntil { server.pendingApproval.value != null }
            server.approveIncomingPairing(server.pendingApproval.value!!.pairingId)
            waitUntil { ctrlSm.state.value.isConnected && client.screenStreamState.value.receiverSupportsScreenStream }

            assertFalse(server.screenStreamActive.value)
            assertTrue(client.sendStreamControl(StreamControlAction.START, StreamQualityPreset.LOW_480P))
            waitUntil { server.streamRequestPending.value && client.screenStreamState.value.consentPending }
            assertFalse(server.screenStreamActive.value)

            val collector = launch {
                val frame = client.incomingMediaFrames.first()
                assertEquals(576, frame.widthPx)
            }
            val opened = server.openScreenStreamChannel(576, 1280, 0, StreamQualityPreset.BALANCED_720P) {}
            assertNotNull(opened)
            waitUntil { client.screenStreamState.value.active && client.screenStreamState.value.connectedToMediaSocket }
            server.offerEncodedVideoFrame(
                MediaFramePacket(576, 1280, 0, MediaFrameWire.FLAG_KEY_FRAME, 50L, byteArrayOf(1, 2, 3, 4)),
            )
            withTimeout(5_000L) { collector.join() }

            server.haltScreenStream("User stopped share", notifyPeer = true)
            waitUntil { !server.screenStreamActive.value && !client.screenStreamState.value.active }
        } finally {
            client.release()
            server.stop()
        }
    }

    @Test
    fun androidFileTransfer_bidirectionalPushAndPullVerifySha256WithExplicitConsent(): Unit = runBlocking {
        val receiverId = JvmEcIdentityProvider("m5-rx")
        val controllerId = JvmEcIdentityProvider("m5-ctrl")
        val rxStore = TrustedPeerStore(File(tempFolder.root, "m5_rx.enc"), NoOpTestCipher())
        val ctrlStore = TrustedPeerStore(File(tempFolder.root, "m5_ctrl.enc"), NoOpTestCipher())
        val pairingCoord = PairingSessionCoordinator()
        val rxSm = SessionStateMachine()
        val ctrlSm = SessionStateMachine()

        val pushPayload = "TouchBridge M5 Controller->Receiver payload".toByteArray(Charsets.UTF_8)
        val pullPayload = "TouchBridge M5 Receiver->Controller payload".toByteArray(Charsets.UTF_8)
        fun shaHex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        val pushSha = shaHex(pushPayload)
        val pullSha = shaHex(pullPayload)
        var rxSavedBytes: ByteArray? = null
        var ctrlSavedBytes: ByteArray? = null

        val server = ReceiverControlServer(
            identityProvider = receiverId,
            trustedPeerStore = rxStore,
            pairingCoordinator = pairingCoord,
            sessionStateMachine = rxSm,
            displayNameProvider = { "M5 Tablet" },
            supportsFileTransfer = true,
            fileCacheDir = tempFolder.root,
            onPersistReceivedFile = { f, name ->
                rxSavedBytes = f.readBytes()
                "Downloads/TouchBridge/$name"
            },
            onOpenPullInput = { JvmByteArrayInputStream(pullPayload) },
        )
        val client = ControllerSessionClient(
            identityProvider = controllerId,
            trustedPeerStore = ctrlStore,
            sessionStateMachine = ctrlSm,
            displayNameProvider = { "M5 Phone" },
            supportsFileTransfer = true,
            fileCacheDir = tempFolder.root,
            onPersistReceivedFile = { f, name ->
                ctrlSavedBytes = f.readBytes()
                "Downloads/TouchBridge/$name"
            },
            onOpenPushInput = { JvmByteArrayInputStream(pushPayload) },
        )

        try {
            val port = server.start(0)
            val s = pairingCoord.startPairingSession(
                host = "127.0.0.1",
                port = port,
                receiverFingerprintHex = receiverId.getOrCreateIdentity().fingerprintSha256,
                receiverDisplayName = "M5 Tablet",
            )
            val parsed = (PairingSessionCoordinator.parsePairingUri(s.qrPayload) as PairingUriParseResult.Valid).payload
            client.pairWithReceiver(parsed)
            waitUntil { server.pendingApproval.value != null }
            server.approveIncomingPairing(server.pendingApproval.value!!.pairingId)
            waitUntil { ctrlSm.state.value.isConnected && client.activeSessionInfo.value?.remoteCapabilities?.supportsFileTransfer == true }

            // 1. PUSH Controller -> Receiver with explicit consent & SHA-256 verification
            val pushId = client.offerFileToReceiver(
                SelectedLocalFile(null, "push_doc.txt", pushPayload.size.toLong(), pushSha),
            )
            assertNotNull(pushId)
            waitUntil { server.activeFileTransfer.value?.awaitingConsent == true }
            server.respondToIncomingFileOffer(pushId!!, accept = true)
            waitUntil {
                server.activeFileTransfer.value?.state == FileTransferControlState.COMPLETED &&
                    client.activeFileTransfer.value?.state == FileTransferControlState.COMPLETED
            }
            assertEquals(true, server.activeFileTransfer.value?.sha256Verified)
            assertEquals(true, client.activeFileTransfer.value?.sha256Verified)
            assertEquals(pushSha, shaHex(rxSavedBytes!!))

            // 2. PULL Receiver -> Controller with explicit consent & SHA-256 verification
            val pullId = server.sendFileToController(
                SelectedLocalFile(null, "pull_img.bin", pullPayload.size.toLong(), pullSha),
            )
            assertNotNull(pullId)
            waitUntil { client.activeFileTransfer.value?.awaitingConsent == true }
            client.respondToIncomingFileOffer(pullId!!, accept = true)
            waitUntil {
                client.activeFileTransfer.value?.state == FileTransferControlState.COMPLETED &&
                    server.activeFileTransfer.value?.state == FileTransferControlState.COMPLETED
            }
            assertEquals(true, client.activeFileTransfer.value?.sha256Verified)
            assertEquals(pullSha, shaHex(ctrlSavedBytes!!))
        } finally {
            client.release()
            server.stop()
        }
    }
}
