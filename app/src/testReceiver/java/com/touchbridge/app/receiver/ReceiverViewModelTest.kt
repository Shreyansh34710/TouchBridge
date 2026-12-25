package com.touchbridge.app.receiver

import android.app.Application
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.core.network.LocalNetworkSnapshot
import com.touchbridge.app.core.storage.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ReceiverViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var storeScope: CoroutineScope

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        storeScope = CoroutineScope(testDispatcher + Job())
    }

    @After
    fun tearDown() {
        storeScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun receiverViewModel_tracksDeniedNotificationsAndRemainsDisconnected() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = storeScope,
            produceFile = { File(tempFolder.root, "receiver_vm.preferences_pb") },
        )
        val repo = SettingsRepository(dataStore, defaultDeviceName = "Galaxy Tab A8")
        var notificationGranted = false
        val vm = ReceiverViewModel(
            application = Application(),
            settingsRepository = repo,
            isAccessibilityEnabledInSettings = { true },
            isNotificationGranted = { notificationGranted },
            networkSnapshotProvider = {
                LocalNetworkSnapshot(
                    isLocalNetworkAvailable = true,
                    transportLabel = "Wi-Fi connected",
                    ipv4Addresses = listOf("wlan0: 192.168.1.40"),
                )
            },
        )

        assertTrue(vm.uiState.value.settingsLoaded)
        assertTrue(vm.uiState.value.readiness.accessibilityEnabledInSettings)
        assertTrue(vm.uiState.value.readiness.localNetworkAvailable)
        assertFalse(vm.uiState.value.readiness.notificationPermissionGranted)
        assertFalse(vm.uiState.value.sessionState.isConnected)

        vm.onNotificationPermissionResult(granted = false)
        assertTrue(vm.uiState.value.notificationDeniedInSession)

        notificationGranted = true
        vm.onNotificationPermissionResult(granted = true)
        assertFalse(vm.uiState.value.notificationDeniedInSession)
        assertTrue(vm.uiState.value.readiness.notificationPermissionGranted)

        vm.completeOnboarding("Study Tablet")
        vm.updateThemeMode(ThemeMode.LIGHT)

        assertTrue(vm.uiState.value.settings.onboardingCompleted)
        assertEquals("Study Tablet", vm.uiState.value.settings.deviceDisplayName)
        assertEquals(ThemeMode.LIGHT, vm.uiState.value.settings.themeMode)
        assertFalse(vm.uiState.value.sessionState.isConnected)
    }
}
