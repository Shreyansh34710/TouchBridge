package com.touchbridge.app.receiver

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.touchbridge.app.core.connectivity.AdvertisementStatus
import com.touchbridge.app.core.connectivity.AndroidNsdDiscoveryManager
import com.touchbridge.app.core.connectivity.ReceiverAvailability
import com.touchbridge.app.core.connectivity.ReceiverControlServer
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.core.model.UserSettings
import com.touchbridge.app.core.network.LocalNetworkMonitor
import com.touchbridge.app.core.network.LocalNetworkSnapshot
import com.touchbridge.app.core.security.ActivePairingSession
import com.touchbridge.app.core.security.AndroidKeyStoreAesGcmCipher
import com.touchbridge.app.core.security.AndroidKeyStoreIdentityProvider
import com.touchbridge.app.core.security.PairingSessionCoordinator
import com.touchbridge.app.core.security.PendingPairingApproval
import com.touchbridge.app.core.security.QrBitmapGenerator
import com.touchbridge.app.core.security.TrustedPeerRecord
import com.touchbridge.app.core.security.TrustedPeerStore
import com.touchbridge.app.core.session.ReceiverReadinessState
import com.touchbridge.app.core.session.SessionState
import com.touchbridge.app.core.session.SessionStateMachine
import com.touchbridge.app.core.storage.SettingsRepository
import com.touchbridge.app.core.streaming.AndroidFileStorage
import com.touchbridge.app.core.streaming.AndroidFileTransferRecord
import com.touchbridge.app.core.streaming.MediaFramePacket
import com.touchbridge.app.core.streaming.StreamControlAction
import com.touchbridge.app.permissions.NotificationPermissionHelper
import com.touchbridge.app.permissions.PermissionHelper
import com.touchbridge.app.receiver.accessibility.TouchBridgeAccessibilityService
import com.touchbridge.app.streaming.capture.LiveStreamRuntimeBridge
import com.touchbridge.app.streaming.capture.MediaProjectionForegroundService
import com.touchbridge.app.streaming.capture.MediaProjectionStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ReceiverUiState(
    val settingsLoaded: Boolean = false,
    val settings: UserSettings = UserSettings(),
    val sessionState: SessionState = SessionState.Idle,
    val readiness: ReceiverReadinessState = ReceiverReadinessState(),
    val networkSnapshot: LocalNetworkSnapshot = LocalNetworkSnapshot(),
    val notificationDeniedInSession: Boolean = false,
    val noticeMessage: String? = null,
    val deviceHardwareLabel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    val receiverAvailable: Boolean = false,
    val listeningPort: Int? = null,
    val advertisementStatus: AdvertisementStatus = AdvertisementStatus.Stopped,
    val localShortFingerprint: String = "",
    val activePairingSession: ActivePairingSession? = null,
    val pairingRemainingSeconds: Long = 0L,
    val pairingQrBitmap: ImageBitmap? = null,
    val pendingApproval: PendingPairingApproval? = null,
    val trustedControllers: List<TrustedPeerRecord> = emptyList(),
    val connectedControllerFingerprint: String? = null,
    val remoteControlAuthorized: Boolean = false,
    val lastRemoteActionLabel: String? = null,
    val screenStreamActive: Boolean = false,
    val streamRequestPending: Boolean = false,
    val streamWidthPx: Int = 0,
    val streamHeightPx: Int = 0,
    val requestedStreamQuality: StreamQualityPreset = StreamQualityPreset.BALANCED_720P,
    val activeFileTransfer: AndroidFileTransferRecord? = null,
)

