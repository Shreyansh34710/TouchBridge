package com.touchbridge.app.controller

import android.app.Application
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.model.ThemeMode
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
class ControllerViewModelTest {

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
    fun controllerViewModel_startsDisconnectedAndPersistsSettings() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = storeScope,
            produceFile = { File(tempFolder.root, "controller_vm.preferences_pb") },
        )
        val repo = SettingsRepository(dataStore, defaultDeviceName = "Galaxy A07")
        val vm = ControllerViewModel(Application(), repo)

        assertTrue(vm.uiState.value.settingsLoaded)
        assertFalse(vm.uiState.value.sessionState.isConnected)
        assertFalse(vm.uiState.value.settings.onboardingCompleted)

        vm.completeOnboarding("My A07")
        vm.updateThemeMode(ThemeMode.DARK)
        vm.updateTouchpadSensitivity(1.8f)
        vm.updateHapticFeedback(false)
        vm.updatePreferredStreamQuality(StreamQualityPreset.LOW_480P)

        val updated = vm.uiState.value
        assertTrue(updated.settings.onboardingCompleted)
        assertEquals("My A07", updated.settings.deviceDisplayName)
        assertEquals(ThemeMode.DARK, updated.settings.themeMode)
        assertEquals(1.8f, updated.settings.touchpadSensitivity, 0.001f)
        assertFalse(updated.settings.hapticFeedbackEnabled)
        assertEquals(StreamQualityPreset.LOW_480P, updated.settings.preferredStreamQuality)
        assertFalse(updated.sessionState.isConnected)
    }

    @Test
    fun scaleSensitivityDelta_scalesClampsAndHandlesNonFinite() {
        assertEquals(0.25f, ControllerViewModel.scaleSensitivityDelta(0.1f, 2.5f), 0.001f)
        assertEquals(1.0f, ControllerViewModel.scaleSensitivityDelta(0.8f, 3.0f), 0.001f)
        assertEquals(0f, ControllerViewModel.scaleSensitivityDelta(Float.NaN, 1.5f), 0.001f)
        assertEquals(0f, ControllerViewModel.scaleSensitivityDelta(0.2f, Float.POSITIVE_INFINITY), 0.001f)
    }
}
