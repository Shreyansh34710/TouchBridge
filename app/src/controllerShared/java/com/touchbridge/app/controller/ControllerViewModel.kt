package com.touchbridge.app.controller

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.touchbridge.app.core.connectivity.ActiveControllerSessionInfo
import com.touchbridge.app.core.connectivity.AndroidNsdDiscoveryManager
import com.touchbridge.app.core.connectivity.ControllerSessionClient
import com.touchbridge.app.core.connectivity.DiscoveredReceiver
import com.touchbridge.app.core.connectivity.DiscoveryScanStatus
import com.touchbridge.app.core.connectivity.RemoteControlClientState
import com.touchbridge.app.core.connectivity.RemoteInputAction
import com.touchbridge.app.core.connectivity.RemoteSwipeDirection
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.core.model.UserSettings
import com.touchbridge.app.core.network.LocalNetworkMonitor
import com.touchbridge.app.core.network.LocalNetworkSnapshot
import com.touchbridge.app.core.security.AndroidKeyStoreAesGcmCipher
import com.touchbridge.app.core.security.AndroidKeyStoreIdentityProvider
import com.touchbridge.app.core.security.CryptoPrimitives
import com.touchbridge.app.core.security.PairingSessionCoordinator
import com.touchbridge.app.core.security.PairingUriParseResult
import com.touchbridge.app.core.security.TrustedPeerRecord
import com.touchbridge.app.core.security.TrustedPeerStore
import com.touchbridge.app.core.session.GatewayAvailability
import com.touchbridge.app.core.session.Milestone4ScreenStreamingGateways
import com.touchbridge.app.core.session.SessionState
import com.touchbridge.app.core.session.SessionStateMachine
import com.touchbridge.app.core.storage.SettingsRepository
import com.touchbridge.app.core.streaming.AndroidFileStorage
import com.touchbridge.app.core.streaming.AndroidFileTransferRecord
import com.touchbridge.app.core.streaming.MediaFramePacket
import com.touchbridge.app.core.streaming.ScreenStreamClientState
import com.touchbridge.app.core.streaming.StreamControlAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ControllerUiState(
    val settingsLoaded: Boolean = false,
    val settings: UserSettings = UserSettings(),
    val sessionState: SessionState = SessionState.Idle,
    val networkSnapshot: LocalNetworkSnapshot = LocalNetworkSnapshot(),
    val discoveryAvailability: GatewayAvailability = Milestone4ScreenStreamingGateways.discovery.availability,
    val pairingAvailability: GatewayAvailability = Milestone4ScreenStreamingGateways.pairing.availability,
    val controlAvailability: GatewayAvailability = Milestone4ScreenStreamingGateways.controlSession.availability,
    val remoteControlAvailability: GatewayAvailability = Milestone4ScreenStreamingGateways.remoteControl.availability,
    val streamAvailability: GatewayAvailability = Milestone4ScreenStreamingGateways.mediaStream.availability,
    val discoveredReceivers: List<DiscoveredReceiver> = emptyList(),
    val scanStatus: DiscoveryScanStatus = DiscoveryScanStatus.Idle,
    val trustedPeers: List<TrustedPeerRecord> = emptyList(),
    val activeSessionInfo: ActiveControllerSessionInfo? = null,
    val remoteControlState: RemoteControlClientState = RemoteControlClientState(),
    val screenStreamState: ScreenStreamClientState = ScreenStreamClientState(),
    val activeFileTransfer: AndroidFileTransferRecord? = null,
    val localShortFingerprint: String = "",
    val pairingVerificationCode: String? = null,
    val noticeMessage: String? = null,
)

