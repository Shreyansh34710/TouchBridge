package com.touchbridge.app.core.connectivity

import com.touchbridge.app.core.control.InputSubmitOutcome
import com.touchbridge.app.core.control.NoOpRemoteInputExecutor
import com.touchbridge.app.core.control.RemoteInputCoordinator
import com.touchbridge.app.core.control.RemoteInputExecutor
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.security.CryptoPrimitives
import com.touchbridge.app.core.security.DeviceIdentityProvider
import com.touchbridge.app.core.security.IncomingPairVerificationResult
import com.touchbridge.app.core.security.PairingSessionCoordinator
import com.touchbridge.app.core.security.PendingPairingApproval
import com.touchbridge.app.core.security.TrustedPeerRecord
import com.touchbridge.app.core.security.TrustedPeerStore
import com.touchbridge.app.core.session.SessionAuthProof
import com.touchbridge.app.core.session.SessionPhase
import com.touchbridge.app.core.session.SessionState
import com.touchbridge.app.core.session.SessionStateMachine
import com.touchbridge.app.core.streaming.AndroidFileTransferRecord
import com.touchbridge.app.core.streaming.MediaFramePacket
import com.touchbridge.app.core.streaming.PinnedTlsFileServer
import com.touchbridge.app.core.streaming.PinnedTlsMediaServer
import com.touchbridge.app.core.streaming.SelectedLocalFile
import com.touchbridge.app.core.streaming.StreamControlAction
import com.touchbridge.app.core.streaming.toStreamSpec
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.java_websocket.WebSocket
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.SSLParametersWebSocketServerFactory
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLParameters

internal data class PeerSocketContext(
    val controllerFingerprintHex: String,
    @Volatile var authenticatedSessionId: String? = null,
    @Volatile var controllerDisplayName: String = "TouchBridge Controller",
    @Volatile var pendingPairingId: String? = null,
    @Volatile var lastActivityMs: Long = System.currentTimeMillis(),
)

/**
 * TLS mutual-auth WebSocket server running on the TouchBridge Receiver.
 * Validates peer certificates directly from the TLS SSLSession and delegates
 * pairing, approval, session initialization, heartbeat, and revocation.
 */
