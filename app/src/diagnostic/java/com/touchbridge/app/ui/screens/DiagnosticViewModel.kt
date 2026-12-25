package com.touchbridge.app.ui.screens

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.touchbridge.app.core.model.AccessibilityDiagnosticState
import com.touchbridge.app.core.model.DiagnosticStatus
import com.touchbridge.app.core.model.MediaProjectionDiagnosticState
import com.touchbridge.app.core.model.NetworkDiagnosticState
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.core.network.DiagnosticProtocolConstants
import com.touchbridge.app.core.network.LocalNetworkDiagnostic
import com.touchbridge.app.core.network.ProbeResult
import com.touchbridge.app.permissions.PermissionHelper
import com.touchbridge.app.receiver.accessibility.TouchBridgeAccessibilityService
import com.touchbridge.app.receiver.gestures.GestureDispatchResult
import com.touchbridge.app.receiver.overlay.OverlayOperationResult
import com.touchbridge.app.streaming.capture.MediaProjectionForegroundService
import com.touchbridge.app.streaming.capture.MediaProjectionStateStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PendingConsentGesture {
    TAP_TARGET,
    DELAYED_SWIPE,
}

class DiagnosticViewModel(application: Application) : AndroidViewModel(application) {

    private val networkDiagnostic = LocalNetworkDiagnostic()

    private val _themeMode = MutableStateFlow(ThemeMode.SYSTEM)
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _accessibilityState = MutableStateFlow(AccessibilityDiagnosticState())
    val accessibilityState: StateFlow<AccessibilityDiagnosticState> = _accessibilityState.asStateFlow()

    val mediaProjectionState: StateFlow<MediaProjectionDiagnosticState> = MediaProjectionStateStore.state

    private val _networkState = MutableStateFlow(NetworkDiagnosticState())
    val networkState: StateFlow<NetworkDiagnosticState> = _networkState.asStateFlow()

    private val _pendingConsentGesture = MutableStateFlow<PendingConsentGesture?>(null)
    val pendingConsentGesture: StateFlow<PendingConsentGesture?> = _pendingConsentGesture.asStateFlow()

    private var targetCenterX: Float = 0f
    private var targetCenterY: Float = 0f
    private var hasTargetCoordinates: Boolean = false

    init {
        viewModelScope.launch {
            TouchBridgeAccessibilityService.runtimeState.collect { live ->
                val enabledInSettings = PermissionHelper.isAccessibilityServiceEnabledInSettings(getApplication())
                _accessibilityState.update { current ->
                    current.copy(
                        isEnabledInSettings = enabledInSettings,
                        isServiceConnected = live.isConnected,
                        canPerformGestures = live.canPerformGestures,
                        overlayVisible = live.overlayVisible,
                        overlayPositionX = live.overlayX,
                        overlayPositionY = live.overlayY,
                    )
                }
            }
        }
        refreshEnvironmentState()
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
    }

    fun refreshEnvironmentState() {
        val context = getApplication<Application>()
        val enabledInSettings = PermissionHelper.isAccessibilityServiceEnabledInSettings(context)
        val live = TouchBridgeAccessibilityService.runtimeState.value
        _accessibilityState.update {
            it.copy(
                isEnabledInSettings = enabledInSettings,
                isServiceConnected = live.isConnected,
                canPerformGestures = live.canPerformGestures,
                overlayVisible = live.overlayVisible,
                overlayPositionX = live.overlayX,
                overlayPositionY = live.overlayY,
            )
        }
        MediaProjectionStateStore.updateNotificationPermission(
            PermissionHelper.isNotificationPermissionGranted(context)
        )
        refreshLocalNetworkAddresses()
    }

    fun updateTargetScreenCenter(xPx: Float, yPx: Float) {
        if (xPx.isFinite() && yPx.isFinite() && xPx > 0f && yPx > 0f) {
            targetCenterX = xPx
            targetCenterY = yPx
            hasTargetCoordinates = true
        }
    }

    fun recordTargetBoxTouch() {
        _accessibilityState.update {
            it.copy(
                verifiedTargetHits = it.verifiedTargetHits + 1,
                lastTargetHitTimestampMs = System.currentTimeMillis(),
            )
        }
    }

