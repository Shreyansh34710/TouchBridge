package com.touchbridge.app.core.connectivity

import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.security.CryptoPrimitives
import com.touchbridge.app.core.security.DeviceIdentityProvider
import com.touchbridge.app.core.security.ParsedPairingUri
import com.touchbridge.app.core.security.TrustedPeerRecord
import com.touchbridge.app.core.security.TrustedPeerStore
import com.touchbridge.app.core.session.SessionAuthProof
import com.touchbridge.app.core.session.SessionPhase
import com.touchbridge.app.core.session.SessionState
import com.touchbridge.app.core.session.SessionStateMachine
import com.touchbridge.app.core.streaming.AndroidFileTransferRecord
import com.touchbridge.app.core.streaming.MediaFramePacket
import com.touchbridge.app.core.streaming.PinnedTlsFileClient
import com.touchbridge.app.core.streaming.PinnedTlsMediaClient
import com.touchbridge.app.core.streaming.ScreenStreamClientState
import com.touchbridge.app.core.streaming.SelectedLocalFile
import com.touchbridge.app.core.streaming.StreamControlAction
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class ActiveControllerSessionInfo(
    val peerFingerprintSha256: String,
    val peerDisplayName: String,
    val host: String,
    val port: Int,
    val sessionId: String,
    val remoteCapabilities: ControlMessage.CapabilityNegotiation? = null,
)

data class RemoteControlClientState(
    val receiverSupportsRemoteControl: Boolean = false,
    val authorized: Boolean = false,
    val accessibilityReady: Boolean = false,
    val screenInteractive: Boolean = true,
    val cursorVisible: Boolean = false,
    val displayWidthPx: Int = 0,
    val displayHeightPx: Int = 0,
    val cursorXNorm: Float = 0.5f,
    val cursorYNorm: Float = 0.5f,
    val lastCommandRttMs: Long? = null,
    val sentCommandCount: Long = 0L,
    val statusReason: String? = null,
)

/**
 * TLS WebSocket client for the TouchBridge Controller.
 * Enforces exact receiver SHA-256 certificate pinning, channel-bound QR pairing,
 * heartbeat watchdogs, bounded exponential backoff reconnection, and revocation handling.
 */
