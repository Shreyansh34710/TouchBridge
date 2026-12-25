package com.touchbridge.app.flavor

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.touchbridge.app.core.storage.SettingsRepository
import com.touchbridge.app.permissions.PermissionHelper
import com.touchbridge.app.ui.screens.DiagnosticScreen
import com.touchbridge.app.ui.screens.DiagnosticViewModel
import com.touchbridge.app.ui.theme.TouchBridgeTheme

@Composable
fun FlavorRoot(settingsRepository: SettingsRepository) {
    val context = LocalContext.current
    val viewModel: DiagnosticViewModel = viewModel()

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshEnvironmentState()
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.onMediaProjectionActivityResult(result.resultCode, result.data)
    }

    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val accessibilityState by viewModel.accessibilityState.collectAsStateWithLifecycle()
    val mediaProjectionState by viewModel.mediaProjectionState.collectAsStateWithLifecycle()
    val networkState by viewModel.networkState.collectAsStateWithLifecycle()
    val pendingConsentGesture by viewModel.pendingConsentGesture.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshEnvironmentState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    TouchBridgeTheme(themeMode = themeMode) {
        DiagnosticScreen(
            themeMode = themeMode,
            accessibilityState = accessibilityState,
            mediaProjectionState = mediaProjectionState,
            networkState = networkState,
            pendingConsentGesture = pendingConsentGesture,
            onSelectTheme = viewModel::setThemeMode,
            onOpenAccessibilitySettings = {
                try {
                    context.startActivity(PermissionHelper.buildAccessibilitySettingsIntent())
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(
                        context,
                        "Unable to open Accessibility Settings on this device.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onRefreshStatus = viewModel::refreshEnvironmentState,
            onTargetCoordinatesChanged = viewModel::updateTargetScreenCenter,
            onTargetBoxTouched = viewModel::recordTargetBoxTouch,
            onRequestConsentGesture = viewModel::requestGestureWithConsent,
            onConfirmConsentGesture = viewModel::confirmAndDispatchConsentGesture,
            onDismissConsentDialog = viewModel::dismissConsentDialog,
            onToggleOverlay = viewModel::toggleCursorOverlay,
            onNudgeOverlay = viewModel::nudgeCursorOverlay,
            onCenterOverlay = viewModel::centerCursorOverlay,
            onOverlayPassthroughTap = viewModel::recordOverlayPassthroughTap,
            onRequestNotificationPermission = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onRequestMediaProjection = {
                val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
            },
            onStopMediaProjection = viewModel::stopMediaProjectionCapture,
            onToggleEchoListener = viewModel::toggleEchoListener,
            onProbeHostChange = viewModel::updateProbeHost,
            onProbePortChange = viewModel::updateProbePort,
            onRunProbe = viewModel::runReachabilityProbe,
        )
    }
}