    fun requestGestureWithConsent(gesture: PendingConsentGesture) {
        _pendingConsentGesture.value = gesture
    }

    fun dismissConsentDialog() {
        _pendingConsentGesture.value = null
    }

    fun confirmAndDispatchConsentGesture() {
        val pending = _pendingConsentGesture.value ?: return
        _pendingConsentGesture.value = null

        when (pending) {
            PendingConsentGesture.TAP_TARGET -> {
                if (!hasTargetCoordinates) {
                    _accessibilityState.update {
                        it.copy(
                            gestureStatus = DiagnosticStatus.FAILED,
                            gestureMessage = "Gesture verification target layout coordinates are not measured yet.",
                            lastError = "Target bounds unavailable.",
                        )
                    }
                    return
                }
                _accessibilityState.update {
                    it.copy(
                        gestureStatus = DiagnosticStatus.IN_PROGRESS,
                        gestureMessage = "Dispatching tap to (${targetCenterX.toInt()}, ${targetCenterY.toInt()})...",
                        lastError = null,
                    )
                }
                TouchBridgeAccessibilityService.dispatchDiagnosticTap(
                    x = targetCenterX,
                    y = targetCenterY,
                    onResult = ::handleGestureResult,
                )
            }

            PendingConsentGesture.DELAYED_SWIPE -> {
                if (!hasTargetCoordinates) {
                    _accessibilityState.update {
                        it.copy(
                            gestureStatus = DiagnosticStatus.FAILED,
                            gestureMessage = "Target coordinates unavailable for swipe reference.",
                            lastError = "Target bounds unavailable.",
                        )
                    }
                    return
                }
                viewModelScope.launch {
                    _accessibilityState.update {
                        it.copy(
                            gestureStatus = DiagnosticStatus.IN_PROGRESS,
                            gestureMessage = "Waiting 2 seconds before dispatching authorised swipe...",
                            lastError = null,
                        )
                    }
                    delay(2000L)
                    val startX = (targetCenterX - 120f).coerceAtLeast(20f)
                    val endX = targetCenterX + 120f
                    TouchBridgeAccessibilityService.dispatchDiagnosticSwipe(
                        startX = startX,
                        startY = targetCenterY,
                        endX = endX,
                        endY = targetCenterY,
                        durationMs = 350L,
                        onResult = ::handleGestureResult,
                    )
                }
            }
        }
    }

    private fun handleGestureResult(result: GestureDispatchResult) {
        _accessibilityState.update { current ->
            when (result) {
                is GestureDispatchResult.Completed -> current.copy(
                    gestureStatus = DiagnosticStatus.PASSED,
                    gestureMessage = "Callback onCompleted: ${result.description}",
                    lastError = null,
                )
                is GestureDispatchResult.Cancelled -> current.copy(
                    gestureStatus = DiagnosticStatus.FAILED,
                    gestureMessage = "Callback onCancelled: ${result.description}",
                    lastError = "Gesture was cancelled by Android.",
                )
                is GestureDispatchResult.Rejected -> current.copy(
                    gestureStatus = DiagnosticStatus.FAILED,
                    gestureMessage = "Gesture rejected before execution.",
                    lastError = result.reason,
                )
            }
        }
    }

    fun toggleCursorOverlay() {
        val nextVisible = !_accessibilityState.value.overlayVisible
        val result = TouchBridgeAccessibilityService.setOverlayVisible(nextVisible)
        applyOverlayResult(result, visibleAfter = nextVisible)
    }

    fun nudgeCursorOverlay() {
        val result = TouchBridgeAccessibilityService.nudgeOverlay(48f, 48f)
        applyOverlayResult(result, visibleAfter = true)
    }

    fun centerCursorOverlay() {
        val result = TouchBridgeAccessibilityService.centerOverlay()
        applyOverlayResult(result, visibleAfter = true)
    }

    fun recordOverlayPassthroughTap() {
        _accessibilityState.update {
            it.copy(overlayPassthroughHits = it.overlayPassthroughHits + 1)
        }
    }

