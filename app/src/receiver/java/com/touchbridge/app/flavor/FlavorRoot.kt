package com.touchbridge.app.flavor

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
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
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.storage.SettingsRepository
import com.touchbridge.app.permissions.PermissionHelper
import com.touchbridge.app.receiver.ReceiverRoutes
import com.touchbridge.app.receiver.ReceiverViewModel
import com.touchbridge.app.ui.components.LoadingStatePanel
import com.touchbridge.app.ui.components.NavDestinationItem
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgeAdaptiveScaffold
import com.touchbridge.app.ui.components.TouchBridgeTopBar
import com.touchbridge.app.ui.navigation.navigateToTopLevelTab
import com.touchbridge.app.ui.screens.ReceiverHomeScreen
import com.touchbridge.app.ui.screens.ReceiverOnboardingScreen
import com.touchbridge.app.ui.screens.ReceiverPermissionsScreen
import com.touchbridge.app.ui.screens.ReceiverSettingsScreen
import com.touchbridge.app.ui.theme.TouchBridgeTheme

@Composable
fun FlavorRoot(settingsRepository: SettingsRepository) {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    val viewModel: ReceiverViewModel = viewModel(
        factory = ReceiverViewModel.Factory(application, settingsRepository)
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onNotificationPermissionResult(granted)
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.onMediaProjectionConsentResult(result.resultCode, result.data)
    }

    val receiverFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.sendPickedFileToController(uri)
        }
    }

    val launchScreenShareConsent = {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm != null) {
            mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
        } else {
            Toast.makeText(context, "MediaProjection unavailable on this device.", Toast.LENGTH_LONG).show()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshReadinessFromOs()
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
                LoadingStatePanel(message = "Loading TouchBridge Receiver...")
            }
            return@TouchBridgeTheme
        }

        if (!state.settings.onboardingCompleted) {
            ReceiverOnboardingScreen(
                initialDeviceName = state.settings.deviceDisplayName,
                onContinue = { chosenName ->
                    viewModel.completeOnboarding(chosenName)
                },
            )
            return@TouchBridgeTheme
        }

        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route

        val navItems = listOf(
            NavDestinationItem(
                route = ReceiverRoutes.HOME,
                label = "Home",
                icon = Icons.Rounded.Home,
                contentDescription = "Receiver Home",
            ),
            NavDestinationItem(
                route = ReceiverRoutes.PERMISSIONS,
                label = "Permissions",
                icon = Icons.Rounded.Lock,
                contentDescription = "Receiver Permissions",
            ),
            NavDestinationItem(
                route = ReceiverRoutes.SETTINGS,
                label = "Settings",
                icon = Icons.Rounded.Settings,
                contentDescription = "Receiver Settings",
            ),
        )

        val topBarTitle = when (currentRoute) {
            ReceiverRoutes.PERMISSIONS -> "Permissions"
            ReceiverRoutes.SETTINGS -> "Settings"
            else -> "TouchBridge Receiver"
        }

        TouchBridgeAdaptiveScaffold(
            destinations = navItems,
            currentRoute = currentRoute,
            onSelectDestination = { route ->
                viewModel.clearNotice()
                navController.navigateToTopLevelTab(route)
            },
            showNavigation = true,
            topBar = {
                TouchBridgeTopBar(
                    title = topBarTitle,
                    subtitle = state.settings.deviceDisplayName,
                    trailingContent = {
                        StatusBadge(
                            label = if (state.sessionState.isConnected) "Connected" else "Idle",
                            tone = if (state.sessionState.isConnected) StatusTone.SUCCESS else StatusTone.NEUTRAL,
                        )
                    },
                )
            },
        ) { innerPadding, isWideLayout ->
            NavHost(
                navController = navController,
                startDestination = ReceiverRoutes.HOME,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(ReceiverRoutes.HOME) {
                    ReceiverHomeScreen(
                        state = state,
                        isWideLayout = isWideLayout,
                        onRefreshStatus = viewModel::refreshReadinessFromOs,
                        onOpenPermissions = { navController.navigateToTopLevelTab(ReceiverRoutes.PERMISSIONS) },
                        onStartAvailability = viewModel::startAvailability,
                        onStopAvailability = viewModel::stopAvailability,
                        onStartPairing = viewModel::startPairingSession,
                        onCancelPairing = viewModel::cancelPairingSession,
                        onApprovePairing = viewModel::approveIncomingPairing,
                        onRejectPairing = viewModel::rejectIncomingPairing,
                        onAuthorizeRemoteControl = viewModel::authorizeRemoteControl,
                        onStopRemoteControl = viewModel::stopRemoteControl,
                        onStartScreenStream = launchScreenShareConsent,
                        onStopScreenStream = viewModel::stopScreenStream,
                        onDeclineScreenStream = viewModel::declinePendingStreamRequest,
                        onSendFileToController = { receiverFilePicker.launch(arrayOf("*/*")) },
                        onAcceptIncomingFile = { id -> viewModel.respondToIncomingFile(id, true) },
                        onDeclineIncomingFile = { id -> viewModel.respondToIncomingFile(id, false) },
                        onCancelFileTransfer = viewModel::cancelFileTransfer,
                        onDisconnectController = viewModel::disconnectActiveController,
                        onRevokeController = viewModel::revokeTrustedController,
                        onForgetController = viewModel::forgetTrustedController,
                        onDismissNotice = viewModel::clearNotice,
                    )
                }
                composable(ReceiverRoutes.PERMISSIONS) {
                    ReceiverPermissionsScreen(
                        state = state,
                        onOpenAccessibilitySettings = {
                            try {
                                context.startActivity(PermissionHelper.buildAccessibilitySettingsIntent())
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(
                                    context,
                                    "Unable to open Accessibility Settings.",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        },
                        onOpenAppInfoSettings = {
                            try {
                                context.startActivity(PermissionHelper.buildAppDetailsSettingsIntent(context))
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(
                                    context,
                                    "Unable to open App Info Settings.",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        },
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onRefreshStatus = viewModel::refreshReadinessFromOs,
                    )
                }
                composable(ReceiverRoutes.SETTINGS) {
                    ReceiverSettingsScreen(
                        state = state,
                        onSelectTheme = viewModel::updateThemeMode,
                        onSaveDeviceName = viewModel::updateDeviceDisplayName,
                        onStreamQualityChange = viewModel::updatePreferredStreamQuality,
                        onOpenPermissions = { navController.navigateToTopLevelTab(ReceiverRoutes.PERMISSIONS) },
                        onReplayOnboarding = viewModel::replayOnboarding,
                    )
                }
            }
        }
    }
}
