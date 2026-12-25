package com.touchbridge.app.flavor

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import android.content.Intent
import com.touchbridge.app.qr.TouchBridgeQrScannerActivity
import com.touchbridge.app.BuildConfig
import com.touchbridge.app.controller.ControllerUiState
import com.touchbridge.app.controller.ControllerViewModel
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.core.connectivity.FileTransferControlState
import com.touchbridge.app.core.storage.SettingsRepository
import com.touchbridge.app.core.security.TrustedPeerRecord
import com.touchbridge.app.permissions.PermissionHelper
import com.touchbridge.app.receiver.ReceiverUiState
import com.touchbridge.app.receiver.ReceiverViewModel
import com.touchbridge.app.ui.components.KeyValueRow
import com.touchbridge.app.ui.components.LoadingStatePanel
import com.touchbridge.app.ui.components.NavDestinationItem
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgeAdaptiveScaffold
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.components.TouchBridgeTopBar
import com.touchbridge.app.ui.navigation.navigateSingleTop
import com.touchbridge.app.ui.navigation.navigateToTopLevelTab
import com.touchbridge.app.ui.screens.ControllerDevicesScreen
import com.touchbridge.app.ui.screens.ControllerLiveScreen
import com.touchbridge.app.ui.screens.ControllerSmartRemoteScreen
import com.touchbridge.app.ui.screens.ControllerTouchpadScreen
import com.touchbridge.app.ui.screens.ReceiverHomeScreen
import com.touchbridge.app.ui.screens.ReceiverPermissionsScreen
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors
import com.touchbridge.app.ui.theme.TouchBridgeTheme

private object UnifiedRoutes {
    const val HOME = "unified_home"
    const val DEVICES = "unified_devices"
    const val FILES = "unified_files"
    const val SETTINGS = "unified_settings"
    const val SHARE = "unified_share"
    const val PERMISSIONS = "unified_permissions"
    const val TOUCHPAD = "unified_touchpad"
    const val LIVE_SCREEN = "unified_live_screen"
    const val SMART_REMOTE = "unified_smart_remote"

    val topLevel = setOf(HOME, DEVICES, FILES, SETTINGS)
}

private enum class UnifiedActiveRole {
    NONE,
    CONTROL,
    SHARE,
}