class ReceiverControlServer(
    private val identityProvider: DeviceIdentityProvider,
    private val trustedPeerStore: TrustedPeerStore,
    private val pairingCoordinator: PairingSessionCoordinator,
    private val sessionStateMachine: SessionStateMachine,
    private val displayNameProvider: () -> String,
    private val onPeerStoreChanged: () -> Unit = {},
    private val onEventNotice: (String) -> Unit = {},
    private val remoteInputExecutor: RemoteInputExecutor = NoOpRemoteInputExecutor,
    private val supportsRemoteControl: Boolean = true,
    private val supportsScreenStream: Boolean = true,
    private val supportsFileTransfer: Boolean = true,
    private val fileCacheDir: File? = null,
    private val onPersistReceivedFile: (File, String) -> String = { f, _ -> f.absolutePath },
    private val onOpenPullInput: (String) -> InputStream? = { null },
    private val onStreamControlRequest: (StreamControlAction, StreamQualityPreset?) -> Unit = { _, _ -> },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val heartbeatIntervalMs: Long = ControlProtocolConstants.DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val heartbeatTimeoutMs: Long = ControlProtocolConstants.DEFAULT_HEARTBEAT_TIMEOUT_MS,
) {
    private val lock = Any()
    private var serverInstance: InternalWssServer? = null
    private var activeSessionConn: WebSocket? = null
    private val contexts = ConcurrentHashMap<WebSocket, PeerSocketContext>()
    private var heartbeatJob: Job? = null
    private var pingSeq: Long = 0L

    private val inputCoordinator = RemoteInputCoordinator()
    private val inputWakeup = Channel<Unit>(Channel.CONFLATED)
    private var inputConsumerJob: Job? = null
    @Volatile
    private var peerSupportsRemoteControl: Boolean = false
    @Volatile
    private var peerSupportsScreenStream: Boolean = false
    @Volatile
    private var peerSupportsFileTransfer: Boolean = false
    private val mediaServer = PinnedTlsMediaServer(identityProvider, scope)
    private val fileServer = PinnedTlsFileServer(identityProvider, scope)
    @Volatile private var activeMediaPort: Int = 0
    @Volatile private var activeStreamToken: String? = null
    @Volatile private var activeStreamQuality: StreamQualityPreset = StreamQualityPreset.BALANCED_720P
    @Volatile private var activeStreamWidth: Int = 0
    @Volatile private var activeStreamHeight: Int = 0
    @Volatile private var activeStreamRotation: Int = 0

    private val _listeningPort = MutableStateFlow<Int?>(null)
    val listeningPort: StateFlow<Int?> = _listeningPort.asStateFlow()

    private val _connectedPeerFingerprint = MutableStateFlow<String?>(null)
    val connectedPeerFingerprint: StateFlow<String?> = _connectedPeerFingerprint.asStateFlow()

    private val _pendingApproval = MutableStateFlow<PendingPairingApproval?>(null)
    val pendingApproval: StateFlow<PendingPairingApproval?> = _pendingApproval.asStateFlow()

    private val _remoteControlAuthorized = MutableStateFlow(false)
    val remoteControlAuthorized: StateFlow<Boolean> = _remoteControlAuthorized.asStateFlow()

    private val _lastRemoteActionLabel = MutableStateFlow<String?>(null)
    val lastRemoteActionLabel: StateFlow<String?> = _lastRemoteActionLabel.asStateFlow()

    private val _peerRemoteControlSupported = MutableStateFlow(false)
    val peerRemoteControlSupported: StateFlow<Boolean> = _peerRemoteControlSupported.asStateFlow()

    private val _screenStreamActive = MutableStateFlow(false)
    val screenStreamActive: StateFlow<Boolean> = _screenStreamActive.asStateFlow()

    private val _streamRequestPending = MutableStateFlow(false)
    val streamRequestPending: StateFlow<Boolean> = _streamRequestPending.asStateFlow()

    private val _requestedStreamQuality = MutableStateFlow(StreamQualityPreset.BALANCED_720P)
    val requestedStreamQuality: StateFlow<StreamQualityPreset> = _requestedStreamQuality.asStateFlow()

    private val _activeFileTransfer = MutableStateFlow<AndroidFileTransferRecord?>(null)
    val activeFileTransfer: StateFlow<AndroidFileTransferRecord?> = _activeFileTransfer.asStateFlow()

    suspend fun start(bindPort: Int = 0): Int {
        synchronized(lock) {
            serverInstance?.let { existing ->
                val p = _listeningPort.value
                if (p != null && p > 0) return p
                runCatching { existing.stop(500) }
                serverInstance = null
            }
        }

        val sslContext = identityProvider.createServerSslContext()
        val sslParams = SSLParameters().apply {
            needClientAuth = true
            protocols = availableTlsProtocols(sslContext)
        }
        val startedDeferred = CompletableDeferred<Int>()
        val server = InternalWssServer(
            address = InetSocketAddress(bindPort),
            startedDeferred = startedDeferred,
        ).apply {
            isReuseAddr = true
            connectionLostTimeout = 0
            setWebSocketFactory(SSLParametersWebSocketServerFactory(sslContext, sslParams))
        }

        synchronized(lock) {
            serverInstance = server
        }
        server.start()

        val actualPort = startedDeferred.await()
        _listeningPort.value = actualPort
        return actualPort
    }

    fun stop() {
        haltFileTransfer("Receiver availability stopped", notifyPeer = false)
        haltScreenStream(reason = "Receiver availability stopped", notifyPeer = false)
        haltRemoteControl(reason = "Receiver availability stopped", notifyPeer = false, resetSession = true)
        heartbeatJob?.cancel()
        heartbeatJob = null
        val active = synchronized(lock) {
            val conn = activeSessionConn
            activeSessionConn = null
            conn
        }
        if (active != null && active.isOpen) {
            sendSafely(active, ControlMessage.Disconnect("Receiver availability stopped"))
            runCatching { active.close(1000, "Receiver stopped") }
        }
        contexts.keys.toList().forEach { ws ->
            if (ws.isOpen) runCatching { ws.close(1000, "Receiver stopped") }
        }
        contexts.clear()
        val srv = synchronized(lock) {
            val s = serverInstance
            serverInstance = null
            s
        }
        if (srv != null) {
            runCatching { srv.stop(500) }
        }
        _listeningPort.value = null
        _connectedPeerFingerprint.value = null
        _pendingApproval.value = null
        pairingCoordinator.cancelPairingSession()
        if (sessionStateMachine.state.value.phase != SessionPhase.IDLE &&
            sessionStateMachine.state.value.phase != SessionPhase.DISCONNECTED
        ) {
            sessionStateMachine.disconnect("Receiver stopped")
        }
    }

    fun approveIncomingPairing(pairingId: String) {
        val approved = pairingCoordinator.approvePending(pairingId)
        val conn = contexts.entries.firstOrNull { it.value.pendingPairingId == pairingId }?.key
        _pendingApproval.value = null

        if (approved == null || conn == null || !conn.isOpen) {
            onEventNotice("Pairing request expired or controller disconnected before approval.")
            if (sessionStateMachine.state.value.phase == SessionPhase.AWAITING_APPROVAL ||
                sessionStateMachine.state.value.phase == SessionPhase.PAIRING
            ) {
                sessionStateMachine.fail("Pairing request expired before approval.")
            }
            return
        }

        val ctx = contexts[conn] ?: return
        val now = System.currentTimeMillis()
        val sessionId = CryptoPrimitives.randomBase64Url(16)
        val record = TrustedPeerRecord(
            fingerprintSha256 = approved.controllerFingerprintHex,
            displayName = approved.controllerDisplayName,
            role = "CONTROLLER",
            lastKnownHost = conn.remoteSocketAddress?.address?.hostAddress.orEmpty(),
            lastKnownPort = conn.remoteSocketAddress?.port ?: 0,
            pairedAtEpochMs = now,
            lastConnectedAtEpochMs = now,
            revoked = false,
        )
        trustedPeerStore.upsertTrustedPeer(record)
        onPeerStoreChanged()

        synchronized(lock) {
            activeSessionConn = conn
            ctx.authenticatedSessionId = sessionId
            ctx.pendingPairingId = null
            ctx.controllerDisplayName = approved.controllerDisplayName
            ctx.lastActivityMs = now
        }
        resetRemoteControlForNewSession()

        transitionToConnectingAndAuthenticate(
            sessionId = sessionId,
            peerName = approved.controllerDisplayName,
            peerFp = approved.controllerFingerprintHex,
        )

        val localName = ControlProtocol.sanitizeText(displayNameProvider(), ControlProtocolConstants.MAX_NAME_LENGTH)
            .ifBlank { "TouchBridge Receiver" }
        sendSafely(
            conn,
            ControlMessage.PairResult(
                pairingId = pairingId,
                approved = true,
                sessionId = sessionId,
                deviceName = localName,
            ),
        )
        sendSafely(
            conn,
            ControlMessage.CapabilityNegotiation(
                deviceName = localName,
                role = "RECEIVER",
                supportsRemoteControl = supportsRemoteControl,
                supportsScreenStream = supportsScreenStream,
                supportsFileTransfer = supportsFileTransfer,
            ),
        )
        pushRemoteControlState(conn, reason = "Explicit owner authorization required before remote input.")
        startHeartbeatWatchdog(conn)
    }

    fun rejectIncomingPairing(pairingId: String) {
        val rejected = pairingCoordinator.rejectPending(pairingId)
        val conn = contexts.entries.firstOrNull { it.value.pendingPairingId == pairingId }?.key
        _pendingApproval.value = null

        if (conn != null && conn.isOpen) {
            sendSafely(
                conn,
                ControlMessage.PairResult(
                    pairingId = pairingId,
                    approved = false,
                    reason = "Rejected by receiver user",
                ),
            )
            runCatching { conn.close(1000, "Rejected") }
        }
        if (rejected != null) {
            sessionStateMachine.transitionTo(SessionState.Rejected("Pairing rejected by receiver user"))
            onEventNotice("Rejected pairing from ${rejected.controllerDisplayName}.")
        }
    }

    fun disconnectActiveController(reason: String = "Disconnected by receiver user") {
        haltFileTransfer(reason, notifyPeer = false)
        haltScreenStream(reason = reason, notifyPeer = false)
        haltRemoteControl(reason = reason, notifyPeer = false, resetSession = true)
        heartbeatJob?.cancel()
        heartbeatJob = null
        val conn = synchronized(lock) {
            val c = activeSessionConn
            activeSessionConn = null
            c
        }
        if (conn != null && conn.isOpen) {
            sendSafely(conn, ControlMessage.Disconnect(reason = reason))
            runCatching { conn.close(1000, reason) }
        }
        _connectedPeerFingerprint.value = null
        if (sessionStateMachine.state.value.phase != SessionPhase.IDLE &&
            sessionStateMachine.state.value.phase != SessionPhase.DISCONNECTED
        ) {
            sessionStateMachine.disconnect(reason)
        }
    }

    internal fun simulateAbruptDropForTest() {
        val conn = synchronized(lock) { activeSessionConn } ?: return
        runCatching { conn.closeConnection(1006, "Simulated abrupt network drop") }
    }

    fun revokeTrustedController(fingerprintSha256: String) {
        val norm = fingerprintSha256.trim().lowercase()
        trustedPeerStore.revokePeer(norm)
        onPeerStoreChanged()

        val active = synchronized(lock) { activeSessionConn }
        val activeCtx = if (active != null) contexts[active] else null
        if (active != null && activeCtx?.controllerFingerprintHex == norm) {
            haltFileTransfer("Trust revoked by receiver", notifyPeer = false)
            haltScreenStream(reason = "Trust revoked by receiver", notifyPeer = false)
            haltRemoteControl(reason = "Trust revoked by receiver", notifyPeer = false, resetSession = true)
            heartbeatJob?.cancel()
            heartbeatJob = null
            synchronized(lock) { activeSessionConn = null }
            _connectedPeerFingerprint.value = null
            if (active.isOpen) {
                sendSafely(active, ControlMessage.Disconnect(reason = "Trust revoked by receiver", revoked = true))
                runCatching { active.close(1008, "Revoked") }
            }
            if (sessionStateMachine.state.value.phase != SessionPhase.IDLE &&
                sessionStateMachine.state.value.phase != SessionPhase.DISCONNECTED
            ) {
                sessionStateMachine.disconnect("Controller trust revoked")
            }
        }
        onEventNotice("Revoked controller trust (${CryptoPrimitives.formatShortFingerprint(norm)}).")
    }

    private fun transitionToConnectingAndAuthenticate(
        sessionId: String,
        peerName: String,
        peerFp: String,
    ) {
        val phase = sessionStateMachine.state.value.phase
        if (phase != SessionPhase.CONNECTING && phase != SessionPhase.RECONNECTING) {
            if (phase == SessionPhase.CONNECTED) {
                sessionStateMachine.disconnect("Replacing session")
            }
            if (sessionStateMachine.state.value.phase == SessionPhase.DISCONNECTED ||
                sessionStateMachine.state.value.phase == SessionPhase.ERROR ||
                sessionStateMachine.state.value.phase == SessionPhase.REJECTED
            ) {
                sessionStateMachine.resetToIdle()
            }
            sessionStateMachine.transitionTo(SessionState.Connecting(peerName))
        }
        sessionStateMachine.authenticateAndConnect(
            SessionAuthProof(
                sessionId = sessionId,
                peerDeviceName = peerName,
                authenticated = true,
            )
        )
        _connectedPeerFingerprint.value = peerFp
    }

    private fun startHeartbeatWatchdog(conn: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && conn.isOpen && activeSessionConn === conn) {
                delay(heartbeatIntervalMs)
                val ctx = contexts[conn] ?: break
                val now = System.currentTimeMillis()
                if (now - ctx.lastActivityMs > heartbeatTimeoutMs) {
                    haltFileTransfer("Heartbeat timeout exceeded", notifyPeer = false)
                    haltScreenStream(reason = "Heartbeat timeout exceeded", notifyPeer = false)
                    haltRemoteControl(reason = "Heartbeat timeout exceeded", notifyPeer = false, resetSession = true)
                    sendSafely(
                        conn,
                        ControlMessage.Error(
                            ProtocolErrorCode.HEARTBEAT_TIMEOUT,
                            "Heartbeat timeout exceeded.",
                        ),
                    )
                    synchronized(lock) {
                        if (activeSessionConn === conn) {
                            activeSessionConn = null
                        }
                    }
                    _connectedPeerFingerprint.value = null
                    if (sessionStateMachine.state.value.isConnected) {
                        sessionStateMachine.disconnect("Heartbeat timeout exceeded")
                    }
                    runCatching { conn.close(1001, "Heartbeat timeout") }
                    break
                }
                pingSeq += 1L
                sendSafely(conn, ControlMessage.Ping(seq = pingSeq, sentAtEpochMs = now))
            }
        }
    }

    fun setRemoteControlAuthorized(enabled: Boolean, reason: String? = null): Boolean {
        val conn = synchronized(lock) { activeSessionConn }
        if (!enabled) {
            haltRemoteControl(
                reason = reason ?: "Remote control stopped by receiver owner.",
                notifyPeer = true,
                resetSession = false,
            )
            return false
        }
        if (conn == null || !conn.isOpen || !sessionStateMachine.state.value.isConnected) {
            onEventNotice("Connect an authenticated controller before authorizing remote control.")
            return false
        }
        if (!supportsRemoteControl) {
            onEventNotice("Remote control is disabled in this configuration.")
            return false
        }
        val snap = remoteInputExecutor.snapshot()
        inputCoordinator.updateRuntimeReadiness(
            accessibilityReady = snap.accessibilityReady,
            screenInteractive = snap.screenInteractive,
        )
        if (!snap.accessibilityReady) {
            _remoteControlAuthorized.value = false
            pushRemoteControlState(conn, "Enable TouchBridge Accessibility Service before authorizing remote control.")
            onEventNotice("Enable TouchBridge Accessibility Service in Permissions first.")
            return false
        }
        if (!snap.screenInteractive) {
            _remoteControlAuthorized.value = false
            pushRemoteControlState(conn, "Unlock the receiver screen before authorizing remote control.")
            onEventNotice("Receiver screen must be unlocked to authorize remote control.")
            return false
        }
        inputCoordinator.setAuthorization(true)
        _remoteControlAuthorized.value = true
        val ctx = contexts[conn]
        remoteInputExecutor.setRemoteSessionActive(true, ctx?.controllerDisplayName)
        startInputConsumerLoop()
        val msg = reason ?: "Remote control authorized by receiver owner."
        pushRemoteControlState(conn, msg)
        onEventNotice(msg)
        return true
    }

    fun notifyRuntimeEnvironmentChanged() {
        val snap = remoteInputExecutor.snapshot()
        val autoRevoked = inputCoordinator.updateRuntimeReadiness(
            accessibilityReady = snap.accessibilityReady,
            screenInteractive = snap.screenInteractive,
        )
        val conn = synchronized(lock) { activeSessionConn }
        if (!snap.screenInteractive && _screenStreamActive.value) {
            haltScreenStream(reason = "Screen streaming stopped: Receiver screen locked.", notifyPeer = true)
            onEventNotice("Screen streaming stopped: Receiver screen locked.")
        }
        if (autoRevoked) {
            val why = if (!snap.accessibilityReady) {
                "Remote control stopped: Accessibility Service disabled."
            } else {
                "Remote control stopped: Receiver screen locked."
            }
            haltRemoteControl(reason = why, notifyPeer = true, resetSession = false)
            onEventNotice(why)
        } else if (conn != null && conn.isOpen && sessionStateMachine.state.value.isConnected) {
            pushRemoteControlState(conn, null)
        }
    }

    private fun resetRemoteControlForNewSession() {
        inputConsumerJob?.cancel()
        inputConsumerJob = null
        inputCoordinator.resetForNewSession()
        peerSupportsRemoteControl = false
        peerSupportsScreenStream = false
        peerSupportsFileTransfer = false
        _peerRemoteControlSupported.value = false
        _streamRequestPending.value = false
        _remoteControlAuthorized.value = false
        _lastRemoteActionLabel.value = null
        remoteInputExecutor.setRemoteSessionActive(false, null)
    }

    fun openScreenStreamChannel(
        widthPx: Int,
        heightPx: Int,
        rotationDeg: Int,
        qualityPreset: StreamQualityPreset,
        requestKeyframe: () -> Unit,
    ): Pair<Int, String>? {
        val conn = synchronized(lock) { activeSessionConn } ?: return null
        val fp = _connectedPeerFingerprint.value ?: return null
        if (!conn.isOpen || !supportsScreenStream) return null

        val spec = qualityPreset.toStreamSpec()
        val token = CryptoPrimitives.randomBase64Url(24)
        val port = mediaServer.start(
            expectedControllerFingerprintHex = fp,
            streamToken = token,
            requestKeyframe = requestKeyframe,
        )
        activeMediaPort = port
        activeStreamToken = token
        activeStreamQuality = qualityPreset
        activeStreamWidth = widthPx
        activeStreamHeight = heightPx
        activeStreamRotation = rotationDeg
        _streamRequestPending.value = false
        _screenStreamActive.value = true

        sendSafely(
            conn,
            ControlMessage.StreamState(
                active = true,
                consentPending = false,
                mediaPort = port,
                streamToken = token,
                widthPx = widthPx,
                heightPx = heightPx,
                rotationDeg = rotationDeg,
                fpsLimit = spec.fpsLimit,
                bitrateBps = spec.bitrateBps,
                qualityPreset = qualityPreset,
                reason = "Live screen sharing started on receiver.",
            ),
        )
        return port to token
    }

    fun updateScreenStreamMetadata(
        widthPx: Int,
        heightPx: Int,
        rotationDeg: Int,
        qualityPreset: StreamQualityPreset,
    ) {
        if (!_screenStreamActive.value || activeMediaPort <= 0 || activeStreamToken.isNullOrBlank()) return
        val conn = synchronized(lock) { activeSessionConn } ?: return
        val spec = qualityPreset.toStreamSpec()
        activeStreamQuality = qualityPreset
        activeStreamWidth = widthPx
        activeStreamHeight = heightPx
        activeStreamRotation = rotationDeg
        sendSafely(
            conn,
            ControlMessage.StreamState(
                active = true,
                consentPending = false,
                mediaPort = activeMediaPort,
                streamToken = activeStreamToken,
                widthPx = widthPx,
                heightPx = heightPx,
                rotationDeg = rotationDeg,
                fpsLimit = spec.fpsLimit,
                bitrateBps = spec.bitrateBps,
                qualityPreset = qualityPreset,
            ),
        )
    }

    fun offerEncodedVideoFrame(packet: MediaFramePacket) {
        if (_screenStreamActive.value) {
            mediaServer.offerFrame(packet)
        }
    }

    fun rejectPendingStreamRequest(reason: String = "Receiver owner declined screen share request.") {
        _streamRequestPending.value = false
        val conn = synchronized(lock) { activeSessionConn } ?: return
        if (conn.isOpen) {
            sendSafely(
                conn,
                ControlMessage.StreamState(
                    active = _screenStreamActive.value,
                    consentPending = false,
                    mediaPort = if (_screenStreamActive.value) activeMediaPort else 0,
                    streamToken = if (_screenStreamActive.value) activeStreamToken else null,
                    widthPx = activeStreamWidth,
                    heightPx = activeStreamHeight,
                    rotationDeg = activeStreamRotation,
                    qualityPreset = activeStreamQuality,
                    reason = reason,
                ),
            )
        }
    }

    fun haltScreenStream(reason: String = "Screen streaming stopped.", notifyPeer: Boolean = true) {
        mediaServer.stop()
        activeMediaPort = 0
        activeStreamToken = null
        activeStreamWidth = 0
        activeStreamHeight = 0
        _screenStreamActive.value = false
        _streamRequestPending.value = false
        if (notifyPeer) {
            val conn = synchronized(lock) { activeSessionConn }
            if (conn != null && conn.isOpen) {
                sendSafely(
                    conn,
                    ControlMessage.StreamState(
                        active = false,
                        consentPending = false,
                        qualityPreset = activeStreamQuality,
                        reason = reason,
                    ),
                )
            }
        }
    }

    fun sendFileToController(file: SelectedLocalFile): String? {
        val conn = synchronized(lock) { activeSessionConn } ?: return null
        val fp = _connectedPeerFingerprint.value ?: return null
        if (!conn.isOpen || !supportsFileTransfer || !peerSupportsFileTransfer) {
            onEventNotice("Connected controller does not support file transfer.")
            return null
        }
        fileServer.stop()
        val transferId = "xfer-${CryptoPrimitives.randomBase64Url(12)}"
        val fileToken = CryptoPrimitives.randomBase64Url(24)

        _activeFileTransfer.value = AndroidFileTransferRecord(
            transferId = transferId,
            fileName = file.fileName,
            sizeBytes = file.sizeBytes,
            sha256Hex = file.sha256Hex,
            direction = FileTransferDirection.PULL,
            isOutgoing = true,
            state = FileTransferControlState.PENDING,
            statusReason = "Waiting for controller to accept ${file.fileName}...",
        )

        val port = fileServer.startServePull(
            expectedPeerFingerprintHex = fp,
            fileToken = fileToken,
            sizeBytes = file.sizeBytes,
            openInput = { onOpenPullInput(transferId) },
            onProgress = { bytes ->
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.TRANSFERRING,
                    bytesTransferred = bytes,
                    statusReason = "Sending ${file.fileName}...",
                )
            },
            onSuccess = { bytes ->
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.COMPLETED,
                    bytesTransferred = bytes,
                    sha256Verified = true,
                    statusReason = "Sent & verified ${file.fileName}.",
                )
            },
            onFailure = { err ->
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.FAILED,
                    statusReason = err,
                )
                onEventNotice("File send failed: $err")
            },
        )

        sendSafely(
            conn,
            ControlMessage.FileOffer(
                transferId = transferId,
                fileName = file.fileName,
                sizeBytes = file.sizeBytes,
                sha256Hex = file.sha256Hex,
                direction = FileTransferDirection.PULL,
                filePort = port,
                fileToken = fileToken,
            ),
        )
        return transferId
    }

    fun respondToIncomingFileOffer(transferId: String, accept: Boolean) {
        val cur = _activeFileTransfer.value ?: return
        if (cur.transferId != transferId || !cur.awaitingConsent) return
        val conn = synchronized(lock) { activeSessionConn } ?: return
        val fp = _connectedPeerFingerprint.value ?: return
        if (!conn.isOpen) return

        if (!accept) {
            fileServer.stop()
            _activeFileTransfer.value = cur.copy(
                state = FileTransferControlState.CANCELLED,
                awaitingConsent = false,
                statusReason = "Declined by receiver owner.",
            )
            sendSafely(
                conn,
                ControlMessage.FileResponse(
                    transferId = transferId,
                    accepted = false,
                    reason = "Declined by receiver owner.",
                ),
            )
            return
        }

        val token = CryptoPrimitives.randomBase64Url(24)
        val cacheDir = fileCacheDir ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        val tempFile = File(cacheDir, "tb_rx_$transferId.part")
        _activeFileTransfer.value = cur.copy(
            state = FileTransferControlState.TRANSFERRING,
            awaitingConsent = false,
            statusReason = "Receiving ${cur.fileName}...",
        )

        val port = fileServer.startReceivePush(
            expectedPeerFingerprintHex = fp,
            fileToken = token,
            expectedSizeBytes = cur.sizeBytes,
            expectedSha256Hex = cur.sha256Hex,
            tempOutputFile = tempFile,
            onProgress = { bytes ->
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.TRANSFERRING,
                    bytesTransferred = bytes,
                )
            },
            onSuccess = { bytes ->
                val savedLabel = try {
                    onPersistReceivedFile(tempFile, cur.fileName)
                } finally {
                    runCatching { tempFile.delete() }
                }
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.COMPLETED,
                    bytesTransferred = bytes,
                    sha256Verified = true,
                    savedLocationLabel = savedLabel,
                    statusReason = "Saved to $savedLabel (SHA-256 verified).",
                )
                sendSafely(
                    conn,
                    ControlMessage.FileStatus(
                        transferId = transferId,
                        state = FileTransferControlState.COMPLETED,
                        bytesTransferred = bytes,
                        sha256Verified = true,
                        reason = "Saved & SHA-256 verified on receiver.",
                    ),
                )
                onEventNotice("Received ${cur.fileName} ($savedLabel).")
            },
            onFailure = { err ->
                runCatching { tempFile.delete() }
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.FAILED,
                    statusReason = err,
                )
                sendSafely(
                    conn,
                    ControlMessage.FileStatus(
                        transferId = transferId,
                        state = FileTransferControlState.FAILED,
                        reason = err,
                    ),
                )
                onEventNotice("File receive failed: $err")
            },
        )

        sendSafely(
            conn,
            ControlMessage.FileResponse(
                transferId = transferId,
                accepted = true,
                filePort = port,
                fileToken = token,
            ),
        )
    }

    fun haltFileTransfer(reason: String = "File transfer cancelled.", notifyPeer: Boolean = true) {
        val cur = _activeFileTransfer.value
        fileServer.stop()
        if (cur != null && cur.state in setOf(FileTransferControlState.PENDING, FileTransferControlState.TRANSFERRING)) {
            _activeFileTransfer.value = cur.copy(
                state = FileTransferControlState.CANCELLED,
                awaitingConsent = false,
                statusReason = reason,
            )
            if (notifyPeer) {
                val conn = synchronized(lock) { activeSessionConn }
                if (conn != null && conn.isOpen) {
                    sendSafely(
                        conn,
                        ControlMessage.FileStatus(
                            transferId = cur.transferId,
                            state = FileTransferControlState.CANCELLED,
                            bytesTransferred = cur.bytesTransferred,
                            reason = reason,
                        ),
                    )
                }
            }
        } else if (!notifyPeer) {
            _activeFileTransfer.value = null
        }
    }

    private fun haltRemoteControl(reason: String, notifyPeer: Boolean, resetSession: Boolean) {
        inputConsumerJob?.cancel()
        inputConsumerJob = null
        if (resetSession) {
            inputCoordinator.resetForNewSession()
            peerSupportsRemoteControl = false
            _peerRemoteControlSupported.value = false
        } else {
            inputCoordinator.setAuthorization(false)
        }
        _remoteControlAuthorized.value = false
        _lastRemoteActionLabel.value = null
        remoteInputExecutor.cancelActiveGestures(reason)
        remoteInputExecutor.setRemoteSessionActive(false, null)
        if (notifyPeer) {
            val conn = synchronized(lock) { activeSessionConn }
            if (conn != null && conn.isOpen) {
                pushRemoteControlState(conn, reason)
            }
        }
    }

    private fun pushRemoteControlState(conn: WebSocket, reason: String?) {
        val snap = remoteInputExecutor.snapshot()
        inputCoordinator.updateRuntimeReadiness(
            accessibilityReady = snap.accessibilityReady,
            screenInteractive = snap.screenInteractive,
        )
        val auth = inputCoordinator.isAuthorized() && snap.accessibilityReady && snap.screenInteractive
        if (!auth && _remoteControlAuthorized.value) {
            _remoteControlAuthorized.value = false
        }
        sendSafely(
            conn,
            ControlMessage.RemoteControlState(
                authorized = auth,
                accessibilityReady = snap.accessibilityReady,
                screenInteractive = snap.screenInteractive,
                cursorVisible = snap.cursorVisible,
                displayWidthPx = snap.widthPx,
                displayHeightPx = snap.heightPx,
                cursorXNorm = snap.cursorXNorm,
                cursorYNorm = snap.cursorYNorm,
                reason = reason,
            ),
        )
    }

    private fun startInputConsumerLoop() {
        if (inputConsumerJob?.isActive == true) return
        inputConsumerJob = scope.launch {
            while (isActive && inputCoordinator.isAuthorized()) {
                val batch = inputCoordinator.drainNext()
                if (batch == null) {
                    inputWakeup.receive()
                    continue
                }
                val conn = synchronized(lock) { activeSessionConn } ?: break
                if (!conn.isOpen || !inputCoordinator.isAuthorized()) break

                val mv = batch.move
                if (mv != null) {
                    val res = remoteInputExecutor.applyRelativeMove(mv.dxNorm, mv.dyNorm, mv.isDragMove)
                    if (!res.executed) {
                        val snap = remoteInputExecutor.snapshot()
                        if (!snap.accessibilityReady || !snap.screenInteractive) {
                            notifyRuntimeEnvironmentChanged()
                            break
                        }
                    }
                    sendSafely(
                        conn,
                        ControlMessage.RemoteInputAck(
                            seq = mv.latestSeq,
                            action = if (mv.isDragMove) "DRAG_MOVE" else "MOVE",
                            executed = res.executed,
                            echoClientTimestampMs = mv.latestClientTimestampMs,
                            serverProcessedAtMs = System.currentTimeMillis(),
                            reason = res.reason,
                        ),
                    )
                }

                batch.discrete?.let { req ->
                    if (!inputCoordinator.isAuthorized()) return@let
                    val res = remoteInputExecutor.executeDiscrete(req)
                    _lastRemoteActionLabel.value = "${req.action.name}: ${if (res.executed) "OK" else (res.reason ?: "Failed")}"
                    if (!res.executed) {
                        val snap = remoteInputExecutor.snapshot()
                        if (!snap.accessibilityReady || !snap.screenInteractive) {
                            notifyRuntimeEnvironmentChanged()
                        }
                    }
                    sendSafely(
                        conn,
                        ControlMessage.RemoteInputAck(
                            seq = req.seq,
                            action = req.action.name,
                            executed = res.executed,
                            echoClientTimestampMs = req.clientTimestampMs,
                            serverProcessedAtMs = System.currentTimeMillis(),
                            reason = res.reason,
                        ),
                    )
                }
            }
        }
    }

    private fun sendSafely(conn: WebSocket, message: ControlMessage) {
        if (!conn.isOpen) return
        runCatching {
            conn.send(ControlProtocol.encode(message))
        }
    }

    private fun availableTlsProtocols(sslContext: javax.net.ssl.SSLContext): Array<String> {
        val supported = sslContext.supportedSSLParameters.protocols?.toSet().orEmpty()
        return listOf("TLSv1.3", "TLSv1.2").filter { it in supported }.toTypedArray()
            .ifEmpty { arrayOf("TLSv1.2") }
    }

    private inner class InternalWssServer(
        address: InetSocketAddress,
        private val startedDeferred: CompletableDeferred<Int>,
    ) : WebSocketServer(
        address,
        listOf(Draft_6455(emptyList(), ControlProtocolConstants.MAX_MESSAGE_BYTES)),
    ) {

        override fun onStart() {
            if (!startedDeferred.isCompleted) {
                startedDeferred.complete(this.port)
            }
        }

        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
            val peerCert = try {
                if (!conn.hasSSLSupport()) null
                else conn.sslSession.peerCertificates.firstOrNull() as? X509Certificate
            } catch (t: Throwable) {
                android.util.Log.w("TouchBridgeWSS", "Failed reading peer cert: ${t.javaClass.simpleName}: ${t.message}")
                null
            }

            if (peerCert == null) {
                android.util.Log.w("TouchBridgeWSS", "Closing WS connection: hasSSL=${conn.hasSSLSupport()} no peerCert")
                runCatching { conn.close(1008, "Mutual TLS client certificate required") }
                return
            }

            if (contexts.size >= MAX_CONCURRENT_CONNECTIONS) {
                runCatching { conn.close(1008, "Too many concurrent connections") }
                return
            }
            val fpHex = CryptoPrimitives.sha256Hex(peerCert.encoded)
            val ctx = PeerSocketContext(controllerFingerprintHex = fpHex)
            contexts[conn] = ctx
            conn.setAttachment(ctx)
            scope.launch {
                delay(UNAUTHENTICATED_IDLE_TIMEOUT_MS)
                val currentCtx = contexts[conn] ?: return@launch
                if (conn.isOpen && currentCtx.authenticatedSessionId == null && currentCtx.pendingPairingId == null) {
                    runCatching { conn.close(1008, "Authentication timeout") }
                }
            }
        }

        override fun onMessage(conn: WebSocket, message: ByteBuffer) {
            if (!contexts.containsKey(conn)) {
                runCatching { conn.close(1008, "Unauthenticated connection") }
                return
            }
            sendSafely(
                conn,
                ControlMessage.Error(
                    ProtocolErrorCode.UNSUPPORTED_MESSAGE_TYPE,
                    "Binary WebSocket frames are not supported.",
                ),
            )
            runCatching { conn.close(1003, "Unsupported binary frame") }
        }

        override fun onMessage(conn: WebSocket, message: String) {
            val ctx = contexts[conn] ?: run {
                runCatching { conn.close(1008, "Unauthenticated connection") }
                return
            }
            ctx.lastActivityMs = System.currentTimeMillis()

            when (val decoded = ControlProtocol.decode(message)) {
                is ControlDecodeResult.Invalid -> {
                    sendSafely(conn, ControlMessage.Error(decoded.errorCode, decoded.reason))
                    if (decoded.errorCode == ProtocolErrorCode.OVERSIZED_MESSAGE) {
                        runCatching { conn.close(1009, decoded.reason) }
                    }
                }
                is ControlDecodeResult.Valid -> handleValidMessage(conn, ctx, decoded.message)
            }
        }

        private fun handleValidMessage(
            conn: WebSocket,
            ctx: PeerSocketContext,
            msg: ControlMessage,
        ) {
            when (msg) {
                is ControlMessage.PairRequest -> {
                    val alreadyConnected = synchronized(lock) { activeSessionConn?.isOpen == true }
                    if (alreadyConnected) {
                        sendSafely(
                            conn,
                            ControlMessage.Error(ProtocolErrorCode.PAIR_BUSY, "Receiver is already in an active session."),
                        )
                        runCatching { conn.close(1008, "Receiver busy") }
                        return
                    }

                    when (val result = pairingCoordinator.verifyIncomingPairRequest(msg, ctx.controllerFingerprintHex)) {
                        is IncomingPairVerificationResult.Rejected -> {
                            sendSafely(conn, ControlMessage.Error(result.code, result.reason))
                            onEventNotice(result.reason)
                            runCatching { conn.close(1008, result.reason) }
                        }
                        is IncomingPairVerificationResult.AwaitingOwnerApproval -> {
                            ctx.pendingPairingId = result.request.pairingId
                            ctx.controllerDisplayName = result.request.controllerDisplayName
                            _pendingApproval.value = result.request

                            val cur = sessionStateMachine.state.value.phase
                            if (cur == SessionPhase.DISCONNECTED || cur == SessionPhase.ERROR || cur == SessionPhase.REJECTED) {
                                sessionStateMachine.resetToIdle()
                            }
                            if (sessionStateMachine.state.value.phase == SessionPhase.IDLE) {
                                sessionStateMachine.transitionTo(SessionState.Pairing)
                            }
                            sessionStateMachine.transitionTo(
                                SessionState.AwaitingApproval(
                                    targetLabel = result.request.controllerDisplayName,
                                    verificationCode = result.request.verificationCode,
                                )
                            )
                            sendSafely(
                                conn,
                                ControlMessage.SessionStatus(
                                    phase = SessionPhase.AWAITING_APPROVAL.name,
                                    detail = "Confirm code ${result.request.verificationCode} on receiver.",
                                ),
                            )
                            // Schedule owner approval timeout cleanup
                            scope.launch {
                                delay(PairingSessionCoordinator.APPROVAL_TIMEOUT_MS + 250L)
                                val stillPending = _pendingApproval.value
                                if (stillPending?.pairingId == result.request.pairingId &&
                                    pairingCoordinator.currentPendingApproval() == null
                                ) {
                                    _pendingApproval.value = null
                                    if (conn.isOpen) {
                                        sendSafely(
                                            conn,
                                            ControlMessage.Error(
                                                ProtocolErrorCode.PAIR_EXPIRED,
                                                "Receiver approval timed out.",
                                            ),
                                        )
                                        runCatching { conn.close(1008, "Approval timeout") }
                                    }
                                    if (sessionStateMachine.state.value.phase == SessionPhase.AWAITING_APPROVAL) {
                                        sessionStateMachine.fail("Pairing approval timed out.")
                                    }
                                }
                            }
                        }
                    }
                }

                is ControlMessage.SessionInit -> {
                    val fp = ctx.controllerFingerprintHex
                    if (trustedPeerStore.isRevoked(fp)) {
                        sendSafely(
                            conn,
                            ControlMessage.Error(
                                ProtocolErrorCode.PEER_REVOKED,
                                "Controller trust was revoked by receiver.",
                            ),
                        )
                        runCatching { conn.close(1008, "Peer revoked") }
                        return
                    }
                    val trusted = trustedPeerStore.findPeer(fp)
                    if (trusted == null || trusted.revoked) {
                        sendSafely(
                            conn,
                            ControlMessage.Error(
                                ProtocolErrorCode.UNTRUSTED_PEER,
                                "Controller is not paired with this receiver.",
                            ),
                        )
                        runCatching { conn.close(1008, "Untrusted peer") }
                        return
                    }

                    val existing = synchronized(lock) { activeSessionConn }
                    if (existing != null && existing !== conn && existing.isOpen) {
                        sendSafely(
                            conn,
                            ControlMessage.Error(
                                ProtocolErrorCode.SESSION_BUSY,
                                "Another controller is currently connected.",
                            ),
                        )
                        runCatching { conn.close(1008, "Session busy") }
                        return
                    }

                    val now = System.currentTimeMillis()
                    val sessionId = CryptoPrimitives.randomBase64Url(16)
                    val peerName = ControlProtocol.sanitizeText(msg.deviceName, 40)
                        .ifBlank { trusted.displayName }

                    synchronized(lock) {
                        activeSessionConn = conn
                        ctx.authenticatedSessionId = sessionId
                        ctx.controllerDisplayName = peerName
                        ctx.lastActivityMs = now
                    }
                    resetRemoteControlForNewSession()
                    trustedPeerStore.updateEndpoint(
                        fingerprintSha256 = fp,
                        host = conn.remoteSocketAddress?.address?.hostAddress.orEmpty(),
                        port = conn.remoteSocketAddress?.port ?: 0,
                        connectedAtEpochMs = now,
                    )
                    onPeerStoreChanged()

                    transitionToConnectingAndAuthenticate(sessionId, peerName, fp)

                    val localName = ControlProtocol.sanitizeText(displayNameProvider(), 40)
                        .ifBlank { "TouchBridge Receiver" }
                    sendSafely(
                        conn,
                        ControlMessage.SessionAck(
                            accepted = true,
                            sessionId = sessionId,
                            deviceName = localName,
                            role = "RECEIVER",
                        ),
                    )
                    sendSafely(
                        conn,
                        ControlMessage.CapabilityNegotiation(
                            deviceName = localName,
                            role = "RECEIVER",
                            supportsRemoteControl = supportsRemoteControl,
                            supportsScreenStream = supportsScreenStream,
                            supportsFileTransfer = supportsFileTransfer,
                        ),
                    )
                    pushRemoteControlState(conn, "Explicit owner authorization required after connect.")
                    sendSafely(
                        conn,
                        ControlMessage.StreamState(
                            active = false,
                            consentPending = false,
                            reason = "MediaProjection consent on receiver required to view screen.",
                        ),
                    )
                    startHeartbeatWatchdog(conn)
                }

                is ControlMessage.CapabilityNegotiation -> {
                    if (ctx.authenticatedSessionId == null || activeSessionConn !== conn) {
                        sendSafely(conn, ControlMessage.Error(ProtocolErrorCode.UNTRUSTED_PEER, "Session not initialized."))
                        runCatching { conn.close(1008, "Unauthenticated capability negotiation") }
                        return
                    }
                    peerSupportsRemoteControl = msg.supportsRemoteControl
                    peerSupportsScreenStream = msg.supportsScreenStream
                    peerSupportsFileTransfer = msg.supportsFileTransfer
                    _peerRemoteControlSupported.value = msg.supportsRemoteControl
                }

                is ControlMessage.FileOffer -> {
                    if (ctx.authenticatedSessionId == null || activeSessionConn !== conn) {
                        sendSafely(conn, ControlMessage.Error(ProtocolErrorCode.UNTRUSTED_PEER, "Session not initialized."))
                        runCatching { conn.close(1008, "Unauthenticated file offer") }
                        return
                    }
                    if (!supportsFileTransfer || !peerSupportsFileTransfer || msg.direction != FileTransferDirection.PUSH) {
                        sendSafely(
                            conn,
                            ControlMessage.FileResponse(
                                transferId = msg.transferId,
                                accepted = false,
                                reason = "Receiver does not accept incoming file offer.",
                            ),
                        )
                        return
                    }
                    fileServer.stop()
                    _activeFileTransfer.value = AndroidFileTransferRecord(
                        transferId = msg.transferId,
                        fileName = msg.fileName,
                        sizeBytes = msg.sizeBytes,
                        sha256Hex = msg.sha256Hex,
                        direction = msg.direction,
                        isOutgoing = false,
                        state = FileTransferControlState.PENDING,
                        awaitingConsent = true,
                        statusReason = "Incoming file from controller (${msg.fileName}). Tap Accept to save.",
                    )
                    onEventNotice("Incoming file: ${msg.fileName}. Accept or decline on Receiver Home.")
                }

                is ControlMessage.FileStatus -> {
                    val cur = _activeFileTransfer.value
                    if (cur != null && cur.transferId == msg.transferId) {
                        if (msg.state == FileTransferControlState.CANCELLED || msg.state == FileTransferControlState.FAILED) {
                            fileServer.stop()
                        }
                        _activeFileTransfer.value = cur.copy(
                            state = msg.state,
                            bytesTransferred = if (msg.bytesTransferred > 0L) msg.bytesTransferred else cur.bytesTransferred,
                            sha256Verified = cur.sha256Verified || msg.sha256Verified,
                            awaitingConsent = false,
                            statusReason = msg.reason ?: cur.statusReason,
                        )
                    }
                }

                is ControlMessage.StreamControl -> {
                    if (ctx.authenticatedSessionId == null || activeSessionConn !== conn) {
                        sendSafely(conn, ControlMessage.Error(ProtocolErrorCode.UNTRUSTED_PEER, "Session not initialized."))
                        runCatching { conn.close(1008, "Unauthenticated stream control") }
                        return
                    }
                    if (!supportsScreenStream || !peerSupportsScreenStream) {
                        sendSafely(
                            conn,
                            ControlMessage.Error(
                                ProtocolErrorCode.STREAM_NOT_AUTHORIZED,
                                "Screen streaming is not enabled on this receiver.",
                            ),
                        )
                        return
                    }
                    when (msg.action) {
                        StreamControlAction.START -> {
                            msg.qualityPreset?.let { _requestedStreamQuality.value = it }
                            if (!_screenStreamActive.value) {
                                _streamRequestPending.value = true
                                sendSafely(
                                    conn,
                                    ControlMessage.StreamState(
                                        active = false,
                                        consentPending = true,
                                        qualityPreset = _requestedStreamQuality.value,
                                        reason = "Waiting for receiver owner MediaProjection consent.",
                                    ),
                                )
                                onEventNotice("Controller requested live screen view. Tap Share Screen to allow.")
                            }
                            onStreamControlRequest(StreamControlAction.START, msg.qualityPreset)
                        }
                        StreamControlAction.STOP -> {
                            haltScreenStream(reason = "Controller stopped live stream.", notifyPeer = true)
                            onStreamControlRequest(StreamControlAction.STOP, null)
                        }
                        StreamControlAction.REQUEST_KEYFRAME -> {
                            onStreamControlRequest(StreamControlAction.REQUEST_KEYFRAME, null)
                        }
                        StreamControlAction.SET_QUALITY -> {
                            val nextPreset = msg.qualityPreset ?: StreamQualityPreset.BALANCED_720P
                            _requestedStreamQuality.value = nextPreset
                            onStreamControlRequest(StreamControlAction.SET_QUALITY, nextPreset)
                        }
                    }
                }

                is ControlMessage.RemoteInputRequest -> {
                    if (ctx.authenticatedSessionId == null || activeSessionConn !== conn) {
                        sendSafely(conn, ControlMessage.Error(ProtocolErrorCode.UNTRUSTED_PEER, "Session not initialized."))
                        runCatching { conn.close(1008, "Unauthenticated remote input") }
                        return
                    }
                    if (!supportsRemoteControl || !peerSupportsRemoteControl) {
                        sendSafely(
                            conn,
                            ControlMessage.Error(
                                ProtocolErrorCode.REMOTE_CONTROL_NOT_AUTHORIZED,
                                "Remote control capability was not negotiated for this session.",
                            ),
                        )
                        return
                    }
                    val snap = remoteInputExecutor.snapshot()
                    val autoRevoked = inputCoordinator.updateRuntimeReadiness(
                        accessibilityReady = snap.accessibilityReady,
                        screenInteractive = snap.screenInteractive,
                    )
                    if (autoRevoked) {
                        haltRemoteControl("Receiver readiness lost", notifyPeer = true, resetSession = false)
                    }

                    when (val outcome = inputCoordinator.submit(msg)) {
                        is InputSubmitOutcome.Rejected -> {
                            sendSafely(
                                conn,
                                ControlMessage.RemoteInputAck(
                                    seq = msg.seq,
                                    action = msg.action.name,
                                    executed = false,
                                    echoClientTimestampMs = msg.clientTimestampMs,
                                    serverProcessedAtMs = System.currentTimeMillis(),
                                    reason = outcome.reason,
                                ),
                            )
                            sendSafely(conn, ControlMessage.Error(outcome.code, outcome.reason))
                            if (!inputCoordinator.isAuthorized()) {
                                pushRemoteControlState(conn, outcome.reason)
                            }
                        }
                        is InputSubmitOutcome.CancelledAll -> {
                            remoteInputExecutor.cancelActiveGestures("Cancelled by controller")
                            _lastRemoteActionLabel.value = "CANCEL (cleared ${outcome.clearedDiscreteCount})"
                            sendSafely(
                                conn,
                                ControlMessage.RemoteInputAck(
                                    seq = msg.seq,
                                    action = RemoteInputAction.CANCEL.name,
                                    executed = true,
                                    echoClientTimestampMs = msg.clientTimestampMs,
                                    serverProcessedAtMs = System.currentTimeMillis(),
                                    reason = "Cleared ${outcome.clearedDiscreteCount} queued actions",
                                ),
                            )
                        }
                        is InputSubmitOutcome.EnqueuedMove,
                        is InputSubmitOutcome.EnqueuedDiscrete,
                        -> {
                            inputWakeup.trySend(Unit)
                        }
                    }
                }

                is ControlMessage.Ping -> {
                    if (ctx.authenticatedSessionId == null) {
                        sendSafely(conn, ControlMessage.Error(ProtocolErrorCode.UNTRUSTED_PEER, "Session not initialized."))
                        return
                    }
                    sendSafely(
                        conn,
                        ControlMessage.Pong(
                            seq = msg.seq,
                            echoSentAtEpochMs = msg.sentAtEpochMs,
                            respondedAtEpochMs = System.currentTimeMillis(),
                        ),
                    )
                }

                is ControlMessage.Pong -> {
                    if (ctx.authenticatedSessionId == null) {
                        runCatching { conn.close(1008, "Session not initialized") }
                        return
                    }
                    // Activity timestamp already updated.
                }

                is ControlMessage.SessionStatus -> {
                    if (ctx.authenticatedSessionId == null) {
                        sendSafely(conn, ControlMessage.Error(ProtocolErrorCode.UNTRUSTED_PEER, "Session not initialized."))
                        runCatching { conn.close(1008, "Unauthenticated status update") }
                        return
                    }
                    // Informational status from authenticated peer.
                }

                is ControlMessage.Disconnect -> {
                    if (activeSessionConn === conn) {
                        haltFileTransfer(msg.reason, notifyPeer = false)
                        haltScreenStream(reason = msg.reason, notifyPeer = false)
                        haltRemoteControl(reason = msg.reason, notifyPeer = false, resetSession = true)
                        heartbeatJob?.cancel()
                        heartbeatJob = null
                        synchronized(lock) { activeSessionConn = null }
                        _connectedPeerFingerprint.value = null
                        if (sessionStateMachine.state.value.phase != SessionPhase.IDLE &&
                            sessionStateMachine.state.value.phase != SessionPhase.DISCONNECTED
                        ) {
                            sessionStateMachine.disconnect(msg.reason)
                        }
                    }
                    runCatching { conn.close(1000, msg.reason) }
                }

                is ControlMessage.PairResult,
                is ControlMessage.SessionAck,
                is ControlMessage.RemoteControlState,
                is ControlMessage.RemoteInputAck,
                is ControlMessage.StreamState,
                is ControlMessage.FileResponse,
                is ControlMessage.Error,
                -> {
                    // Unexpected client-originated server response; ignore or log safely without credentials.
                }
            }
        }

        override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
            val ctx = contexts.remove(conn)
            if (ctx?.pendingPairingId != null && _pendingApproval.value?.pairingId == ctx.pendingPairingId) {
                pairingCoordinator.rejectPending(ctx.pendingPairingId!!)
                _pendingApproval.value = null
                if (sessionStateMachine.state.value.phase == SessionPhase.AWAITING_APPROVAL ||
                    sessionStateMachine.state.value.phase == SessionPhase.PAIRING
                ) {
                    sessionStateMachine.disconnect("Controller closed pairing connection")
                }
            }
            if (activeSessionConn === conn) {
                haltFileTransfer(reason.ifBlank { "Controller disconnected" }, notifyPeer = false)
                haltScreenStream(reason = reason.ifBlank { "Controller disconnected" }, notifyPeer = false)
                haltRemoteControl(reason = reason.ifBlank { "Controller disconnected" }, notifyPeer = false, resetSession = true)
                heartbeatJob?.cancel()
                heartbeatJob = null
                synchronized(lock) { activeSessionConn = null }
                _connectedPeerFingerprint.value = null
                if (sessionStateMachine.state.value.isConnected) {
                    sessionStateMachine.disconnect(reason.ifBlank { "Controller disconnected" })
                }
            }
        }

        override fun onError(conn: WebSocket?, ex: Exception) {
            android.util.Log.w("TouchBridgeWSS", "Server error: ${ex.javaClass.simpleName}: ${ex.message}")
            if (conn == null && !startedDeferred.isCompleted) {
                startedDeferred.completeExceptionally(ex)
            }
        }
    }

    companion object {
        const val MAX_CONCURRENT_CONNECTIONS = 4
        const val UNAUTHENTICATED_IDLE_TIMEOUT_MS = 15_000L
    }
}
