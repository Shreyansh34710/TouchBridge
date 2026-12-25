package com.touchbridge.app.core.storage

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.core.model.UserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun defaults_areReturnedWhenPreferencesAreEmpty() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + Job())
        try {
            val file = File(tempFolder.root, "defaults.preferences_pb")
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file },
            )
            val repo = SettingsRepository(dataStore, defaultDeviceName = "Galaxy A07")

            val loaded = repo.settings.first()
            assertEquals(ThemeMode.SYSTEM, loaded.themeMode)
            assertEquals("Galaxy A07", loaded.deviceDisplayName)
            assertFalse(loaded.onboardingCompleted)
            assertEquals(1.0f, loaded.touchpadSensitivity, 0.001f)
            assertTrue(loaded.hapticFeedbackEnabled)
            assertEquals(StreamQualityPreset.BALANCED_720P, loaded.preferredStreamQuality)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun settings_persistAcrossRepositoryRecreations() = runBlocking {
        val file = File(tempFolder.root, "persist.preferences_pb")

        val scope1 = CoroutineScope(Dispatchers.IO + Job())
        val ds1 = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope1,
            produceFile = { file },
        )
        val repo1 = SettingsRepository(ds1, defaultDeviceName = "Tablet")
        repo1.updateThemeMode(ThemeMode.DARK)
        repo1.updateDeviceDisplayName("My Galaxy Tab A8")
        repo1.setOnboardingCompleted(true)
        repo1.updateTouchpadSensitivity(2.2f)
        repo1.updateHapticFeedback(false)
        repo1.updatePreferredStreamQuality(StreamQualityPreset.HIGH_1080P)
        scope1.cancel()

        val scope2 = CoroutineScope(Dispatchers.IO + Job())
        try {
            val ds2 = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope2,
                produceFile = { file },
            )
            val repo2 = SettingsRepository(ds2, defaultDeviceName = "Tablet")
            val reloaded = repo2.settings.first()

            assertEquals(ThemeMode.DARK, reloaded.themeMode)
            assertEquals("My Galaxy Tab A8", reloaded.deviceDisplayName)
            assertTrue(reloaded.onboardingCompleted)
            assertEquals(2.2f, reloaded.touchpadSensitivity, 0.001f)
            assertFalse(reloaded.hapticFeedbackEnabled)
            assertEquals(StreamQualityPreset.HIGH_1080P, reloaded.preferredStreamQuality)
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun invalidValuesAndCorruptedDataStore_recoverGracefullyToDefaults() = runBlocking {
        val file = File(tempFolder.root, "corrupt.preferences_pb")
        file.writeBytes(byteArrayOf(0x01, 0x02, 0x7F, -0x10, 0x55))

        val scope = CoroutineScope(Dispatchers.IO + Job())
        try {
            val ds = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file },
            )
            val repo = SettingsRepository(ds, defaultDeviceName = "Fallback Device")

            val recovered = repo.settings.first()
            assertEquals(ThemeMode.SYSTEM, recovered.themeMode)
            assertEquals("Fallback Device", recovered.deviceDisplayName)

            // Inject invalid enum strings and non-finite/out-of-range float directly
            ds.edit { prefs ->
                prefs[SettingsRepository.KEY_THEME_MODE] = "NEON_INVALID"
                prefs[SettingsRepository.KEY_PREFERRED_STREAM_QUALITY] = "8K_ULTRA"
                prefs[SettingsRepository.KEY_TOUCHPAD_SENSITIVITY] = Float.NaN
                prefs[SettingsRepository.KEY_DEVICE_DISPLAY_NAME] = "   \n\t  "
            }

            val sanitized = repo.settings.first()
            assertEquals(ThemeMode.SYSTEM, sanitized.themeMode)
            assertEquals(StreamQualityPreset.BALANCED_720P, sanitized.preferredStreamQuality)
            assertEquals(UserSettings.DEFAULT_TOUCHPAD_SENSITIVITY, sanitized.touchpadSensitivity, 0.001f)
            assertEquals("Fallback Device", sanitized.deviceDisplayName)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sanitizer_clampsSensitivityAndDeviceNameLength() {
        assertEquals(0.5f, SettingsSanitizer.sanitizeSensitivity(-10f), 0.001f)
        assertEquals(3.0f, SettingsSanitizer.sanitizeSensitivity(15f), 0.001f)
        assertEquals(1.0f, SettingsSanitizer.sanitizeSensitivity(Float.POSITIVE_INFINITY), 0.001f)

        val longName = "A".repeat(80)
        assertEquals(UserSettings.MAX_DEVICE_NAME_LENGTH, SettingsSanitizer.sanitizeDeviceName(longName).length)
    }
}