@Composable
fun FlavorRoot(settingsRepository: SettingsRepository) {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    val controllerVm: ControllerViewModel = viewModel(
        factory = ControllerViewModel.Factory(application, settingsRepository),
    )
    val receiverVm: ReceiverViewModel = viewModel(
        factory = ReceiverViewModel.Factory(application, settingsRepository),
    )
    val ctrlState by controllerVm.uiState.collectAsStateWithLifecycle()
    val rxState by receiverVm.uiState.collectAsStateWithLifecycle()
    var activeRole by remember { mutableStateOf(UnifiedActiveRole.NONE) }
    var isLiveFullScreen by remember { mutableStateOf(false) }

    DisposableEffect(isLiveFullScreen) {
        val window = (context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (isLiveFullScreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val w = (context as? Activity)?.window
            if (w != null && isLiveFullScreen) {
                WindowCompat.getInsetsController(w, w.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val navController = rememberNavController()

    val qrScanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        when (result.resultCode) {
            Activity.RESULT_OK -> {
                val contents = result.data?.getStringExtra(TouchBridgeQrScannerActivity.EXTRA_QR_PAYLOAD)
                if (!contents.isNullOrBlank()) {
                    controllerVm.pairFromQrPayload(contents)
                }
            }
            TouchBridgeQrScannerActivity.RESULT_MANUAL_FALLBACK -> {
                navController.navigateToTopLevelTab(UnifiedRoutes.DEVICES)
            }
            else -> {
                Toast.makeText(context, "QR scan cancelled.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val openModernQrScanner = {
        qrScanLauncher.launch(Intent(context, TouchBridgeQrScannerActivity::class.java))
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            openModernQrScanner()
        } else {
            Toast.makeText(
                context,
                "Camera permission is needed to scan QR codes.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    val controllerFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            controllerVm.sendPickedFile(uri)
        }
    }

    val receiverFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            receiverVm.sendPickedFileToController(uri)
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        receiverVm.onNotificationPermissionResult(granted)
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        receiverVm.onMediaProjectionConsentResult(result.resultCode, result.data)
    }

    val launchScreenShareConsent = {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm != null) {
            mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
        } else {
            Toast.makeText(context, "Screen sharing unavailable on this device.", Toast.LENGTH_LONG).show()
        }
    }

    val launchQrScanner = {
        val hasCamera = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCamera) {
            openModernQrScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val enterControlRole: () -> Unit = {
        if (rxState.screenStreamActive) receiverVm.stopScreenStream()
        if (rxState.receiverAvailable || rxState.sessionState.isConnected) {
            receiverVm.stopAvailability()
        }
        activeRole = UnifiedActiveRole.CONTROL
    }

    val enterShareRole: () -> Unit = {
        if (ctrlState.sessionState.isConnected) {
            controllerVm.disconnectSession()
        }
        activeRole = UnifiedActiveRole.SHARE
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                receiverVm.refreshReadinessFromOs()
                controllerVm.refreshLocalNetwork()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    TouchBridgeTheme(themeMode = ctrlState.settings.themeMode) {
        if (!ctrlState.settingsLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
            ) {
                LoadingStatePanel(message = "Loading TouchBridge...")
            }
            return@TouchBridgeTheme
        }

        if (!ctrlState.settings.onboardingCompleted) {
            UnifiedOnboardingScreen(
                initialDeviceName = ctrlState.settings.deviceDisplayName,
                onComplete = { chosenName ->
                    controllerVm.completeOnboarding(chosenName)
                },
            )
            return@TouchBridgeTheme
        }

        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route
        val isTopLevel = currentRoute == null || currentRoute in UnifiedRoutes.topLevel

        val navItems = listOf(
            NavDestinationItem(
                route = UnifiedRoutes.HOME,
                label = "Home",
                icon = Icons.Rounded.Home,
                contentDescription = "Home",
            ),
            NavDestinationItem(
                route = UnifiedRoutes.DEVICES,
                label = "Devices",
                icon = Icons.Rounded.Search,
                contentDescription = "Devices",
            ),
            NavDestinationItem(
                route = UnifiedRoutes.FILES,
                label = "Files",
                icon = Icons.Rounded.Share,
                contentDescription = "Files",
            ),
            NavDestinationItem(
                route = UnifiedRoutes.SETTINGS,
                label = "Settings",
                icon = Icons.Rounded.Settings,
                contentDescription = "Settings",
            ),
        )

        val topBarTitle = when (currentRoute) {
            UnifiedRoutes.DEVICES -> "Devices"
            UnifiedRoutes.FILES -> "Files"
            UnifiedRoutes.SETTINGS -> "Settings"
            UnifiedRoutes.SHARE -> "Share this device"
            UnifiedRoutes.PERMISSIONS -> "Permissions"
            UnifiedRoutes.TOUCHPAD -> "Touchpad"
            UnifiedRoutes.LIVE_SCREEN -> "Live Screen"
            UnifiedRoutes.SMART_REMOTE -> "Smart Remote"
            else -> "TouchBridge"
        }

        val badgeText: String
        val badgeTone: StatusTone
        when {
            ctrlState.sessionState.isConnected && ctrlState.remoteControlState.authorized -> {
                badgeText = "Controlling"
                badgeTone = StatusTone.SUCCESS
            }
            rxState.screenStreamActive -> {
                badgeText = "Sharing"
                badgeTone = StatusTone.SUCCESS
            }
            ctrlState.sessionState.isConnected || rxState.sessionState.isConnected -> {
                badgeText = "Connected"
                badgeTone = StatusTone.SUCCESS
            }
            else -> {
                badgeText = "Ready"
                badgeTone = StatusTone.NEUTRAL
            }
        }

        TouchBridgeAdaptiveScaffold(
            destinations = navItems,
            currentRoute = currentRoute,
            onSelectDestination = { route ->
                controllerVm.clearNotice()
                receiverVm.clearNotice()
                navController.navigateToTopLevelTab(route)
            },
            showNavigation = isTopLevel && !isLiveFullScreen,
            topBar = {
                if (!isLiveFullScreen) {
                    TouchBridgeTopBar(
                        title = topBarTitle,
                        subtitle = ctrlState.settings.deviceDisplayName,
                        canNavigateBack = !isTopLevel,
                        onNavigateBack = { navController.popBackStack() },
                        trailingContent = {
                            StatusBadge(label = badgeText, tone = badgeTone)
                        },
                    )
                }
            },
        ) { innerPadding, isWideLayout ->
            NavHost(
                navController = navController,
                startDestination = UnifiedRoutes.HOME,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(UnifiedRoutes.HOME) {
                    UnifiedHomeScreen(
                        ctrlState = ctrlState,
                        rxState = rxState,
                        activeRole = activeRole,
                        onChooseControl = {
                            enterControlRole()
                            navController.navigateToTopLevelTab(UnifiedRoutes.DEVICES)
                        },
                        onChooseShare = {
                            enterShareRole()
                            navController.navigateSingleTop(UnifiedRoutes.SHARE)
                        },
                        onConnectSaved = { peer ->
                            enterControlRole()
                            controllerVm.connectTrustedPeer(peer)
                            navController.navigateToTopLevelTab(UnifiedRoutes.DEVICES)
                        },
                        onOpenLiveScreen = { navController.navigateSingleTop(UnifiedRoutes.LIVE_SCREEN) },
                        onOpenTouchpad = { navController.navigateSingleTop(UnifiedRoutes.TOUCHPAD) },
                        onOpenFiles = { navController.navigateToTopLevelTab(UnifiedRoutes.FILES) },
                        onOpenSmartRemote = { navController.navigateSingleTop(UnifiedRoutes.SMART_REMOTE) },
                        onDisconnectControl = controllerVm::disconnectSession,
                        onStopSharing = {
                            receiverVm.stopScreenStream()
                            receiverVm.stopAvailability()
                        },
                    )
                }

                composable(UnifiedRoutes.DEVICES) {
                    ControllerDevicesScreen(
                        state = ctrlState,
                        onRefreshNetwork = controllerVm::refreshLocalNetwork,
                        onStartScan = {
                            enterControlRole()
                            controllerVm.startDiscovery()
                        },
                        onStopScan = controllerVm::stopDiscovery,
                        onLaunchQrScanner = {
                            enterControlRole()
                            launchQrScanner()
                        },
                        onPairPayload = { uri, host, port ->
                            enterControlRole()
                            controllerVm.pairFromQrPayload(uri, host, port)
                        },
                        onConnectDiscovered = { rec ->
                            enterControlRole()
                            controllerVm.connectToDiscoveredReceiver(rec)
                        },
                        onConnectManual = { host, port ->
                            enterControlRole()
                            controllerVm.connectManualEndpoint(host, port)
                        },
                        onConnectTrusted = { peer, host, port ->
                            enterControlRole()
                            controllerVm.connectTrustedPeer(peer, host, port)
                        },
                        onDisconnect = controllerVm::disconnectSession,
                        onForgetTrusted = controllerVm::forgetTrustedPeer,
                        onDismissNotice = controllerVm::clearNotice,
                    )
                }

                composable(UnifiedRoutes.FILES) {
                    UnifiedFilesScreen(
                        ctrlState = ctrlState,
                        rxState = rxState,
                        onSendFromController = { controllerFilePicker.launch(arrayOf("*/*")) },
                        onSendFromReceiver = { receiverFilePicker.launch(arrayOf("*/*")) },
                        onAcceptCtrlFile = { id -> controllerVm.respondToIncomingFile(id, true) },
                        onDeclineCtrlFile = { id -> controllerVm.respondToIncomingFile(id, false) },
                        onCancelCtrlFile = controllerVm::cancelFileTransfer,
                        onAcceptRxFile = { id -> receiverVm.respondToIncomingFile(id, true) },
                        onDeclineRxFile = { id -> receiverVm.respondToIncomingFile(id, false) },
                        onCancelRxFile = receiverVm::cancelFileTransfer,
                        onOpenDevices = { navController.navigateToTopLevelTab(UnifiedRoutes.DEVICES) },
                        onOpenShare = {
                            enterShareRole()
                            navController.navigateSingleTop(UnifiedRoutes.SHARE)
                        },
                    )
                }

                composable(UnifiedRoutes.SHARE) {
                    ReceiverHomeScreen(
                        state = rxState,
                        isWideLayout = isWideLayout,
                        onRefreshStatus = receiverVm::refreshReadinessFromOs,
                        onOpenPermissions = { navController.navigateSingleTop(UnifiedRoutes.PERMISSIONS) },
                        onStartAvailability = {
                            enterShareRole()
                            receiverVm.startAvailability()
                        },
                        onStopAvailability = receiverVm::stopAvailability,
                        onStartPairing = receiverVm::startPairingSession,
                        onCancelPairing = receiverVm::cancelPairingSession,
                        onApprovePairing = receiverVm::approveIncomingPairing,
                        onRejectPairing = receiverVm::rejectIncomingPairing,
                        onAuthorizeRemoteControl = receiverVm::authorizeRemoteControl,
                        onStopRemoteControl = receiverVm::stopRemoteControl,
                        onStartScreenStream = launchScreenShareConsent,
                        onStopScreenStream = receiverVm::stopScreenStream,
                        onDeclineScreenStream = receiverVm::declinePendingStreamRequest,
                        onSendFileToController = { receiverFilePicker.launch(arrayOf("*/*")) },
                        onAcceptIncomingFile = { id -> receiverVm.respondToIncomingFile(id, true) },
                        onDeclineIncomingFile = { id -> receiverVm.respondToIncomingFile(id, false) },
                        onCancelFileTransfer = receiverVm::cancelFileTransfer,
                        onDisconnectController = receiverVm::disconnectActiveController,
                        onRevokeController = receiverVm::revokeTrustedController,
                        onForgetController = receiverVm::forgetTrustedController,
                        onDismissNotice = receiverVm::clearNotice,
                    )
                }

                composable(UnifiedRoutes.PERMISSIONS) {
                    ReceiverPermissionsScreen(
                        state = rxState,
                        onOpenAccessibilitySettings = {
                            try {
                                context.startActivity(PermissionHelper.buildAccessibilitySettingsIntent())
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, "Unable to open Accessibility Settings.", Toast.LENGTH_LONG).show()
                            }
                        },
                        onOpenAppInfoSettings = {
                            try {
                                context.startActivity(PermissionHelper.buildAppDetailsSettingsIntent(context))
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, "Unable to open App Settings.", Toast.LENGTH_LONG).show()
                            }
                        },
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onRefreshStatus = receiverVm::refreshReadinessFromOs,
                    )
                }

                composable(UnifiedRoutes.TOUCHPAD) {
                    ControllerTouchpadScreen(
                        state = ctrlState,
                        onOpenSettings = { navController.navigateToTopLevelTab(UnifiedRoutes.SETTINGS) },
                        onDisconnect = controllerVm::disconnectSession,
                        onDismissNotice = controllerVm::clearNotice,
                        onSensitivityChange = controllerVm::updateTouchpadSensitivity,
                        onPointerMove = controllerVm::sendPointerMove,
                        onTap = controllerVm::sendTap,
                        onDoubleTap = controllerVm::sendDoubleTap,
                        onLongPress = controllerVm::sendLongPress,
                        onDragStart = controllerVm::sendDragStart,
                        onDragEnd = controllerVm::sendDragEnd,
                        onScroll = controllerVm::sendScroll,
                        onSwipe = controllerVm::sendSwipe,
                        onNavBack = controllerVm::sendNavBack,
                        onNavHome = controllerVm::sendNavHome,
                        onNavRecents = controllerVm::sendNavRecents,
                        onCancelGestures = controllerVm::cancelRemoteGestures,
                    )
                }

                composable(UnifiedRoutes.LIVE_SCREEN) {
                    ControllerLiveScreen(
                        state = ctrlState,
                        onOpenDevices = { navController.navigateToTopLevelTab(UnifiedRoutes.DEVICES) },
                        onOpenSettings = { navController.navigateToTopLevelTab(UnifiedRoutes.SETTINGS) },
                        framesFlow = controllerVm.incomingMediaFrames,
                        initialCodecConfig = controllerVm::latestMediaCodecConfig,
                        onRequestStream = controllerVm::requestLiveStream,
                        onStopStream = controllerVm::stopLiveStream,
                        onRequestKeyframe = controllerVm::requestStreamKeyframe,
                        onSelectQuality = controllerVm::changeLiveStreamQuality,
                        onTapAtNorm = controllerVm::sendTapAtNorm,
                        onLongPressAtNorm = controllerVm::sendLongPressAtNorm,
                        onDragStartAtNorm = controllerVm::sendDragStartAtNorm,
                        onDragMoveDelta = { dx, dy -> controllerVm.sendPointerMove(dx, dy, isDrag = true) },
                        onDragEnd = controllerVm::sendDragEnd,
                        onSendText = controllerVm::sendSupportedText,
                        onNavBack = controllerVm::sendNavBack,
                        onNavHome = controllerVm::sendNavHome,
                        onNavRecents = controllerVm::sendNavRecents,
                        onFullScreenChanged = { fs -> isLiveFullScreen = fs },
                        onOpenTouchpad = { navController.navigateSingleTop(UnifiedRoutes.TOUCHPAD) },
                        onOpenFiles = { navController.navigateToTopLevelTab(UnifiedRoutes.FILES) },
                        onVolumeDown = controllerVm::sendVolumeDown,
                        onVolumeMute = controllerVm::sendVolumeMute,
                        onVolumeUp = controllerVm::sendVolumeUp,
                        onDisconnect = controllerVm::disconnectSession,
                    )
                }

                composable(UnifiedRoutes.SMART_REMOTE) {
                    ControllerSmartRemoteScreen(
                        state = ctrlState,
                        onNavBack = controllerVm::sendNavBack,
                        onNavHome = controllerVm::sendNavHome,
                        onNavRecents = controllerVm::sendNavRecents,
                        onScroll = controllerVm::sendScroll,
                        onVolumeDown = controllerVm::sendVolumeDown,
                        onVolumeMute = controllerVm::sendVolumeMute,
                        onVolumeUp = controllerVm::sendVolumeUp,
                        onMediaPrevious = controllerVm::sendMediaPrevious,
                        onMediaPlayPause = controllerVm::sendMediaPlayPause,
                        onMediaNext = controllerVm::sendMediaNext,
                        onSendText = controllerVm::sendSupportedText,
                        onPickAndSendFile = { controllerFilePicker.launch(arrayOf("*/*")) },
                        onAcceptIncomingFile = { id -> controllerVm.respondToIncomingFile(id, true) },
                        onDeclineIncomingFile = { id -> controllerVm.respondToIncomingFile(id, false) },
                        onCancelFileTransfer = controllerVm::cancelFileTransfer,
                    )
                }

                composable(UnifiedRoutes.SETTINGS) {
                    UnifiedSettingsScreen(
                        ctrlState = ctrlState,
                        rxState = rxState,
                        onUpdateTheme = controllerVm::updateThemeMode,
                        onUpdateDeviceName = controllerVm::updateDeviceDisplayName,
                        onOpenPermissions = { navController.navigateSingleTop(UnifiedRoutes.PERMISSIONS) },
                        onRefreshDiagnostics = {
                            receiverVm.refreshReadinessFromOs()
                            controllerVm.refreshLocalNetwork()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun UnifiedOnboardingScreen(
    initialDeviceName: String,
    onComplete: (String) -> Unit,
) {
    val semantic = LocalTouchBridgeColors.current
    var deviceName by remember { mutableStateOf(initialDeviceName) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Welcome to\nTouchBridge.",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Control your phone, tablet, and Mac together over private local Wi-Fi.",
            style = MaterialTheme.typography.bodyMedium,
            color = semantic.secondaryText,
        )

        TouchBridgeSectionCard(
            title = "How it works",
            subtitle = "No cloud account, no ads, and no background setup needed.",
        ) {
            Text("1. Install TouchBridge on both Android devices.", style = MaterialTheme.typography.bodySmall)
            Text("2. Connect both devices to the same Wi-Fi network.", style = MaterialTheme.typography.bodySmall)
            Text("3. Choose Share this device on one, and Control another device on the other.", style = MaterialTheme.typography.bodySmall)
            Text("4. Scan the QR code and approve permissions only when prompted.", style = MaterialTheme.typography.bodySmall)
        }

        OutlinedTextField(
            value = deviceName,
            onValueChange = { deviceName = it },
            label = { Text("Name for this device") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        TouchBridgePrimaryButton(
            text = "Get started →",
            onClick = { onComplete(deviceName.trim().ifBlank { initialDeviceName }) },
            modifier = Modifier.fillMaxWidth(),
        )
        TouchBridgeSecondaryButton(
            text = "Skip for now",
            onClick = { onComplete(initialDeviceName) },
            modifier = Modifier.fillMaxWidth(),
        )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnifiedHomeScreen(
    ctrlState: ControllerUiState,
    rxState: ReceiverUiState,
    activeRole: UnifiedActiveRole,
    onChooseControl: () -> Unit,
    onChooseShare: () -> Unit,
    onConnectSaved: (TrustedPeerRecord) -> Unit,
    onOpenLiveScreen: () -> Unit,
    onOpenTouchpad: () -> Unit,
    onOpenFiles: () -> Unit = {},
    onOpenSmartRemote: () -> Unit,
    onDisconnectControl: () -> Unit,
    onStopSharing: () -> Unit,
) {
    val semantic = LocalTouchBridgeColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(
            text = "Your devices",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        if (ctrlState.sessionState.isConnected) {
            TouchBridgeSectionCard(
                title = ctrlState.activeSessionInfo?.peerDisplayName ?: "Connected device",
                subtitle = if (ctrlState.remoteControlState.authorized) {
                    "Connected via Wi-Fi • Remote control active"
                } else {
                    "Connected via Wi-Fi • Approve control on receiver"
                },
                selected = true,
                headerAction = {
                    StatusBadge(
                        label = if (ctrlState.remoteControlState.authorized) "Controlling" else "Connected",
                        tone = StatusTone.SUCCESS,
                    )
                },
            ) {
                TouchBridgePrimaryButton(
                    text = "Open live screen",
                    onClick = onOpenLiveScreen,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TouchBridgeSecondaryButton(
                        text = "Touchpad",
                        onClick = onOpenTouchpad,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Send files",
                        onClick = onOpenFiles,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TouchBridgeSecondaryButton(
                        text = "Remote",
                        onClick = onOpenSmartRemote,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Disconnect",
                        onClick = onDisconnectControl,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else if (rxState.sessionState.isConnected || rxState.screenStreamActive) {
            TouchBridgeSectionCard(
                title = "Sharing this device",
                subtitle = if (rxState.screenStreamActive) {
                    "Screen sharing is active. You can stop at any time."
                } else {
                    "Connected to a trusted controller."
                },
                selected = true,
                headerAction = {
                    StatusBadge(
                        label = if (rxState.screenStreamActive) "Sharing" else "Connected",
                        tone = StatusTone.SUCCESS,
                    )
                },
            ) {
                TouchBridgePrimaryButton(
                    text = "Manage Sharing",
                    onClick = onChooseShare,
                    modifier = Modifier.fillMaxWidth(),
                )
                TouchBridgeSecondaryButton(
                    text = "Stop Sharing",
                    onClick = onStopSharing,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = semantic.selectedSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Control another device",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "View its screen and interact.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.secondaryText,
                            )
                        }
                    }
                    TouchBridgePrimaryButton(
                        text = "Connect a device →",
                        onClick = onChooseControl,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.border),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = semantic.elevatedSurface,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Share this device",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Let another device control this screen.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.secondaryText,
                            )
                        }
                    }
                    TouchBridgeSecondaryButton(
                        text = "Set up sharing",
                        onClick = onChooseShare,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (ctrlState.trustedPeers.isNotEmpty() && !ctrlState.sessionState.isConnected) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Saved devices",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                ctrlState.trustedPeers.forEach { peer ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, semantic.border),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = peer.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Previously connected",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = semantic.secondaryText,
                                )
                            }
                            TouchBridgePrimaryButton(
                                text = "Connect",
                                onClick = { onConnectSaved(peer) },
                            )
                        }
                    }
                }
            }
        }

        if (activeRole == UnifiedActiveRole.SHARE && !rxState.sessionState.isConnected) {
            Text(
                text = "Sharing mode selected. Open Set up sharing above to show your pairing QR code.",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.secondaryText,
            )
        }
    }
}

@Composable
private fun UnifiedFilesScreen(
    ctrlState: ControllerUiState,
    rxState: ReceiverUiState,
    onSendFromController: () -> Unit,
    onSendFromReceiver: () -> Unit,
    onAcceptCtrlFile: (String) -> Unit,
    onDeclineCtrlFile: (String) -> Unit,
    onCancelCtrlFile: () -> Unit,
    onAcceptRxFile: (String) -> Unit,
    onDeclineRxFile: (String) -> Unit,
    onCancelRxFile: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenShare: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Encrypted file transfers with automatic SHA-256 verification and explicit approval.",
            style = MaterialTheme.typography.bodySmall,
            color = LocalTouchBridgeColors.current.secondaryText,
        )

        val ctrlXfer = ctrlState.activeFileTransfer
        val rxXfer = rxState.activeFileTransfer

        if (ctrlState.sessionState.isConnected) {
            TouchBridgeSectionCard(
                title = "Send to ${ctrlState.activeSessionInfo?.peerDisplayName ?: "Receiver"}",
                subtitle = "Received files are saved to Downloads/TouchBridge.",
            ) {
                TouchBridgePrimaryButton(
                    text = "Choose file to send",
                    onClick = onSendFromController,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (ctrlXfer != null) {
                    KeyValueRow(label = "Transfer", value = "${ctrlXfer.fileName} (${ctrlXfer.progressPercent}%)")
                    KeyValueRow(label = "Status", value = ctrlXfer.statusReason ?: ctrlXfer.state.name)
                    if (ctrlXfer.awaitingConsent) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TouchBridgePrimaryButton(
                                text = "Accept File",
                                onClick = { onAcceptCtrlFile(ctrlXfer.transferId) },
                                modifier = Modifier.weight(1f),
                            )
                            TouchBridgeSecondaryButton(
                                text = "Decline",
                                onClick = { onDeclineCtrlFile(ctrlXfer.transferId) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else if (ctrlXfer.state == FileTransferControlState.PENDING || ctrlXfer.state == FileTransferControlState.TRANSFERRING) {
                        TouchBridgeSecondaryButton(
                            text = "Cancel Transfer",
                            onClick = onCancelCtrlFile,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        } else if (rxState.sessionState.isConnected) {
            TouchBridgeSectionCard(
                title = "Share with connected Controller",
                subtitle = "Received files are saved to Downloads/TouchBridge.",
            ) {
                TouchBridgePrimaryButton(
                    text = "Choose file to send",
                    onClick = onSendFromReceiver,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (rxXfer != null) {
                    KeyValueRow(label = "Transfer", value = "${rxXfer.fileName} (${rxXfer.progressPercent}%)")
                    KeyValueRow(label = "Status", value = rxXfer.statusReason ?: rxXfer.state.name)
                    if (rxXfer.awaitingConsent) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TouchBridgePrimaryButton(
                                text = "Accept File",
                                onClick = { onAcceptRxFile(rxXfer.transferId) },
                                modifier = Modifier.weight(1f),
                            )
                            TouchBridgeSecondaryButton(
                                text = "Decline",
                                onClick = { onDeclineRxFile(rxXfer.transferId) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else if (rxXfer.state == FileTransferControlState.PENDING || rxXfer.state == FileTransferControlState.TRANSFERRING) {
                        TouchBridgeSecondaryButton(
                            text = "Cancel Transfer",
                            onClick = onCancelRxFile,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        } else {
            TouchBridgeSectionCard(
                title = "Connect a device first",
                subtitle = "Connect in either Control or Share mode to send and receive files directly over local Wi-Fi.",
            ) {
                TouchBridgePrimaryButton(
                    text = "Connect a device",
                    onClick = onOpenDevices,
                    modifier = Modifier.fillMaxWidth(),
                )
                TouchBridgeSecondaryButton(
                    text = "Set up sharing",
                    onClick = onOpenShare,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun UnifiedSettingsScreen(
    ctrlState: ControllerUiState,
    rxState: ReceiverUiState,
    onUpdateTheme: (ThemeMode) -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onOpenPermissions: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
) {
    val semantic = LocalTouchBridgeColors.current
    var nameDraft by remember(ctrlState.settings.deviceDisplayName) {
        mutableStateOf(ctrlState.settings.deviceDisplayName)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TouchBridgeSectionCard(
            title = "Appearance",
            subtitle = "Choose your preferred TouchBridge Weave theme.",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    ThemeMode.SYSTEM to "System",
                    ThemeMode.DARK to "Dark",
                    ThemeMode.LIGHT to "Light",
                ).forEach { (mode, label) ->
                    val selected = ctrlState.settings.themeMode == mode
                    if (selected) {
                        TouchBridgePrimaryButton(
                            text = label,
                            onClick = { onUpdateTheme(mode) },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        TouchBridgeSecondaryButton(
                            text = label,
                            onClick = { onUpdateTheme(mode) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        TouchBridgeSectionCard(
            title = "Device Name",
            subtitle = "Shown to other devices when pairing.",
        ) {
            OutlinedTextField(
                value = nameDraft,
                onValueChange = { nameDraft = it },
                label = { Text("Display name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            TouchBridgeSecondaryButton(
                text = "Save Name",
                onClick = { onUpdateDeviceName(nameDraft.trim().ifBlank { ctrlState.settings.deviceDisplayName }) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        TouchBridgeSectionCard(
            title = "Permissions",
            subtitle = "Manage Accessibility and notification access for sharing this device.",
        ) {
            KeyValueRow(
                label = "Accessibility",
                value = if (rxState.readiness.isAccessibilityReady) "Active & Ready" else "Setup Needed",
                valueColor = if (rxState.readiness.isAccessibilityReady) semantic.connected else semantic.error,
            )
            KeyValueRow(
                label = "Notifications",
                value = if (rxState.readiness.notificationPermissionGranted) "Allowed" else "Off",
            )
            TouchBridgeSecondaryButton(
                text = "Manage Permissions",
                onClick = onOpenPermissions,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        TouchBridgeSectionCard(
            title = "Help & Diagnostics",
            subtitle = "Safe, redacted status info for troubleshooting.",
        ) {
            KeyValueRow(label = "App Version", value = BuildConfig.VERSION_NAME)
            KeyValueRow(label = "Package", value = BuildConfig.APPLICATION_ID)
            KeyValueRow(
                label = "Network",
                value = if (ctrlState.networkSnapshot.isLocalNetworkAvailable) {
                    ctrlState.networkSnapshot.transportLabel
                } else {
                    "Offline"
                },
                valueColor = if (ctrlState.networkSnapshot.isLocalNetworkAvailable) semantic.connected else semantic.error,
            )
            if (ctrlState.localShortFingerprint.isNotBlank()) {
                KeyValueRow(label = "Device ID", value = ctrlState.localShortFingerprint)
            }
            TouchBridgeSecondaryButton(
                text = "Refresh Status",
                onClick = onRefreshDiagnostics,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