class ControllerSessionClient(
    private val identityProvider: DeviceIdentityProvider,
    private val trustedPeerStore: TrustedPeerStore,
    private val sessionStateMachine: SessionStateMachine,
    private val displayNameProvider: () -> String,
    private val onPeerStoreChanged: () -> Unit = {},
    private val onNotice: (String) -> Unit = {},
    private val supportsRemoteControl: Boolean = true,
    private val supportsScreenStream: Boolean = true,
    private val supportsFileTransfer: Boolean = true,
    private val fileCacheDir: File? = null,
    private val onPersistReceivedFile: (File, String) -> String = { f, _ -> f.absolutePath },
    private val onOpenPushInput: (String) -> InputStream? = { null },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val heartbeatIntervalMs: Long = ControlProtocolConstants.DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val heartbeatTimeoutMs: Long = ControlProtocolConstants.DEFAULT_HEARTBEAT_TIMEOUT_MS,
) {
    private val lock = Any()
    private var currentSocket: WebSocket? = null
    private var currentOkClient: OkHttpClient? = null
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private var pingSeq: Long = 0L
    private val inputSeq = AtomicLong(0L)
    private val mediaClient = PinnedTlsMediaClient(identityProvider, scope)
    private val fileClient = PinnedTlsFileClient(identityProvider, scope)
    @Volatile private var activeMediaEndpointKey: String = ""
    @Volatile private var pendingOutgoingPullOffer: ControlMessage.FileOffer? = null
    @Volatile private var activeFilePeerFp: String = ""

    @Volatile private var userCancelledOrDisconnected = false
    @Volatile private var lastActivityMs = 0L
    @Volatile private var activeTargetHost: String = ""
    @Volatile private var activeTargetPort: Int = 0
    @Volatile private var activeTargetFpHex: String = ""
    @Volatile private var activeTargetName: String = ""
    @Volatile private var activeModeIsPairing = false

    private val _activeSessionInfo = MutableStateFlow<ActiveControllerSessionInfo?>(null)
    val activeSessionInfo: StateFlow<ActiveControllerSessionInfo?> = _activeSessionInfo.asStateFlow()

    private val _verificationCode = MutableStateFlow<String?>(null)
    val verificationCode: StateFlow<String?> = _verificationCode.asStateFlow()

    private val _remoteControlState = MutableStateFlow(RemoteControlClientState())
    val remoteControlState: StateFlow<RemoteControlClientState> = _remoteControlState.asStateFlow()

    private val _screenStreamState = MutableStateFlow(ScreenStreamClientState())
    val screenStreamState: StateFlow<ScreenStreamClientState> = _screenStreamState.asStateFlow()

    private val _activeFileTransfer = MutableStateFlow<AndroidFileTransferRecord?>(null)
    val activeFileTransfer: StateFlow<AndroidFileTransferRecord?> = _activeFileTransfer.asStateFlow()

    private val _incomingMediaFrames = MutableSharedFlow<MediaFramePacket>(
        extraBufferCapacity = 6,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val incomingMediaFrames: SharedFlow<MediaFramePacket> = _incomingMediaFrames.asSharedFlow()

    fun latestMediaCodecConfig(): MediaFramePacket? = mediaClient.getLatestCodecConfig()

    fun pairWithReceiver(
        payload: ParsedPairingUri,
        hostOverride: String? = null,
        portOverride: Int? = null,
    ) {
        val targetHost = hostOverride?.trim()?.takeIf { it.isNotEmpty() } ?: payload.host
        val targetPort = portOverride?.takeIf { it in 1..65535 } ?: payload.port

        if (System.currentTimeMillis() > payload.expiresAtEpochMs) {
            prepareResetForFreshAttempt()
            sessionStateMachine.fail("Pairing QR code has expired. Generate a new QR on receiver.")
            return
        }

        tearDownTransportOnly()
        userCancelledOrDisconnected = false
        reconnectJob?.cancel()
        reconnectJob = null

        prepareResetForFreshAttempt()
        sessionStateMachine.transitionTo(SessionState.Pairing)

        val localIdentity = identityProvider.getOrCreateIdentity()
        val sasCode = CryptoPrimitives.computeVerificationCode(
            receiverFpHex = payload.receiverFingerprintHex,
            controllerFpHex = localIdentity.fingerprintSha256,
            pairingId = payload.pairingId,
        )
        _verificationCode.value = sasCode

        activeModeIsPairing = true
        activeTargetHost = targetHost
        activeTargetPort = targetPort
        activeTargetFpHex = payload.receiverFingerprintHex
        activeTargetName = payload.receiverDisplayName

        var pairedPeer: TrustedPeerRecord? = null
        openPinnedWebSocket(
            host = targetHost,
            port = targetPort,
            expectedReceiverFpHex = payload.receiverFingerprintHex,
            onConnected = { ws ->
                val clientNonce = CryptoPrimitives.randomBase64Url(16)
                val proof = CryptoPrimitives.computePairingProofB64u(
                    secretBytes = payload.secretBytes,
                    pairingId = payload.pairingId,
                    receiverFpHex = payload.receiverFingerprintHex,
                    controllerFpHex = localIdentity.fingerprintSha256,
                    clientNonceB64u = clientNonce,
                )
                val localName = ControlProtocol.sanitizeText(displayNameProvider(), 40)
                    .ifBlank { "TouchBridge Controller" }
                sendFrame(
                    ws,
                    ControlMessage.PairRequest(
                        pairingId = payload.pairingId,
                        deviceName = localName,
                        role = "CONTROLLER",
                        clientNonce = clientNonce,
                        hmacProof = proof,
                    ),
                )
            },
            onIncoming = { ws, msg ->
                handlePairingInbound(ws, payload, targetHost, targetPort, sasCode, msg) { peerRecord ->
                    pairedPeer = peerRecord
                }
            },
            onClosedOrFailed = { reason, fatalRejected ->
                val activePeer = pairedPeer
                if (activePeer != null) {
                    handleSessionSocketClosed(activePeer, reason, fatalRejected, isReconnectAttempt = false)
                } else if (!userCancelledOrDisconnected &&
                    sessionStateMachine.state.value.phase in setOf(SessionPhase.PAIRING, SessionPhase.AWAITING_APPROVAL, SessionPhase.CONNECTING)
                ) {
                    _verificationCode.value = null
                    sessionStateMachine.fail(reason)
                }
            },
        )
    }

    fun connectToTrustedPeer(
        peer: TrustedPeerRecord,
        hostOverride: String? = null,
        portOverride: Int? = null,
    ) {
        if (peer.revoked || !trustedPeerStore.isTrustedAndActive(peer.fingerprintSha256)) {
            onNotice("Device is not currently trusted. Pair again via QR code.")
            return
        }
        val targetHost = hostOverride?.trim()?.takeIf { it.isNotEmpty() } ?: peer.lastKnownHost
        val targetPort = portOverride?.takeIf { it in 1..65535 } ?: peer.lastKnownPort
        if (targetHost.isBlank() || targetPort !in 1..65535) {
            onNotice("Enter receiver LAN IP and port to connect.")
            return
        }

        tearDownTransportOnly()
        userCancelledOrDisconnected = false
        reconnectJob?.cancel()
        reconnectJob = null
        _verificationCode.value = null

        prepareResetForFreshAttempt()
        sessionStateMachine.transitionTo(SessionState.Connecting(peer.displayName))
        initiateTrustedSocket(peer.copy(lastKnownHost = targetHost, lastKnownPort = targetPort), isReconnectAttempt = false)
    }

    fun disconnect(reason: String = "Disconnected by controller user") {
        userCancelledOrDisconnected = true
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        _verificationCode.value = null
        _activeSessionInfo.value = null

        val ws = synchronized(lock) {
            val s = currentSocket
            currentSocket = null
            s
        }
        if (ws != null) {
            sendFrame(ws, ControlMessage.Disconnect(reason = reason))
            runCatching { ws.close(1000, reason) }
        }
        releaseOkHttp()

        val phase = sessionStateMachine.state.value.phase
        if (phase != SessionPhase.IDLE && phase != SessionPhase.DISCONNECTED) {
            sessionStateMachine.disconnect(reason)
        }
    }

    fun forgetTrustedReceiver(fingerprintSha256: String) {
        val norm = fingerprintSha256.trim().lowercase()
        val currentFp = _activeSessionInfo.value?.peerFingerprintSha256 ?: activeTargetFpHex
        if (currentFp == norm) {
            disconnect("Forgot trusted receiver")
        }
        trustedPeerStore.forgetPeer(norm)
        onPeerStoreChanged()
        onNotice("Removed trusted receiver (${CryptoPrimitives.formatShortFingerprint(norm)}).")
    }

    private fun initiateTrustedSocket(peer: TrustedPeerRecord, isReconnectAttempt: Boolean) {
        activeModeIsPairing = false
        activeTargetHost = peer.lastKnownHost
        activeTargetPort = peer.lastKnownPort
        activeTargetFpHex = peer.fingerprintSha256
        activeTargetName = peer.displayName

        openPinnedWebSocket(
            host = peer.lastKnownHost,
            port = peer.lastKnownPort,
            expectedReceiverFpHex = peer.fingerprintSha256,
            onConnected = { ws ->
                val localName = ControlProtocol.sanitizeText(displayNameProvider(), 40)
                    .ifBlank { "TouchBridge Controller" }
                sendFrame(
                    ws,
                    ControlMessage.SessionInit(
                        deviceName = localName,
                        role = "CONTROLLER",
                        sessionNonce = CryptoPrimitives.randomBase64Url(16),
                    ),
                )
            },
            onIncoming = { ws, msg -> handleTrustedInbound(ws, peer, msg) },
            onClosedOrFailed = { reason, fatalRejected ->
                handleSessionSocketClosed(peer, reason, fatalRejected, isReconnectAttempt)
            },
        )
    }

    private fun handleSessionSocketClosed(
        peer: TrustedPeerRecord,
        reason: String,
        fatalRejected: Boolean,
        isReconnectAttempt: Boolean,
    ) {
        heartbeatJob?.cancel()
        heartbeatJob = null
        _activeSessionInfo.value = null
        _remoteControlState.value = RemoteControlClientState()
        inputSeq.set(0L)
        if (userCancelledOrDisconnected || fatalRejected) return

        val stillTrusted = trustedPeerStore.isTrustedAndActive(peer.fingerprintSha256)
        if (!stillTrusted) {
            sessionStateMachine.fail("Receiver is no longer trusted.")
            return
        }

        if (!isReconnectAttempt &&
            (sessionStateMachine.state.value.isConnected || sessionStateMachine.state.value.phase == SessionPhase.RECONNECTING)
        ) {
            sessionStateMachine.transitionTo(SessionState.Reconnecting(peer.displayName, 1))
            scheduleBoundedReconnect(peer)
        } else if (!isReconnectAttempt && sessionStateMachine.state.value.phase == SessionPhase.CONNECTING) {
            sessionStateMachine.fail(reason)
        }
    }

    private fun scheduleBoundedReconnect(peer: TrustedPeerRecord) {
        if (reconnectJob?.isActive == true || userCancelledOrDisconnected) return
        reconnectJob = scope.launch {
            for (idx in RECONNECT_BACKOFF_MS.indices) {
                if (!isActive || userCancelledOrDisconnected) return@launch
                if (!trustedPeerStore.isTrustedAndActive(peer.fingerprintSha256)) {
                    sessionStateMachine.fail("Peer trust removed or revoked.")
                    return@launch
                }
                val attempt = idx + 1
                sessionStateMachine.transitionTo(SessionState.Reconnecting(peer.displayName, attempt))
                delay(RECONNECT_BACKOFF_MS[idx])
                if (!isActive || userCancelledOrDisconnected) return@launch

                initiateTrustedSocket(peer, isReconnectAttempt = true)
                // Give socket handshake bounded window before trying next backoff step
                delay(4_500L)
                if (sessionStateMachine.state.value.isConnected ||
                    sessionStateMachine.state.value.phase == SessionPhase.REJECTED ||
                    sessionStateMachine.state.value.phase == SessionPhase.DISCONNECTED ||
                    userCancelledOrDisconnected
                ) {
                    return@launch
                }
                tearDownTransportOnly()
            }
            if (!sessionStateMachine.state.value.isConnected && !userCancelledOrDisconnected) {
                sessionStateMachine.fail("Unable to reconnect to ${peer.displayName} after ${RECONNECT_BACKOFF_MS.size} attempts.")
            }
        }
    }

    private fun openPinnedWebSocket(
        host: String,
        port: Int,
        expectedReceiverFpHex: String,
        onConnected: (WebSocket) -> Unit,
        onIncoming: (WebSocket, ControlMessage) -> Unit,
        onClosedOrFailed: (String, Boolean) -> Unit,
    ) {
        val sslConfig = try {
            identityProvider.createPinnedClientSslConfig(expectedReceiverFpHex)
        } catch (t: Throwable) {
            onClosedOrFailed(t.message ?: "TLS configuration error", false)
            return
        }

        val client = OkHttpClient.Builder()
            .sslSocketFactory(sslConfig.sslSocketFactory, sslConfig.trustManager)
            .hostnameVerifier(sslConfig.hostnameVerifier)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()

        val formattedHost = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host
        val request = Request.Builder()
            .url("wss://$formattedHost:$port/")
            .build()

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                lastActivityMs = System.currentTimeMillis()
                onConnected(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                lastActivityMs = System.currentTimeMillis()
                when (val decoded = ControlProtocol.decode(text)) {
                    is ControlDecodeResult.Invalid -> {
                        sendFrame(webSocket, ControlMessage.Error(decoded.errorCode, decoded.reason))
                        if (decoded.errorCode == ProtocolErrorCode.OVERSIZED_MESSAGE) {
                            webSocket.close(1009, decoded.reason)
                        }
                    }
                    is ControlDecodeResult.Valid -> {
                        onIncoming(webSocket, decoded.message)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                sendFrame(
                    webSocket,
                    ControlMessage.Error(
                        ProtocolErrorCode.UNSUPPORTED_MESSAGE_TYPE,
                        "Binary WebSocket frames are not supported.",
                    ),
                )
                webSocket.close(1003, "Unsupported binary frame")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val isCurrent = synchronized(lock) {
                    if (currentSocket === webSocket) {
                        currentSocket = null
                        true
                    } else {
                        false
                    }
                }
                if (isCurrent) {
                    val clean = reason.ifBlank { "Connection closed" }
                    onClosedOrFailed(clean, false)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                android.util.Log.w("TouchBridgeWSC", "Client failure: ${t.javaClass.simpleName}: ${t.message}")
                val isCurrent = synchronized(lock) {
                    if (currentSocket === webSocket) {
                        currentSocket = null
                        true
                    } else {
                        false
                    }
                }
                if (isCurrent) {
                    val detail = t.message?.takeIf { it.isNotBlank() } ?: "Connection failed"
                    onClosedOrFailed(detail, false)
                }
            }
        }

        val ws = client.newWebSocket(request, listener)
        synchronized(lock) {
            currentOkClient = client
            currentSocket = ws
        }
    }

    private fun handlePairingInbound(
        ws: WebSocket,
        payload: ParsedPairingUri,
        targetHost: String,
        targetPort: Int,
        sasCode: String,
        msg: ControlMessage,
        onPaired: (TrustedPeerRecord) -> Unit,
    ) {
        when (msg) {
            is ControlMessage.SessionStatus -> {
                if (msg.phase == SessionPhase.AWAITING_APPROVAL.name) {
                    sessionStateMachine.transitionTo(
                        SessionState.AwaitingApproval(
                            targetLabel = payload.receiverDisplayName,
                            verificationCode = sasCode,
                        )
                    )
                }
            }

            is ControlMessage.PairResult -> {
                _verificationCode.value = null
                if (!msg.approved || msg.sessionId.isNullOrBlank()) {
                    val reason = msg.reason ?: "Pairing rejected by receiver."
                    sessionStateMachine.transitionTo(SessionState.Rejected(reason))
                    userCancelledOrDisconnected = true
                    ws.close(1000, "Rejected")
                    return
                }

                val now = System.currentTimeMillis()
                val resolvedName = msg.deviceName?.takeIf { it.isNotBlank() } ?: payload.receiverDisplayName
                val peerRecord = TrustedPeerRecord(
                    fingerprintSha256 = payload.receiverFingerprintHex,
                    displayName = resolvedName,
                    role = "RECEIVER",
                    lastKnownHost = targetHost,
                    lastKnownPort = targetPort,
                    pairedAtEpochMs = now,
                    lastConnectedAtEpochMs = now,
                    revoked = false,
                )
                trustedPeerStore.upsertTrustedPeer(peerRecord)
                onPeerStoreChanged()
                onPaired(peerRecord)

                sessionStateMachine.transitionTo(SessionState.Connecting(resolvedName))
                sessionStateMachine.authenticateAndConnect(
                    SessionAuthProof(
                        sessionId = msg.sessionId,
                        peerDeviceName = resolvedName,
                        authenticated = true,
                    ),
                    timestampEpochMs = now,
                )
                _activeSessionInfo.value = ActiveControllerSessionInfo(
                    peerFingerprintSha256 = payload.receiverFingerprintHex,
                    peerDisplayName = resolvedName,
                    host = targetHost,
                    port = targetPort,
                    sessionId = msg.sessionId,
                )
                sendCapabilityAndStartHeartbeat(ws, peerRecord)
            }

            is ControlMessage.Error -> {
                _verificationCode.value = null
                userCancelledOrDisconnected = true
                sessionStateMachine.fail(msg.message)
                ws.close(1008, msg.message)
            }

            is ControlMessage.Disconnect -> handleInboundDisconnect(ws, msg)
            is ControlMessage.Ping -> replyPong(ws, msg)
            is ControlMessage.CapabilityNegotiation -> updateRemoteCapabilities(msg)
            is ControlMessage.RemoteControlState -> updateRemoteControlState(msg)
            is ControlMessage.RemoteInputAck -> handleRemoteInputAck(msg)
            is ControlMessage.StreamState -> updateScreenStreamState(msg)
            is ControlMessage.FileOffer -> handleIncomingFileOffer(msg)
            is ControlMessage.FileResponse -> handleIncomingFileResponse(msg)
            is ControlMessage.FileStatus -> handleIncomingFileStatus(msg)
            else -> {}
        }
    }

    private fun handleTrustedInbound(
        ws: WebSocket,
        peer: TrustedPeerRecord,
        msg: ControlMessage,
    ) {
        when (msg) {
            is ControlMessage.SessionAck -> {
                if (!msg.accepted || msg.sessionId.isNullOrBlank()) {
                    val reason = msg.reason ?: "Session rejected by receiver."
                    userCancelledOrDisconnected = true
                    sessionStateMachine.transitionTo(SessionState.Rejected(reason))
                    ws.close(1008, reason)
                    return
                }
                val now = System.currentTimeMillis()
                val peerName = msg.deviceName?.takeIf { it.isNotBlank() } ?: peer.displayName
                trustedPeerStore.updateEndpoint(
                    fingerprintSha256 = peer.fingerprintSha256,
                    host = peer.lastKnownHost,
                    port = peer.lastKnownPort,
                    connectedAtEpochMs = now,
                )
                onPeerStoreChanged()

                sessionStateMachine.authenticateAndConnect(
                    SessionAuthProof(
                        sessionId = msg.sessionId,
                        peerDeviceName = peerName,
                        authenticated = true,
                    ),
                    timestampEpochMs = now,
                )
                _activeSessionInfo.value = ActiveControllerSessionInfo(
                    peerFingerprintSha256 = peer.fingerprintSha256,
                    peerDisplayName = peerName,
                    host = peer.lastKnownHost,
                    port = peer.lastKnownPort,
                    sessionId = msg.sessionId,
                )
                sendCapabilityAndStartHeartbeat(ws, peer)
            }

            is ControlMessage.CapabilityNegotiation -> updateRemoteCapabilities(msg)
            is ControlMessage.RemoteControlState -> updateRemoteControlState(msg)
            is ControlMessage.RemoteInputAck -> handleRemoteInputAck(msg)
            is ControlMessage.StreamState -> updateScreenStreamState(msg)
            is ControlMessage.FileOffer -> handleIncomingFileOffer(msg)
            is ControlMessage.FileResponse -> handleIncomingFileResponse(msg)
            is ControlMessage.FileStatus -> handleIncomingFileStatus(msg)
            is ControlMessage.Ping -> replyPong(ws, msg)
            is ControlMessage.Pong -> {}
            is ControlMessage.Disconnect -> handleInboundDisconnect(ws, msg)
            is ControlMessage.Error -> {
                when (msg.code) {
                    ProtocolErrorCode.REMOTE_CONTROL_NOT_AUTHORIZED,
                    ProtocolErrorCode.ACCESSIBILITY_UNAVAILABLE,
                    -> {
                        _remoteControlState.value = _remoteControlState.value.copy(
                            authorized = false,
                            accessibilityReady = if (msg.code == ProtocolErrorCode.ACCESSIBILITY_UNAVAILABLE) false else _remoteControlState.value.accessibilityReady,
                            statusReason = msg.message,
                        )
                        onNotice(msg.message)
                    }
                    ProtocolErrorCode.REMOTE_INPUT_RATE_LIMITED,
                    ProtocolErrorCode.STALE_OR_DUPLICATE_INPUT,
                    -> {
                        _remoteControlState.value = _remoteControlState.value.copy(statusReason = msg.message)
                    }
                    ProtocolErrorCode.PEER_REVOKED,
                    ProtocolErrorCode.UNTRUSTED_PEER,
                    -> {
                        heartbeatJob?.cancel()
                        heartbeatJob = null
                        _activeSessionInfo.value = null
                        _remoteControlState.value = RemoteControlClientState()
                        resetMediaStreamState()
                        userCancelledOrDisconnected = true
                        reconnectJob?.cancel()
                        trustedPeerStore.forgetPeer(peer.fingerprintSha256)
                        onPeerStoreChanged()
                        sessionStateMachine.transitionTo(SessionState.Rejected(msg.message))
                        ws.close(1008, msg.message)
                    }
                    else -> {
                        heartbeatJob?.cancel()
                        heartbeatJob = null
                        _activeSessionInfo.value = null
                        _remoteControlState.value = RemoteControlClientState()
                        resetMediaStreamState()
                        sessionStateMachine.fail(msg.message)
                        ws.close(1008, msg.message)
                    }
                }
            }
            else -> {}
        }
    }

    private fun handleInboundDisconnect(ws: WebSocket, msg: ControlMessage.Disconnect) {
        heartbeatJob?.cancel()
        heartbeatJob = null
        reconnectJob?.cancel()
        userCancelledOrDisconnected = true
        _verificationCode.value = null
        val prevFp = _activeSessionInfo.value?.peerFingerprintSha256 ?: activeTargetFpHex
        _activeSessionInfo.value = null
        _remoteControlState.value = RemoteControlClientState()
        resetMediaStreamState()
        inputSeq.set(0L)

        if (msg.revoked && prevFp.isNotBlank()) {
            trustedPeerStore.forgetPeer(prevFp)
            onPeerStoreChanged()
            sessionStateMachine.transitionTo(SessionState.Rejected(msg.reason))
        } else if (sessionStateMachine.state.value.phase != SessionPhase.IDLE &&
            sessionStateMachine.state.value.phase != SessionPhase.DISCONNECTED
        ) {
            sessionStateMachine.disconnect(msg.reason)
        }
        ws.close(1000, msg.reason)
    }

    private fun sendCapabilityAndStartHeartbeat(ws: WebSocket, peer: TrustedPeerRecord) {
        inputSeq.set(0L)
        _remoteControlState.value = RemoteControlClientState()
        resetMediaStreamState()
        val localName = ControlProtocol.sanitizeText(displayNameProvider(), 40)
            .ifBlank { "TouchBridge Controller" }
        sendFrame(
            ws,
            ControlMessage.CapabilityNegotiation(
                deviceName = localName,
                role = "CONTROLLER",
                supportsRemoteControl = supportsRemoteControl,
                supportsScreenStream = supportsScreenStream,
                supportsFileTransfer = supportsFileTransfer,
            ),
        )
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && currentSocket === ws) {
                delay(heartbeatIntervalMs)
                if (!isActive || currentSocket !== ws) break
                val now = System.currentTimeMillis()
                if (now - lastActivityMs > heartbeatTimeoutMs) {
                    onNotice("Connection heartbeat timed out.")
                    synchronized(lock) {
                        if (currentSocket === ws) {
                            currentSocket = null
                        }
                    }
                    _activeSessionInfo.value = null
                    _remoteControlState.value = RemoteControlClientState()
                    resetMediaStreamState()
                    inputSeq.set(0L)
                    runCatching { ws.cancel() }
                    if (!userCancelledOrDisconnected && trustedPeerStore.isTrustedAndActive(peer.fingerprintSha256)) {
                        sessionStateMachine.transitionTo(SessionState.Reconnecting(peer.displayName, 1))
                        scheduleBoundedReconnect(peer)
                    } else {
                        sessionStateMachine.fail("Connection heartbeat timed out.")
                    }
                    break
                }
                pingSeq += 1L
                sendFrame(ws, ControlMessage.Ping(seq = pingSeq, sentAtEpochMs = now))
            }
        }
    }

    private fun updateRemoteCapabilities(msg: ControlMessage.CapabilityNegotiation) {
        val cur = _activeSessionInfo.value ?: return
        _activeSessionInfo.value = cur.copy(remoteCapabilities = msg)
        _remoteControlState.value = _remoteControlState.value.copy(
            receiverSupportsRemoteControl = msg.supportsRemoteControl,
        )
        _screenStreamState.value = _screenStreamState.value.copy(
            receiverSupportsScreenStream = msg.supportsScreenStream,
        )
    }

    private fun updateScreenStreamState(msg: ControlMessage.StreamState) {
        val cur = _screenStreamState.value
        _screenStreamState.value = cur.copy(
            receiverSupportsScreenStream = cur.receiverSupportsScreenStream || msg.active || msg.consentPending,
            active = msg.active,
            consentPending = msg.consentPending,
            mediaPort = msg.mediaPort,
            streamToken = msg.streamToken,
            widthPx = if (msg.widthPx > 0) msg.widthPx else cur.widthPx,
            heightPx = if (msg.heightPx > 0) msg.heightPx else cur.heightPx,
            rotationDeg = msg.rotationDeg,
            fpsLimit = msg.fpsLimit,
            bitrateBps = msg.bitrateBps,
            qualityPreset = msg.qualityPreset,
            reason = msg.reason,
        )

        val info = _activeSessionInfo.value
        if (msg.active && msg.mediaPort in 1..65535 && !msg.streamToken.isNullOrBlank() && info != null) {
            val endpointKey = "${info.host}:${msg.mediaPort}:${msg.streamToken}"
            if (activeMediaEndpointKey != endpointKey) {
                activeMediaEndpointKey = endpointKey
                mediaClient.connect(
                    host = info.host,
                    port = msg.mediaPort,
                    expectedReceiverFingerprintHex = info.peerFingerprintSha256,
                    streamToken = msg.streamToken,
                    onFrame = { pkt ->
                        _incomingMediaFrames.tryEmit(pkt)
                    },
                    onStats = { stats ->
                        _screenStreamState.value = _screenStreamState.value.copy(
                            connectedToMediaSocket = stats.connected,
                            widthPx = if (stats.widthPx > 0) stats.widthPx else _screenStreamState.value.widthPx,
                            heightPx = if (stats.heightPx > 0) stats.heightPx else _screenStreamState.value.heightPx,
                            rotationDeg = if (stats.widthPx > 0) stats.rotationDeg else _screenStreamState.value.rotationDeg,
                            liveFps = stats.liveFps,
                            liveKbps = stats.liveKbps,
                            framesReceived = stats.framesReceived,
                        )
                    },
                    onClosed = { err ->
                        if (activeMediaEndpointKey == endpointKey) {
                            activeMediaEndpointKey = ""
                            _screenStreamState.value = _screenStreamState.value.copy(
                                connectedToMediaSocket = false,
                                liveFps = 0,
                                liveKbps = 0,
                                reason = err ?: _screenStreamState.value.reason,
                            )
                        }
                    },
                )
            }
        } else {
            resetMediaSocketOnly()
        }
    }

    fun sendStreamControl(
        action: StreamControlAction,
        qualityPreset: StreamQualityPreset? = null,
    ): Boolean {
        val ws = synchronized(lock) { currentSocket } ?: return false
        if (!sessionStateMachine.state.value.isConnected) return false
        val st = _screenStreamState.value
        if (!supportsScreenStream || !st.receiverSupportsScreenStream) {
            onNotice("Connected receiver does not support live screen streaming.")
            return false
        }
        sendFrame(ws, ControlMessage.StreamControl(action = action, qualityPreset = qualityPreset))
        return true
    }

    private fun resetMediaSocketOnly() {
        activeMediaEndpointKey = ""
        mediaClient.disconnect()
        _screenStreamState.value = _screenStreamState.value.copy(
            connectedToMediaSocket = false,
            liveFps = 0,
            liveKbps = 0,
        )
    }

    private fun resetMediaStreamState() {
        activeMediaEndpointKey = ""
        mediaClient.disconnect()
        _screenStreamState.value = ScreenStreamClientState()
        fileClient.cancel()
        pendingOutgoingPullOffer = null
        _activeFileTransfer.value = null
    }

    private fun updateRemoteControlState(msg: ControlMessage.RemoteControlState) {
        val cur = _remoteControlState.value
        _remoteControlState.value = cur.copy(
            receiverSupportsRemoteControl = cur.receiverSupportsRemoteControl || msg.authorized,
            authorized = msg.authorized,
            accessibilityReady = msg.accessibilityReady,
            screenInteractive = msg.screenInteractive,
            cursorVisible = msg.cursorVisible,
            displayWidthPx = msg.displayWidthPx,
            displayHeightPx = msg.displayHeightPx,
            cursorXNorm = msg.cursorXNorm,
            cursorYNorm = msg.cursorYNorm,
            statusReason = msg.reason,
        )
    }

    private fun handleRemoteInputAck(msg: ControlMessage.RemoteInputAck) {
        val rtt = (System.currentTimeMillis() - msg.echoClientTimestampMs).coerceAtLeast(0L)
        val cur = _remoteControlState.value
        _remoteControlState.value = cur.copy(
            lastCommandRttMs = rtt,
            statusReason = if (!msg.executed && !msg.reason.isNullOrBlank()) msg.reason else cur.statusReason,
        )
    }

    fun sendRemoteInput(
        action: RemoteInputAction,
        dxNorm: Float? = null,
        dyNorm: Float? = null,
        xNorm: Float? = null,
        yNorm: Float? = null,
        scrollDxNorm: Float? = null,
        scrollDyNorm: Float? = null,
        swipeDir: RemoteSwipeDirection? = null,
        durationMs: Long? = null,
        textPayload: String? = null,
    ): Boolean {
        val ws = synchronized(lock) { currentSocket } ?: return false
        if (!sessionStateMachine.state.value.isConnected) return false
        val rc = _remoteControlState.value
        if (action != RemoteInputAction.CANCEL) {
            if (!supportsRemoteControl || !rc.receiverSupportsRemoteControl) {
                onNotice("Connected receiver does not support remote control.")
                return false
            }
            if (!rc.authorized || !rc.accessibilityReady || !rc.screenInteractive) {
                onNotice(rc.statusReason ?: "Remote control is not authorized on receiver.")
                return false
            }
        }
        val seq = inputSeq.incrementAndGet()
        val req = ControlMessage.RemoteInputRequest(
            seq = seq,
            action = action,
            dxNorm = dxNorm,
            dyNorm = dyNorm,
            xNorm = xNorm,
            yNorm = yNorm,
            scrollDxNorm = scrollDxNorm,
            scrollDyNorm = scrollDyNorm,
            swipeDir = swipeDir,
            durationMs = durationMs,
            textPayload = textPayload,
            clientTimestampMs = System.currentTimeMillis(),
        )
        sendFrame(ws, req)
        _remoteControlState.value = rc.copy(sentCommandCount = rc.sentCommandCount + 1L)
        return true
    }

    fun offerFileToReceiver(file: SelectedLocalFile): String? {
        val ws = synchronized(lock) { currentSocket } ?: return null
        val info = _activeSessionInfo.value ?: return null
        if (!sessionStateMachine.state.value.isConnected) return null
        if (!supportsFileTransfer || info.remoteCapabilities?.supportsFileTransfer != true) {
            onNotice("Connected receiver does not support file transfer.")
            return null
        }
        fileClient.cancel()
        pendingOutgoingPullOffer = null
        val transferId = "xfer-${CryptoPrimitives.randomBase64Url(12)}"
        _activeFileTransfer.value = AndroidFileTransferRecord(
            transferId = transferId,
            fileName = file.fileName,
            sizeBytes = file.sizeBytes,
            sha256Hex = file.sha256Hex,
            direction = FileTransferDirection.PUSH,
            isOutgoing = true,
            state = FileTransferControlState.PENDING,
            statusReason = "Waiting for receiver to accept ${file.fileName}...",
        )
        sendFrame(
            ws,
            ControlMessage.FileOffer(
                transferId = transferId,
                fileName = file.fileName,
                sizeBytes = file.sizeBytes,
                sha256Hex = file.sha256Hex,
                direction = FileTransferDirection.PUSH,
            ),
        )
        return transferId
    }

    fun respondToIncomingFileOffer(transferId: String, accept: Boolean) {
        val cur = _activeFileTransfer.value ?: return
        val offer = pendingOutgoingPullOffer ?: return
        if (cur.transferId != transferId || offer.transferId != transferId || !cur.awaitingConsent) return
        val ws = synchronized(lock) { currentSocket } ?: return
        val info = _activeSessionInfo.value ?: return

        if (!accept) {
            pendingOutgoingPullOffer = null
            fileClient.cancel()
            _activeFileTransfer.value = cur.copy(
                state = FileTransferControlState.CANCELLED,
                awaitingConsent = false,
                statusReason = "Declined by controller user.",
            )
            sendFrame(
                ws,
                ControlMessage.FileStatus(
                    transferId = transferId,
                    state = FileTransferControlState.CANCELLED,
                    reason = "Declined by controller user.",
                ),
            )
            return
        }

        pendingOutgoingPullOffer = null
        val token = offer.fileToken ?: return
        val cacheDir = fileCacheDir ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        val tempFile = File(cacheDir, "tb_ctrl_$transferId.part")
        _activeFileTransfer.value = cur.copy(
            state = FileTransferControlState.TRANSFERRING,
            awaitingConsent = false,
            statusReason = "Downloading ${cur.fileName}...",
        )
        fileClient.receivePull(
            host = info.host,
            port = offer.filePort,
            expectedPeerFingerprintHex = info.peerFingerprintSha256,
            fileToken = token,
            expectedSizeBytes = offer.sizeBytes,
            expectedSha256Hex = offer.sha256Hex,
            tempOutputFile = tempFile,
            onProgress = { bytes ->
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.TRANSFERRING,
                    bytesTransferred = bytes,
                )
            },
            onSuccess = { bytes ->
                val saved = try {
                    onPersistReceivedFile(tempFile, offer.fileName)
                } finally {
                    runCatching { tempFile.delete() }
                }
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.COMPLETED,
                    bytesTransferred = bytes,
                    sha256Verified = true,
                    savedLocationLabel = saved,
                    statusReason = "Saved to $saved (SHA-256 verified).",
                )
                sendFrame(
                    ws,
                    ControlMessage.FileStatus(
                        transferId = transferId,
                        state = FileTransferControlState.COMPLETED,
                        bytesTransferred = bytes,
                        sha256Verified = true,
                        reason = "Saved & SHA-256 verified on controller.",
                    ),
                )
                onNotice("Received ${offer.fileName} ($saved).")
            },
            onFailure = { err ->
                runCatching { tempFile.delete() }
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == transferId }?.copy(
                    state = FileTransferControlState.FAILED,
                    statusReason = err,
                )
                sendFrame(
                    ws,
                    ControlMessage.FileStatus(
                        transferId = transferId,
                        state = FileTransferControlState.FAILED,
                        reason = err,
                    ),
                )
                onNotice("File receive failed: $err")
            },
        )
    }

    fun cancelFileTransfer() {
        val cur = _activeFileTransfer.value
        fileClient.cancel()
        pendingOutgoingPullOffer = null
        if (cur != null && cur.state in setOf(FileTransferControlState.PENDING, FileTransferControlState.TRANSFERRING)) {
            _activeFileTransfer.value = cur.copy(
                state = FileTransferControlState.CANCELLED,
                awaitingConsent = false,
                statusReason = "Cancelled by controller user.",
            )
            val ws = synchronized(lock) { currentSocket }
            if (ws != null) {
                sendFrame(
                    ws,
                    ControlMessage.FileStatus(
                        transferId = cur.transferId,
                        state = FileTransferControlState.CANCELLED,
                        bytesTransferred = cur.bytesTransferred,
                        reason = "Cancelled by controller user.",
                    ),
                )
            }
        }
    }

    private fun handleIncomingFileOffer(offer: ControlMessage.FileOffer) {
        if (offer.direction != FileTransferDirection.PULL) return
        fileClient.cancel()
        pendingOutgoingPullOffer = offer
        _activeFileTransfer.value = AndroidFileTransferRecord(
            transferId = offer.transferId,
            fileName = offer.fileName,
            sizeBytes = offer.sizeBytes,
            sha256Hex = offer.sha256Hex,
            direction = offer.direction,
            isOutgoing = false,
            state = FileTransferControlState.PENDING,
            awaitingConsent = true,
            statusReason = "Receiver offered ${offer.fileName} (${offer.sizeBytes} B). Accept to download.",
        )
        onNotice("Incoming file from receiver: ${offer.fileName}.")
    }

    private fun handleIncomingFileResponse(resp: ControlMessage.FileResponse) {
        val cur = _activeFileTransfer.value ?: return
        if (cur.transferId != resp.transferId || !cur.isOutgoing) return
        val info = _activeSessionInfo.value ?: return
        val ws = synchronized(lock) { currentSocket } ?: return

        if (!resp.accepted || resp.filePort !in 1..65535 || resp.fileToken.isNullOrBlank()) {
            _activeFileTransfer.value = cur.copy(
                state = FileTransferControlState.CANCELLED,
                statusReason = resp.reason ?: "Declined by receiver.",
            )
            return
        }

        _activeFileTransfer.value = cur.copy(
            state = FileTransferControlState.TRANSFERRING,
            statusReason = "Uploading ${cur.fileName}...",
        )
        fileClient.sendPush(
            host = info.host,
            port = resp.filePort,
            expectedPeerFingerprintHex = info.peerFingerprintSha256,
            fileToken = resp.fileToken,
            sizeBytes = cur.sizeBytes,
            openInput = { onOpenPushInput(resp.transferId) },
            onProgress = { bytes ->
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == resp.transferId }?.copy(
                    state = FileTransferControlState.TRANSFERRING,
                    bytesTransferred = bytes,
                )
            },
            onSuccess = { bytes ->
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == resp.transferId }?.copy(
                    bytesTransferred = bytes,
                    statusReason = "Verifying SHA-256 on receiver...",
                )
            },
            onFailure = { err ->
                _activeFileTransfer.value = _activeFileTransfer.value?.takeIf { it.transferId == resp.transferId }?.copy(
                    state = FileTransferControlState.FAILED,
                    statusReason = err,
                )
                sendFrame(
                    ws,
                    ControlMessage.FileStatus(
                        transferId = resp.transferId,
                        state = FileTransferControlState.FAILED,
                        reason = err,
                    ),
                )
            },
        )
    }

    private fun handleIncomingFileStatus(st: ControlMessage.FileStatus) {
        val cur = _activeFileTransfer.value ?: return
        if (cur.transferId != st.transferId) return
        if (st.state in setOf(FileTransferControlState.COMPLETED, FileTransferControlState.CANCELLED, FileTransferControlState.FAILED)) {
            fileClient.cancel()
        }
        _activeFileTransfer.value = cur.copy(
            state = st.state,
            bytesTransferred = if (st.bytesTransferred > 0L) st.bytesTransferred else cur.bytesTransferred,
            sha256Verified = cur.sha256Verified || st.sha256Verified,
            awaitingConsent = false,
            statusReason = st.reason ?: cur.statusReason,
        )
    }

    private fun replyPong(ws: WebSocket, ping: ControlMessage.Ping) {
        sendFrame(
            ws,
            ControlMessage.Pong(
                seq = ping.seq,
                echoSentAtEpochMs = ping.sentAtEpochMs,
                respondedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    private fun sendFrame(ws: WebSocket, msg: ControlMessage) {
        runCatching { ws.send(ControlProtocol.encode(msg)) }
    }

    private fun prepareResetForFreshAttempt() {
        val cur = sessionStateMachine.state.value.phase
        if (cur in setOf(SessionPhase.DISCOVERING, SessionPhase.PAIRING, SessionPhase.AWAITING_APPROVAL, SessionPhase.CONNECTING)) {
            sessionStateMachine.disconnect("Starting new connection")
        }
        val after = sessionStateMachine.state.value.phase
        if (after == SessionPhase.DISCONNECTED || after == SessionPhase.ERROR || after == SessionPhase.REJECTED) {
            sessionStateMachine.resetToIdle()
        }
    }

    private fun tearDownTransportOnly() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        inputSeq.set(0L)
        _remoteControlState.value = RemoteControlClientState()
        resetMediaStreamState()
        val ws = synchronized(lock) {
            val s = currentSocket
            currentSocket = null
            s
        }
        runCatching { ws?.cancel() }
        releaseOkHttp()
    }

    private fun releaseOkHttp() {
        val client = synchronized(lock) {
            val c = currentOkClient
            currentOkClient = null
            c
        }
        client?.dispatcher?.executorService?.shutdown()
        client?.connectionPool?.evictAll()
    }

    fun release() {
        disconnect("Controller released")
    }

    companion object {
        private val RECONNECT_BACKOFF_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L)
    }
}
