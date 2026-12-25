package com.touchbridge.app.flavor

import android.app.Application
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.touchbridge.app.controller.ControllerRoutes
import com.touchbridge.app.controller.ControllerViewModel
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.storage.SettingsRepository
import com.touchbridge.app.ui.components.LoadingStatePanel
import com.touchbridge.app.ui.components.NavDestinationItem
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgeAdaptiveScaffold
import com.touchbridge.app.ui.components.TouchBridgeTopBar
import com.touchbridge.app.ui.navigation.navigateSingleTop
import com.touchbridge.app.ui.navigation.navigateToTopLevelTab
import com.touchbridge.app.ui.screens.ControllerDevicesScreen
import com.touchbridge.app.ui.screens.ControllerHomeScreen
import com.touchbridge.app.ui.screens.ControllerLiveScreen
import com.touchbridge.app.ui.screens.ControllerOnboardingScreen
import com.touchbridge.app.ui.screens.ControllerSettingsScreen
import com.touchbridge.app.ui.screens.ControllerSmartRemoteScreen
import com.touchbridge.app.ui.screens.ControllerTouchpadScreen
import com.touchbridge.app.ui.theme.TouchBridgeTheme
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
fun FlavorRoot(settingsRepository: SettingsRepository) {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    val viewModel: ControllerViewModel = viewModel(
        factory = ControllerViewModel.Factory(application, settingsRepository)
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val qrScannerLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) {
            viewModel.pairFromQrPayload(contents)
        } else {
            Toast.makeText(context, "QR scan cancelled.", Toast.LENGTH_SHORT).show()
        }
    }

    val controllerFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.sendPickedFile(uri)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshLocalNetwork()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    TouchBridgeTheme(themeMode = state.settings.themeMode) {
        if (!state.settingsLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
            ) {
                LoadingStatePanel(message = "Loading TouchBridge Controller...")
            }
            return@TouchBridgeTheme
        }

        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route

        if (!state.settings.onboardingCompleted) {
            ControllerOnboardingScreen(
                initialDeviceName = state.settings.deviceDisplayName,
                onContinue = { chosenName ->
                    viewModel.completeOnboarding(chosenName)
                },
            )
            return@TouchBridgeTheme
        }

        val navItems = listOf(
            NavDestinationItem(
                route = ControllerRoutes.HOME,
                label = "Home",
                icon = Icons.Rounded.Home,
                contentDescription = "Controller Home",
            ),
            NavDestinationItem(
                route = ControllerRoutes.DEVICES,
                label = "Devices",
                icon = Icons.Rounded.Search,
                contentDescription = "Devices and Pairing",
            ),
            NavDestinationItem(
                route = ControllerRoutes.SETTINGS,
                label = "Settings",
                icon = Icons.Rounded.Settings,
                contentDescription = "Controller Settings",
            ),
        )

        val isTopLevel = currentRoute == null || currentRoute in ControllerRoutes.topLevelRoutes
        val topBarTitle = when (currentRoute) {
            ControllerRoutes.DEVICES -> "Devices"
            ControllerRoutes.SETTINGS -> "Settings"
            ControllerRoutes.TOUCHPAD -> "Touchpad"
            ControllerRoutes.LIVE_SCREEN -> "Live Screen"
            ControllerRoutes.SMART_REMOTE -> "Smart Remote"
            else -> "TouchBridge Controller"
        }

        TouchBridgeAdaptiveScaffold(
            destinations = navItems,
            currentRoute = currentRoute,
            onSelectDestination = { route ->
                viewModel.clearNotice()
                navController.navigateToTopLevelTab(route)
            },
            showNavigation = isTopLevel,
            topBar = {
                TouchBridgeTopBar(
                    title = topBarTitle,
                    subtitle = if (isTopLevel) state.settings.deviceDisplayName else "Controller Mode",
                    canNavigateBack = !isTopLevel,
                    onNavigateBack = { navController.popBackStack() },
                    trailingContent = {
                        StatusBadge(
                            label = if (state.sessionState.isConnected) "Connected" else "Not Connected",
                            tone = if (state.sessionState.isConnected) StatusTone.SUCCESS else StatusTone.NEUTRAL,
                        )
                    },
                )
            },
        ) { innerPadding, _ ->
            NavHost(
                navController = navController,
                startDestination = ControllerRoutes.HOME,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(ControllerRoutes.HOME) {
                    ControllerHomeScreen(
                        state = state,
                        onOpenDevices = { navController.navigateToTopLevelTab(ControllerRoutes.DEVICES) },
                        onOpenTouchpad = { navController.navigateSingleTop(ControllerRoutes.TOUCHPAD) },
                        onOpenLiveScreen = { navController.navigateSingleTop(ControllerRoutes.LIVE_SCREEN) },
                        onOpenSmartRemote = { navController.navigateSingleTop(ControllerRoutes.SMART_REMOTE) },
                        onOpenSettings = { navController.navigateToTopLevelTab(ControllerRoutes.SETTINGS) },
                        onDisconnect = viewModel::disconnectSession,
                        onConnectTrustedPeer = { peer -> viewModel.connectTrustedPeer(peer) },
                    )
                }
                composable(ControllerRoutes.DEVICES) {
                    ControllerDevicesScreen(
                        state = state,
                        onRefreshNetwork = viewModel::refreshLocalNetwork,
                        onStartScan = viewModel::startDiscovery,
                        onStopScan = viewModel::stopDiscovery,
                        onLaunchQrScanner = {
                            val opts = ScanOptions().apply {
                                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                setPrompt("Scan TouchBridge Receiver QR code")
                                setBeepEnabled(false)
                                setOrientationLocked(true)
                            }
                            qrScannerLauncher.launch(opts)
                        },
                        onPairPayload = viewModel::pairFromQrPayload,
                        onConnectManual = viewModel::connectManualEndpoint,
                        onConnectDiscovered = viewModel::connectToDiscoveredReceiver,
                        onConnectTrusted = viewModel::connectTrustedPeer,
                        onDisconnect = viewModel::disconnectSession,
                        onForgetTrusted = viewModel::forgetTrustedPeer,
                        onDismissNotice = viewModel::clearNotice,
                    )
                }
                composable(ControllerRoutes.SETTINGS) {
                    ControllerSettingsScreen(
                        state = state,
                        onSelectTheme = viewModel::updateThemeMode,
                        onSaveDeviceName = viewModel::updateDeviceDisplayName,
                        onSensitivityChange = viewModel::updateTouchpadSensitivity,
                        onHapticChange = viewModel::updateHapticFeedback,
                        onStreamQualityChange = viewModel::updatePreferredStreamQuality,
                        onReplayOnboarding = viewModel::replayOnboarding,
                    )
                }
                composable(ControllerRoutes.TOUCHPAD) {
                    ControllerTouchpadScreen(
                        state = state,
                        onOpenSettings = { navController.navigateToTopLevelTab(ControllerRoutes.SETTINGS) },
                        onDisconnect = viewModel::disconnectSession,
                        onDismissNotice = viewModel::clearNotice,
                        onSensitivityChange = viewModel::updateTouchpadSensitivity,
                        onPointerMove = viewModel::sendPointerMove,
                        onTap = viewModel::sendTap,
                        onDoubleTap = viewModel::sendDoubleTap,
                        onLongPress = viewModel::sendLongPress,
                        onDragStart = viewModel::sendDragStart,
                        onDragEnd = viewModel::sendDragEnd,
                        onScroll = viewModel::sendScroll,
                        onSwipe = viewModel::sendSwipe,
                        onNavBack = viewModel::sendNavBack,
                        onNavHome = viewModel::sendNavHome,
                        onNavRecents = viewModel::sendNavRecents,
                        onCancelGestures = viewModel::cancelRemoteGestures,
                    )
                }
                composable(ControllerRoutes.LIVE_SCREEN) {
                    ControllerLiveScreen(
                        state = state,
                        onOpenDevices = { navController.navigateToTopLevelTab(ControllerRoutes.DEVICES) },
                        onOpenSettings = { navController.navigateToTopLevelTab(ControllerRoutes.SETTINGS) },
                        framesFlow = viewModel.incomingMediaFrames,
                        initialCodecConfig = viewModel::latestMediaCodecConfig,
                        onRequestStream = viewModel::requestLiveStream,
                        onStopStream = viewModel::stopLiveStream,
                        onRequestKeyframe = viewModel::requestStreamKeyframe,
                        onSelectQuality = viewModel::changeLiveStreamQuality,
                        onTapAtNorm = viewModel::sendTapAtNorm,
                        onLongPressAtNorm = viewModel::sendLongPressAtNorm,
                        onDragStartAtNorm = viewModel::sendDragStartAtNorm,
                        onDragMoveDelta = { dx, dy -> viewModel.sendPointerMove(dx, dy, isDrag = true) },
                        onDragEnd = viewModel::sendDragEnd,
                        onSendText = viewModel::sendSupportedText,
                        onNavBack = viewModel::sendNavBack,
                        onNavHome = viewModel::sendNavHome,
                        onNavRecents = viewModel::sendNavRecents,
                    )
                }
                composable(ControllerRoutes.SMART_REMOTE) {
                    ControllerSmartRemoteScreen(
                        state = state,
                        onNavBack = viewModel::sendNavBack,
                        onNavHome = viewModel::sendNavHome,
                        onNavRecents = viewModel::sendNavRecents,
                        onScroll = viewModel::sendScroll,
                        onVolumeDown = viewModel::sendVolumeDown,
                        onVolumeMute = viewModel::sendVolumeMute,
                        onVolumeUp = viewModel::sendVolumeUp,
                        onMediaPrevious = viewModel::sendMediaPrevious,
                        onMediaPlayPause = viewModel::sendMediaPlayPause,
                        onMediaNext = viewModel::sendMediaNext,
                        onSendText = viewModel::sendSupportedText,
                        onPickAndSendFile = { controllerFilePicker.launch(arrayOf("*/*")) },
                        onAcceptIncomingFile = { id -> viewModel.respondToIncomingFile(id, true) },
                        onDeclineIncomingFile = { id -> viewModel.respondToIncomingFile(id, false) },
                        onCancelFileTransfer = viewModel::cancelFileTransfer,
                    )
                }
            }
        }
    }
}