class ControllerViewModel(
    application: Application,
    private val settingsRepository: SettingsRepository,
    private val sessionStateMachine: SessionStateMachine = SessionStateMachine(),
    private val runtimeEnabled: Boolean = application.filesDir != null,
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(ControllerUiState())
    val uiState: StateFlow<ControllerUiState> = _uiState.asStateFlow()

    private val identityProvider by lazy {
        AndroidKeyStoreIdentityProvider("touchbridge_identity_controller_v2")
    }

    private val trustedPeerStore by lazy {
        val file = File(application.filesDir, "touchbridge_controller_peers.enc")
        TrustedPeerStore(
            storageFile = file,
            cipher = AndroidKeyStoreAesGcmCipher("touchbridge_store_controller"),
        )
    }

    private val nsdManager by lazy {
        AndroidNsdDiscoveryManager(application, viewModelScope)
    }

    private val pendingPushUris = ConcurrentHashMap<String, Uri>()

    private val networkIoScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    private val sessionClient by lazy {
        ControllerSessionClient(
            identityProvider = identityProvider,
            trustedPeerStore = trustedPeerStore,
            sessionStateMachine = sessionStateMachine,
            displayNameProvider = { _uiState.value.settings.deviceDisplayName },
            onPeerStoreChanged = { reloadTrustedPeers() },
            onNotice = { msg -> _uiState.update { it.copy(noticeMessage = msg) } },
            supportsRemoteControl = true,
            supportsScreenStream = true,
            supportsFileTransfer = true,
            fileCacheDir = application.cacheDir,
            onPersistReceivedFile = { tempFile, fileName ->
                AndroidFileStorage.commitReceivedTempFileToDownloads(application, tempFile, fileName)
            },
            onOpenPushInput = { transferId ->
                val uri = pendingPushUris[transferId] ?: return@ControllerSessionClient null
                application.contentResolver.openInputStream(uri)
            },
            scope = networkIoScope,
        )
    }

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
            }
        }
        if (runtimeEnabled) {
            initRuntimeConnectivity()
        }
        refreshLocalNetwork()
    }

    private fun initRuntimeConnectivity() {
        runCatching {
            val id = identityProvider.getOrCreateIdentity()
            _uiState.update { it.copy(localShortFingerprint = id.shortFingerprint) }
        }
        reloadTrustedPeers()

        viewModelScope.launch {
            nsdManager.receivers.collect { list ->
                _uiState.update { it.copy(discoveredReceivers = list) }
            }
        }
        viewModelScope.launch {
            nsdManager.scanStatus.collect { status ->
                _uiState.update { it.copy(scanStatus = status) }
            }
        }
        viewModelScope.launch {
            sessionClient.activeSessionInfo.collect { info ->
                _uiState.update { it.copy(activeSessionInfo = info) }
            }
        }
        viewModelScope.launch {
            sessionClient.verificationCode.collect { code ->
                _uiState.update { it.copy(pairingVerificationCode = code) }
            }
        }
        viewModelScope.launch {
            sessionClient.remoteControlState.collect { rcState ->
                _uiState.update { it.copy(remoteControlState = rcState) }
            }
        }
        viewModelScope.launch {
            sessionClient.screenStreamState.collect { streamState ->
                _uiState.update { it.copy(screenStreamState = streamState) }
            }
        }
        viewModelScope.launch {
            sessionClient.activeFileTransfer.collect { xfer ->
                _uiState.update { it.copy(activeFileTransfer = xfer) }
            }
        }

        nsdManager.observeNetworkTransitions(
            onNetworkAvailable = {
                refreshLocalNetwork()
            },
            onNetworkLost = {
                refreshLocalNetwork()
                if (sessionStateMachine.state.value.isConnected) {
                    _uiState.update { it.copy(noticeMessage = "Local Wi-Fi lost; attempting trusted reconnection if network returns.") }
                }
            },
        )
    }

    private fun reloadTrustedPeers() {
        if (!runtimeEnabled) return
        _uiState.update { it.copy(trustedPeers = trustedPeerStore.getTrustedPeers()) }
    }

    fun refreshLocalNetwork() {
        val snapshot = LocalNetworkMonitor.getSnapshot(getApplication())
        _uiState.update { it.copy(networkSnapshot = snapshot) }
    }

    fun startDiscovery() {
        if (!runtimeEnabled) return
        refreshLocalNetwork()
        nsdManager.startDiscovery()
    }

    fun stopDiscovery() {
        if (!runtimeEnabled) return
        nsdManager.stopDiscovery()
    }

    fun connectManualEndpoint(hostRaw: String, portRaw: String) {
        if (!runtimeEnabled) return
        val host = hostRaw.trim()
        val port = portRaw.trim().toIntOrNull()
        if (host.isEmpty() || port == null || port !in 1..65535) {
            _uiState.update { it.copy(noticeMessage = "Enter a valid LAN IP address and port (1-65535).") }
            return
        }
        nsdManager.addManualEndpoint(host = host, port = port)
        val trustedPeers = trustedPeerStore.getTrustedPeers()
        val matchingTrusted = trustedPeers.firstOrNull { it.lastKnownHost == host }
            ?: trustedPeers.singleOrNull()
        if (matchingTrusted != null) {
            sessionClient.connectToTrustedPeer(matchingTrusted, hostOverride = host, portOverride = port)
        } else if (trustedPeers.size > 1) {
            _uiState.update {
                it.copy(
                    noticeMessage = "Saved endpoint $host:$port. Multiple saved devices found — pick one below or scan its QR code to verify identity."
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    noticeMessage = "Saved manual endpoint $host:$port. Scan the Receiver QR code or paste its pairing URI to authenticate first-time pairing."
                )
            }
        }
    }

    fun pairFromQrPayload(
        rawPayload: String,
        hostOverride: String? = null,
        portOverrideRaw: String? = null,
    ) {
        if (!runtimeEnabled) return
        when (val parsed = PairingSessionCoordinator.parsePairingUri(rawPayload)) {
            is PairingUriParseResult.Invalid -> {
                _uiState.update { it.copy(noticeMessage = parsed.reason) }
            }
            is PairingUriParseResult.Valid -> {
                val portOverride = portOverrideRaw?.trim()?.toIntOrNull()
                sessionClient.pairWithReceiver(
                    payload = parsed.payload,
                    hostOverride = hostOverride?.trim()?.takeIf { it.isNotEmpty() },
                    portOverride = portOverride,
                )
            }
        }
    }

    fun connectToDiscoveredReceiver(receiver: DiscoveredReceiver) {
        if (!runtimeEnabled) return
        val matchedTrusted = trustedPeerStore.getTrustedPeers().firstOrNull { peer ->
            (receiver.fingerprintPrefix8.isNotEmpty() &&
                CryptoPrimitives.prefix8(peer.fingerprintSha256) == receiver.fingerprintPrefix8) ||
                peer.lastKnownHost == receiver.host
        }
        if (matchedTrusted != null) {
            sessionClient.connectToTrustedPeer(
                peer = matchedTrusted,
                hostOverride = receiver.host,
                portOverride = receiver.port,
            )
        } else {
            _uiState.update {
                it.copy(
                    noticeMessage = "${receiver.displayName} (${receiver.host}:${receiver.port}) is not yet trusted. Scan its pairing QR or paste its pairing payload to pair securely."
                )
            }
        }
    }

    fun connectTrustedPeer(peer: TrustedPeerRecord, hostOverride: String? = null, portOverrideRaw: String? = null) {
        if (!runtimeEnabled) return
        val portOverride = portOverrideRaw?.trim()?.toIntOrNull()
        sessionClient.connectToTrustedPeer(
            peer = peer,
            hostOverride = hostOverride?.trim()?.takeIf { it.isNotEmpty() },
            portOverride = portOverride,
        )
    }

    fun disconnectSession() {
        if (!runtimeEnabled) {
            sessionStateMachine.disconnect("User disconnected")
            return
        }
        sessionClient.disconnect("User disconnected")
    }

    fun forgetTrustedPeer(fingerprintSha256: String) {
        if (!runtimeEnabled) return
        sessionClient.forgetTrustedReceiver(fingerprintSha256)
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
        }
    }

    fun updateTouchpadSensitivity(sensitivity: Float) {
        viewModelScope.launch {
            settingsRepository.updateTouchpadSensitivity(sensitivity)
        }
    }

    fun updateHapticFeedback(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateHapticFeedback(enabled)
        }
    }

    fun updatePreferredStreamQuality(preset: StreamQualityPreset) {
        viewModelScope.launch {
            settingsRepository.updatePreferredStreamQuality(preset)
        }
    }

    fun clearNotice() {
        _uiState.update { it.copy(noticeMessage = null) }
    }

    fun sendPointerMove(dxNormRaw: Float, dyNormRaw: Float, isDrag: Boolean = false): Boolean {
        if (!runtimeEnabled) return false
        val sensitivity = _uiState.value.settings.touchpadSensitivity
        val dx = scaleSensitivityDelta(dxNormRaw, sensitivity)
        val dy = scaleSensitivityDelta(dyNormRaw, sensitivity)
        if (dx == 0f && dy == 0f) return false
        return sessionClient.sendRemoteInput(
            action = if (isDrag) RemoteInputAction.DRAG_MOVE else RemoteInputAction.MOVE,
            dxNorm = dx,
            dyNorm = dy,
        )
    }

    fun sendTap(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.TAP)
    fun sendDoubleTap(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.DOUBLE_TAP)
    fun sendLongPress(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.LONG_PRESS)
    fun sendDragStart(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.DRAG_START)
    fun sendDragEnd(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.DRAG_END)
    fun sendSwipe(direction: RemoteSwipeDirection): Boolean =
        runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.SWIPE, swipeDir = direction)

    fun sendScroll(scrollDxNorm: Float, scrollDyNorm: Float): Boolean {
        if (!runtimeEnabled) return false
        return sessionClient.sendRemoteInput(
            action = RemoteInputAction.SCROLL,
            scrollDxNorm = scrollDxNorm.coerceIn(-1f, 1f),
            scrollDyNorm = scrollDyNorm.coerceIn(-1f, 1f),
        )
    }

    fun sendNavBack(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.NAV_BACK)
    fun sendNavHome(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.NAV_HOME)
    fun sendNavRecents(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.NAV_RECENTS)
    fun cancelRemoteGestures(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.CANCEL)

    val incomingMediaFrames: SharedFlow<MediaFramePacket>
        get() = sessionClient.incomingMediaFrames

    fun latestMediaCodecConfig(): MediaFramePacket? =
        if (runtimeEnabled) sessionClient.latestMediaCodecConfig() else null

    fun requestLiveStream(qualityPreset: StreamQualityPreset = _uiState.value.settings.preferredStreamQuality): Boolean {
        if (!runtimeEnabled) return false
        return sessionClient.sendStreamControl(StreamControlAction.START, qualityPreset)
    }

    fun stopLiveStream(): Boolean =
        runtimeEnabled && sessionClient.sendStreamControl(StreamControlAction.STOP)

    fun requestStreamKeyframe(): Boolean =
        runtimeEnabled && sessionClient.sendStreamControl(StreamControlAction.REQUEST_KEYFRAME)

    fun changeLiveStreamQuality(preset: StreamQualityPreset): Boolean {
        updatePreferredStreamQuality(preset)
        if (!runtimeEnabled) return false
        return sessionClient.sendStreamControl(StreamControlAction.SET_QUALITY, preset)
    }

    fun sendTapAtNorm(xNorm: Float, yNorm: Float): Boolean =
        runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.TAP_AT, xNorm = xNorm, yNorm = yNorm)

    fun sendLongPressAtNorm(xNorm: Float, yNorm: Float): Boolean =
        runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.LONG_PRESS_AT, xNorm = xNorm, yNorm = yNorm)

    fun sendDragStartAtNorm(xNorm: Float, yNorm: Float): Boolean =
        runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.DRAG_START_AT, xNorm = xNorm, yNorm = yNorm)

    fun sendSupportedText(text: String): Boolean {
        if (!runtimeEnabled || text.isBlank()) return false
        return sessionClient.sendRemoteInput(RemoteInputAction.TEXT_INPUT, textPayload = text)
    }

    fun sendVolumeUp(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.VOLUME_UP)
    fun sendVolumeDown(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.VOLUME_DOWN)
    fun sendVolumeMute(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.VOLUME_MUTE)
    fun sendMediaPlayPause(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.MEDIA_PLAY_PAUSE)
    fun sendMediaNext(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.MEDIA_NEXT)
    fun sendMediaPrevious(): Boolean = runtimeEnabled && sessionClient.sendRemoteInput(RemoteInputAction.MEDIA_PREVIOUS)

    fun sendPickedFile(uri: Uri) {
        if (!runtimeEnabled) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val selected = AndroidFileStorage.inspectAndHashContentUri(app, uri)
                val xferId = sessionClient.offerFileToReceiver(selected)
                if (xferId != null) {
                    pendingPushUris[xferId] = uri
                }
            }.onFailure { err ->
                _uiState.update { it.copy(noticeMessage = err.message ?: "Unable to read selected file.") }
            }
        }
    }

    fun respondToIncomingFile(transferId: String, accept: Boolean) {
        if (!runtimeEnabled) return
        sessionClient.respondToIncomingFileOffer(transferId, accept)
    }

    fun cancelFileTransfer() {
        if (!runtimeEnabled) return
        sessionClient.cancelFileTransfer()
    }

    companion object {
        fun scaleSensitivityDelta(rawNorm: Float, sensitivity: Float): Float {
            if (!rawNorm.isFinite() || !sensitivity.isFinite()) return 0f
            val clampedSens = sensitivity.coerceIn(
                UserSettings.MIN_TOUCHPAD_SENSITIVITY,
                UserSettings.MAX_TOUCHPAD_SENSITIVITY,
            )
            return (rawNorm * clampedSens).coerceIn(-1f, 1f)
        }
    }

    fun reportUnavailableFeature(featureName: String) {
        _uiState.update {
            it.copy(
                noticeMessage = "$featureName activates in Milestone 3+."
            )
        }
    }

    override fun onCleared() {
        if (runtimeEnabled) {
            runCatching { nsdManager.release() }
            runCatching { sessionClient.release() }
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
            return ControllerViewModel(application, settingsRepository) as T
        }
    }
}