    private fun applyOverlayResult(result: OverlayOperationResult, visibleAfter: Boolean) {
        _accessibilityState.update { current ->
            when (result) {
                is OverlayOperationResult.Success -> current.copy(
                    overlayVisible = visibleAfter,
                    overlayPositionX = result.x,
                    overlayPositionY = result.y,
                    overlayStatus = if (visibleAfter) DiagnosticStatus.PASSED else DiagnosticStatus.STOPPED,
                    overlayMessage = result.message,
                    lastError = null,
                )
                is OverlayOperationResult.Failure -> current.copy(
                    overlayStatus = DiagnosticStatus.FAILED,
                    overlayMessage = "Overlay operation failed.",
                    lastError = result.reason,
                )
            }
        }
    }

    fun onMediaProjectionActivityResult(resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            MediaProjectionStateStore.markFailed("Screen capture consent was denied or cancelled by user.")
            return
        }
        MediaProjectionStateStore.markStarting()
        val context = getApplication<Application>()
        val startIntent = MediaProjectionForegroundService.createStartIntent(context, resultCode, data)
        ContextCompat.startForegroundService(context, startIntent)
    }

    fun stopMediaProjectionCapture() {
        val context = getApplication<Application>()
        context.startService(MediaProjectionForegroundService.createStopIntent(context))
    }

    fun refreshLocalNetworkAddresses() {
        val addresses = networkDiagnostic.enumerateLocalIpv4Addresses()
        _networkState.update { it.copy(localIpv4Addresses = addresses) }
    }

    fun updateProbeHost(host: String) {
        _networkState.update { it.copy(probeTargetHost = host) }
    }

    fun updateProbePort(port: String) {
        _networkState.update { it.copy(probeTargetPort = port) }
    }

    fun toggleEchoListener() {
        if (_networkState.value.isListenerRunning) {
            networkDiagnostic.stopEchoListener()
            _networkState.update {
                it.copy(
                    isListenerRunning = false,
                    listenerMessage = "Diagnostic echo listener stopped.",
                )
            }
            return
        }

        networkDiagnostic.startEchoListener(
            scope = viewModelScope,
            port = DiagnosticProtocolConstants.DIAGNOSTIC_PORT,
            onStarted = { port ->
                _networkState.update {
                    it.copy(
                        isListenerRunning = true,
                        listenerPort = port,
                        listenerMessage = "Listening on 0.0.0.0:$port (read-only ping/pong only).",
                        lastError = null,
                    )
                }
            },
            onPingReceived = {
                _networkState.update {
                    it.copy(listenerHits = it.listenerHits + 1)
                }
            },
            onStopped = { error ->
                _networkState.update {
                    it.copy(
                        isListenerRunning = false,
                        listenerMessage = if (error == null) {
                            "Diagnostic echo listener stopped."
                        } else {
                            "Diagnostic echo listener failed."
                        },
                        lastError = error,
                    )
                }
            },
        )
    }

    fun runReachabilityProbe() {
        val host = _networkState.value.probeTargetHost
        val port = _networkState.value.probeTargetPort

        viewModelScope.launch {
            _networkState.update {
                it.copy(
                    probeStatus = DiagnosticStatus.IN_PROGRESS,
                    probeMessage = "Probing $host:$port...",
                    lastError = null,
                )
            }
            when (val result = networkDiagnostic.probePeer(host, port)) {
                is ProbeResult.Success -> {
                    _networkState.update {
                        it.copy(
                            probeStatus = DiagnosticStatus.PASSED,
                            lastProbeRttMs = result.rttMs,
                            lastProbePeerInfo = result.peerInfo,
                            probeMessage = "Reachable in ${result.rttMs} ms -> ${result.peerInfo}",
                            lastError = null,
                        )
                    }
                }
                is ProbeResult.Failure -> {
                    _networkState.update {
                        it.copy(
                            probeStatus = DiagnosticStatus.FAILED,
                            lastProbeRttMs = null,
                            lastProbePeerInfo = null,
                            probeMessage = "Peer probe failed.",
                            lastError = result.error,
                        )
                    }
                }
            }
        }
    }

    override fun onCleared() {
        networkDiagnostic.stopEchoListener()
        super.onCleared()
    }
}