class ReceiverViewModel(
    application: Application,
    private val settingsRepository: SettingsRepository,
    private val sessionStateMachine: SessionStateMachine = SessionStateMachine(),
    private val isAccessibilityEnabledInSettings: () -> Boolean = {
        PermissionHelper.isAccessibilityServiceEnabledInSettings(application)
    },
    private val isNotificationGranted: () -> Boolean = {
        NotificationPermissionHelper.isNotificationPermissionGranted(application)
    },
    private val networkSnapshotProvider: () -> LocalNetworkSnapshot = {
        LocalNetworkMonitor.getSnapshot(application)
    },
    private val runtimeEnabled: Boolean = application.filesDir != null,
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(ReceiverUiState())
    val uiState: StateFlow<ReceiverUiState> = _uiState.asStateFlow()

    private val identityProvider by lazy {
        AndroidKeyStoreIdentityProvider("touchbridge_identity_receiver_v2")
    }

    private val trustedPeerStore by lazy {
        val file = File(application.filesDir, "touchbridge_receiver_peers.enc")
        TrustedPeerStore(
            storageFile = file,
            cipher = AndroidKeyStoreAesGcmCipher("touchbridge_store_receiver"),
        )
    }

    private val pairingCoordinator by lazy {
        PairingSessionCoordinator()
    }

    private val nsdManager by lazy {
        AndroidNsdDiscoveryManager(application, viewModelScope)
    }

    private val pendingPullUris = ConcurrentHashMap<String, Uri>()

    private val networkIoScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    private val controlServer by lazy {
        ReceiverControlServer(
            identityProvider = identityProvider,
            trustedPeerStore = trustedPeerStore,
            pairingCoordinator = pairingCoordinator,
            sessionStateMachine = sessionStateMachine,
            displayNameProvider = { _uiState.value.settings.deviceDisplayName },
            onPeerStoreChanged = { reloadTrustedControllers() },
            onEventNotice = { msg -> _uiState.update { it.copy(noticeMessage = msg) } },
            remoteInputExecutor = TouchBridgeAccessibilityService.remoteInputExecutor,
            supportsRemoteControl = true,
            supportsScreenStream = true,
            supportsFileTransfer = true,
            fileCacheDir = application.cacheDir,
            onPersistReceivedFile = { tempFile, fileName ->
                AndroidFileStorage.commitReceivedTempFileToDownloads(application, tempFile, fileName)
            },
            onOpenPullInput = { transferId ->
                val uri = pendingPullUris[transferId] ?: return@ReceiverControlServer null
                application.contentResolver.openInputStream(uri)
            },
            onStreamControlRequest = { action, qualityPreset ->
                handleRemoteStreamControl(action, qualityPreset)
            },
            scope = networkIoScope,
        )
    }

    private var pairingTimerJob: Job? = null

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { loadedSettings ->
                _uiState.update {
                    it.copy(
                        settingsLoaded = true,
                        settings = loadedSettings,
                    )
                }
            }
        }
        viewModelScope.launch {
            sessionStateMachine.state.collect { state ->
                _uiState.update { it.copy(sessionState = state) }
                if (runtimeEnabled && _uiState.value.receiverAvailable) {
                    updateNsdAvailability()
                }
            }
        }
        viewModelScope.launch {
            TouchBridgeAccessibilityService.runtimeState.collect {
                refreshReadinessFromOs()
                if (runtimeEnabled) {
                    controlServer.notifyRuntimeEnvironmentChanged()
                }
            }
        }
        viewModelScope.launch {
            MediaProjectionStateStore.state.collect {
                refreshReadinessFromOs()
            }
        }
        viewModelScope.launch {
            LiveStreamRuntimeBridge.snapshot.collect { snap ->
                _uiState.update {
                    it.copy(
                        streamWidthPx = snap.widthPx,
                        streamHeightPx = snap.heightPx,
                    )
                }
                refreshReadinessFromOs()
            }
        }
        if (runtimeEnabled) {
            attachLiveStreamBridge()
            initRuntimeConnectivity()
        }
        refreshReadinessFromOs()
    }

    private fun attachLiveStreamBridge() {
        LiveStreamRuntimeBridge.attachConsumer(
            object : LiveStreamRuntimeBridge.Consumer {
                override fun onStreamStarted(
                    widthPx: Int,
                    heightPx: Int,
                    rotationDeg: Int,
                    preset: StreamQualityPreset,
                ) {
                    val opened = controlServer.openScreenStreamChannel(
                        widthPx = widthPx,
                        heightPx = heightPx,
                        rotationDeg = rotationDeg,
                        qualityPreset = preset,
                        requestKeyframe = { LiveStreamRuntimeBridge.requestKeyframe() },
                    )
                    if (opened == null) {
                        stopScreenStream()
                    }
                }

                override fun onStreamGeometryChanged(
                    widthPx: Int,
                    heightPx: Int,
                    rotationDeg: Int,
                    preset: StreamQualityPreset,
                ) {
                    controlServer.updateScreenStreamMetadata(widthPx, heightPx, rotationDeg, preset)
                }

                override fun onEncodedFrame(packet: MediaFramePacket) {
                    controlServer.offerEncodedVideoFrame(packet)
                }

                override fun onStreamStopped(reason: String) {
                    controlServer.haltScreenStream(reason = reason, notifyPeer = true)
                }
            },
        )
    }

    private fun handleRemoteStreamControl(action: StreamControlAction, qualityPreset: StreamQualityPreset?) {
        if (!runtimeEnabled) return
        val ctx = getApplication<Application>()
        when (action) {
            StreamControlAction.START -> {
                if (LiveStreamRuntimeBridge.snapshot.value.streaming && !controlServer.screenStreamActive.value) {
                    val snap = LiveStreamRuntimeBridge.snapshot.value
                    controlServer.openScreenStreamChannel(
                        widthPx = snap.widthPx,
                        heightPx = snap.heightPx,
                        rotationDeg = snap.rotationDeg,
                        qualityPreset = snap.qualityPreset,
                        requestKeyframe = { LiveStreamRuntimeBridge.requestKeyframe() },
                    )
                }
            }
            StreamControlAction.STOP -> {
                runCatching { ctx.startService(MediaProjectionForegroundService.createStopLiveStreamIntent(ctx)) }
            }
            StreamControlAction.REQUEST_KEYFRAME -> {
                if (LiveStreamRuntimeBridge.snapshot.value.streaming) {
                    runCatching { ctx.startService(MediaProjectionForegroundService.createRequestKeyframeIntent(ctx)) }
                }
            }
            StreamControlAction.SET_QUALITY -> {
                val target = qualityPreset ?: StreamQualityPreset.BALANCED_720P
                viewModelScope.launch {
                    settingsRepository.updatePreferredStreamQuality(target)
                }
                if (LiveStreamRuntimeBridge.snapshot.value.streaming) {
                    runCatching { ctx.startService(MediaProjectionForegroundService.createUpdateStreamQualityIntent(ctx, target)) }
                }
            }
        }
    }

    private fun initRuntimeConnectivity() {
        runCatching {
            val id = identityProvider.getOrCreateIdentity()
            _uiState.update { it.copy(localShortFingerprint = id.shortFingerprint) }
        }
        reloadTrustedControllers()

        viewModelScope.launch {
            nsdManager.advertisementStatus.collect { status ->
                _uiState.update { it.copy(advertisementStatus = status) }
            }
        }
        viewModelScope.launch {
            controlServer.listeningPort.collect { port ->
                _uiState.update { it.copy(listeningPort = port, receiverAvailable = port != null) }
            }
        }
        viewModelScope.launch {
            controlServer.pendingApproval.collect { pending ->
                _uiState.update { it.copy(pendingApproval = pending) }
            }
        }
        viewModelScope.launch {
            controlServer.connectedPeerFingerprint.collect { fp ->
                _uiState.update { it.copy(connectedControllerFingerprint = fp) }
            }
        }
        viewModelScope.launch {
            controlServer.remoteControlAuthorized.collect { auth ->
                _uiState.update { it.copy(remoteControlAuthorized = auth) }
            }
        }
        viewModelScope.launch {
            controlServer.lastRemoteActionLabel.collect { actionLabel ->
                _uiState.update { it.copy(lastRemoteActionLabel = actionLabel) }
            }
        }
        viewModelScope.launch {
            controlServer.screenStreamActive.collect { active ->
                _uiState.update { it.copy(screenStreamActive = active) }
                if (!active && LiveStreamRuntimeBridge.snapshot.value.streaming) {
                    val ctx = getApplication<Application>()
                    runCatching { ctx.startService(MediaProjectionForegroundService.createStopLiveStreamIntent(ctx)) }
                }
            }
        }
        viewModelScope.launch {
            controlServer.streamRequestPending.collect { pending ->
                _uiState.update { it.copy(streamRequestPending = pending) }
            }
        }
        viewModelScope.launch {
            controlServer.requestedStreamQuality.collect { preset ->
                _uiState.update { it.copy(requestedStreamQuality = preset) }
            }
        }
        viewModelScope.launch {
            controlServer.activeFileTransfer.collect { xfer ->
                _uiState.update { it.copy(activeFileTransfer = xfer) }
            }
        }
        nsdManager.observeNetworkTransitions(
            onNetworkAvailable = {
                refreshReadinessFromOs()
                if (_uiState.value.receiverAvailable) {
                    updateNsdAvailability()
                }
            },
            onNetworkLost = {
                refreshReadinessFromOs()
                nsdManager.unregisterReceiver()
            },
        )
    }

    private fun reloadTrustedControllers() {
        if (!runtimeEnabled) return
        _uiState.update { it.copy(trustedControllers = trustedPeerStore.getAllPeers()) }
    }

    fun startAvailability() {
        if (!runtimeEnabled) return
        refreshReadinessFromOs()
        if (!_uiState.value.readiness.localNetworkAvailable) {
            _uiState.update { it.copy(noticeMessage = "Connect to Wi-Fi or local LAN before starting receiver.") }
            return
        }
        viewModelScope.launch {
            runCatching {
                val port = controlServer.start(bindPort = 0)
                val id = identityProvider.getOrCreateIdentity()
                nsdManager.registerReceiver(
                    port = port,
                    displayName = _uiState.value.settings.deviceDisplayName,
                    availability = ReceiverAvailability.READY,
                    fingerprintPrefix8 = id.prefix8,
                )
                _uiState.update {
                    it.copy(
                        receiverAvailable = true,
                        listeningPort = port,
                        noticeMessage = "Receiver listening securely on TLS port $port.",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(noticeMessage = err.message ?: "Failed to start TLS receiver listener.")
                }
            }
        }
    }

    fun stopAvailability() {
        if (!runtimeEnabled) return
        pairingTimerJob?.cancel()
        pairingTimerJob = null
        nsdManager.unregisterReceiver()
        controlServer.stop()
        _uiState.update {
            it.copy(
                receiverAvailable = false,
                listeningPort = null,
                activePairingSession = null,
                pairingRemainingSeconds = 0L,
                pairingQrBitmap = null,
                pendingApproval = null,
                noticeMessage = "Receiver listener stopped.",
            )
        }
    }

    fun startPairingSession() {
        if (!runtimeEnabled) return
        val port = _uiState.value.listeningPort
        if (port == null) {
            _uiState.update { it.copy(noticeMessage = "Start receiver availability first.") }
            return
        }
        val ip = selectPrimaryIpv4()
        if (ip.isNullOrBlank()) {
            _uiState.update { it.copy(noticeMessage = "No non-loopback LAN IPv4 address detected.") }
            return
        }
        val id = identityProvider.getOrCreateIdentity()
        val session = pairingCoordinator.startPairingSession(
            host = ip,
            port = port,
            receiverFingerprintHex = id.fingerprintSha256,
            receiverDisplayName = _uiState.value.settings.deviceDisplayName,
        )
        val bmp = QrBitmapGenerator.generateQrImageBitmap(session.qrPayload, 512)
        _uiState.update {
            it.copy(
                activePairingSession = session,
                pairingRemainingSeconds = session.remainingSeconds(System.currentTimeMillis()),
                pairingQrBitmap = bmp,
            )
        }
        updateNsdAvailability()

        pairingTimerJob?.cancel()
        pairingTimerJob = viewModelScope.launch {
            while (isActive) {
                delay(1_000L)
                val now = System.currentTimeMillis()
                val cur = pairingCoordinator.currentSession()
                if (cur == null || now > cur.expiresAtEpochMs) {
                    pairingCoordinator.cancelPairingSession()
                    _uiState.update {
                        it.copy(
                            activePairingSession = null,
                            pairingRemainingSeconds = 0L,
                            pairingQrBitmap = null,
                            noticeMessage = "Pairing QR code expired.",
                        )
                    }
                    updateNsdAvailability()
                    break
                }
                _uiState.update {
                    it.copy(
                        activePairingSession = cur,
                        pairingRemainingSeconds = cur.remainingSeconds(now),
                    )
                }
            }
        }
    }

    fun cancelPairingSession() {
        if (!runtimeEnabled) return
        pairingTimerJob?.cancel()
        pairingTimerJob = null
        pairingCoordinator.cancelPairingSession()
        _uiState.update {
            it.copy(
                activePairingSession = null,
                pairingRemainingSeconds = 0L,
                pairingQrBitmap = null,
            )
        }
        updateNsdAvailability()
    }

    fun approveIncomingPairing() {
        if (!runtimeEnabled) return
        val pending = _uiState.value.pendingApproval ?: return
        pairingTimerJob?.cancel()
        pairingTimerJob = null
        _uiState.update {
            it.copy(
                activePairingSession = null,
                pairingRemainingSeconds = 0L,
                pairingQrBitmap = null,
            )
        }
        viewModelScope.launch {
            controlServer.approveIncomingPairing(pending.pairingId)
            updateNsdAvailability()
        }
    }

    fun rejectIncomingPairing() {
        if (!runtimeEnabled) return
        val pending = _uiState.value.pendingApproval ?: return
        viewModelScope.launch {
            controlServer.rejectIncomingPairing(pending.pairingId)
            updateNsdAvailability()
        }
    }

    fun disconnectActiveController() {
        if (!runtimeEnabled) return
        viewModelScope.launch {
            controlServer.disconnectActiveController()
            updateNsdAvailability()
        }
    }

    fun authorizeRemoteControl() {
        if (!runtimeEnabled) return
        refreshReadinessFromOs()
        controlServer.setRemoteControlAuthorized(true)
    }

    fun stopRemoteControl() {
        if (!runtimeEnabled) return
        controlServer.setRemoteControlAuthorized(false, "Remote control stopped by receiver user.")
    }

    fun revokeTrustedController(fingerprintSha256: String) {
        if (!runtimeEnabled) return
        viewModelScope.launch {
            controlServer.revokeTrustedController(fingerprintSha256)
            updateNsdAvailability()
        }
    }

    fun forgetTrustedController(fingerprintSha256: String) {
        if (!runtimeEnabled) return
        trustedPeerStore.forgetPeer(fingerprintSha256)
        reloadTrustedControllers()
    }

    private fun updateNsdAvailability() {
        val port = _uiState.value.listeningPort ?: return
        val id = runCatching { identityProvider.getOrCreateIdentity() }.getOrNull() ?: return
        val avail = when {
            _uiState.value.sessionState.isConnected -> ReceiverAvailability.BUSY
            _uiState.value.activePairingSession != null -> ReceiverAvailability.PAIRING
            else -> ReceiverAvailability.READY
        }
        nsdManager.registerReceiver(
            port = port,
            displayName = _uiState.value.settings.deviceDisplayName,
            availability = avail,
            fingerprintPrefix8 = id.prefix8,
        )
    }

    private fun selectPrimaryIpv4(): String? {
        return LocalNetworkMonitor.enumerateLocalIpv4Addresses()
            .mapNotNull { entry ->
                entry.substringAfter(":", "").trim().takeIf { it.isNotEmpty() }
            }
            .firstOrNull { ip ->
                ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")
            }
            ?: LocalNetworkMonitor.enumerateLocalIpv4Addresses()
                .mapNotNull { entry -> entry.substringAfter(":", "").trim().takeIf { it.isNotEmpty() } }
                .firstOrNull()
    }

    fun refreshReadinessFromOs() {
        val enabledInSettings = isAccessibilityEnabledInSettings()
        val liveA11y = TouchBridgeAccessibilityService.runtimeState.value
        val notifGranted = isNotificationGranted()
        val projectionState = MediaProjectionStateStore.state.value
        val liveStreamState = LiveStreamRuntimeBridge.snapshot.value
        val networkSnapshot = networkSnapshotProvider()

        val readiness = ReceiverReadinessState(
            accessibilityEnabledInSettings = enabledInSettings,
            accessibilityServiceConnected = liveA11y.isConnected,
            canPerformGestures = liveA11y.canPerformGestures,
            notificationPermissionGranted = notifGranted,
            mediaProjectionActive = projectionState.isCapturing || liveStreamState.streaming,
            localNetworkAvailable = networkSnapshot.isLocalNetworkAvailable,
            localIpv4Addresses = networkSnapshot.ipv4Addresses,
        )

        _uiState.update { current ->
            current.copy(
                readiness = readiness,
                networkSnapshot = networkSnapshot,
                notificationDeniedInSession = if (notifGranted) false else current.notificationDeniedInSession,
            )
        }
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        _uiState.update {
            it.copy(notificationDeniedInSession = !granted)
        }
        refreshReadinessFromOs()
    }

    fun completeOnboarding(deviceDisplayName: String) {
        viewModelScope.launch {
            settingsRepository.updateDeviceDisplayName(deviceDisplayName)
            settingsRepository.setOnboardingCompleted(true)
        }
    }

    fun replayOnboarding() {
        viewModelScope.launch {
            settingsRepository.setOnboardingCompleted(false)
        }
    }

    fun updateThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            settingsRepository.updateThemeMode(mode)
        }
    }

    fun updateDeviceDisplayName(name: String) {
        viewModelScope.launch {
            settingsRepository.updateDeviceDisplayName(name)
            _uiState.update { it.copy(noticeMessage = "Saved device display name.") }
            if (runtimeEnabled && _uiState.value.receiverAvailable) {
                updateNsdAvailability()
            }
        }
    }

    fun updatePreferredStreamQuality(preset: StreamQualityPreset) {
        viewModelScope.launch {
            settingsRepository.updatePreferredStreamQuality(preset)
        }
        if (runtimeEnabled && LiveStreamRuntimeBridge.snapshot.value.streaming) {
            val ctx = getApplication<Application>()
            runCatching {
                ctx.startService(MediaProjectionForegroundService.createUpdateStreamQualityIntent(ctx, preset))
            }
        }
    }

    fun onMediaProjectionConsentResult(resultCode: Int, data: Intent?) {
        if (!runtimeEnabled) return
        if (resultCode != Activity.RESULT_OK || data == null) {
            controlServer.rejectPendingStreamRequest("Receiver owner denied Android screen capture permission.")
            _uiState.update { it.copy(noticeMessage = "Screen sharing cancelled.") }
            return
        }
        if (!controlServer.connectedPeerFingerprint.value.isNullOrBlank()) {
            val preset = if (_uiState.value.streamRequestPending) {
                _uiState.value.requestedStreamQuality
            } else {
                _uiState.value.settings.preferredStreamQuality
            }
            val ctx = getApplication<Application>()
            ContextCompat.startForegroundService(
                ctx,
                MediaProjectionForegroundService.createStartLiveStreamIntent(ctx, resultCode, data, preset),
            )
        }
    }

    fun stopScreenStream() {
        if (!runtimeEnabled) return
        val ctx = getApplication<Application>()
        runCatching { ctx.startService(MediaProjectionForegroundService.createStopLiveStreamIntent(ctx)) }
        controlServer.haltScreenStream(reason = "Screen sharing stopped by receiver owner.", notifyPeer = true)
    }

    fun declinePendingStreamRequest() {
        if (!runtimeEnabled) return
        controlServer.rejectPendingStreamRequest("Receiver owner declined live screen sharing.")
    }

    fun sendPickedFileToController(uri: Uri) {
        if (!runtimeEnabled) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val selected = AndroidFileStorage.inspectAndHashContentUri(app, uri)
                val xferId = controlServer.sendFileToController(selected)
                if (xferId != null) {
                    pendingPullUris[xferId] = uri
                }
            }.onFailure { err ->
                _uiState.update { it.copy(noticeMessage = err.message ?: "Unable to read selected file.") }
            }
        }
    }

    fun respondToIncomingFile(transferId: String, accept: Boolean) {
        if (!runtimeEnabled) return
        controlServer.respondToIncomingFileOffer(transferId, accept)
    }

    fun cancelFileTransfer() {
        if (!runtimeEnabled) return
        controlServer.haltFileTransfer("Cancelled by receiver owner.", notifyPeer = true)
    }

    fun clearNotice() {
        _uiState.update { it.copy(noticeMessage = null) }
    }

    override fun onCleared() {
        if (runtimeEnabled) {
            LiveStreamRuntimeBridge.attachConsumer(null)
            runCatching {
                val ctx = getApplication<Application>()
                ctx.startService(MediaProjectionForegroundService.createStopLiveStreamIntent(ctx))
            }
            runCatching { nsdManager.release() }
            runCatching { controlServer.stop() }
        }
        runCatching { networkIoScope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
        super.onCleared()
    }

    class Factory(
        private val application: Application,
        private val settingsRepository: SettingsRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ReceiverViewModel(application, settingsRepository) as T
        }
    }
}
