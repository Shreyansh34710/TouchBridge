package com.touchbridge.app.core.storage

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.core.model.UserSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

object SettingsSanitizer {

    fun sanitizeDeviceName(raw: String?, fallback: String = UserSettings.DEFAULT_DEVICE_NAME): String {
        val safeFallback = fallback
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(UserSettings.MAX_DEVICE_NAME_LENGTH)
            ?.ifEmpty { UserSettings.DEFAULT_DEVICE_NAME }
            ?: UserSettings.DEFAULT_DEVICE_NAME

        val cleaned = raw
            ?.replace(Regex("[\\p{Cntrl}]"), "")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(UserSettings.MAX_DEVICE_NAME_LENGTH)

        return if (cleaned.isNullOrEmpty()) safeFallback else cleaned
    }

    fun sanitizeSensitivity(value: Float?): Float {
        if (value == null || !value.isFinite()) {
            return UserSettings.DEFAULT_TOUCHPAD_SENSITIVITY
        }
        return value.coerceIn(
            UserSettings.MIN_TOUCHPAD_SENSITIVITY,
            UserSettings.MAX_TOUCHPAD_SENSITIVITY,
        )
    }

    fun parseThemeMode(raw: String?): ThemeMode {
        if (raw.isNullOrBlank()) return ThemeMode.SYSTEM
        return ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM
    }

    fun parseStreamQuality(raw: String?): StreamQualityPreset {
        if (raw.isNullOrBlank()) return StreamQualityPreset.BALANCED_720P
        return StreamQualityPreset.entries.firstOrNull { it.name == raw }
            ?: StreamQualityPreset.BALANCED_720P
    }
}

/**
 * DataStore-backed repository for non-sensitive UI & user preferences.
 * Never stores active session state, MediaProjection tokens, secrets, screen content, or OS permissions.
 */
class SettingsRepository(
    private val dataStore: DataStore<Preferences>,
    defaultDeviceName: String = UserSettings.DEFAULT_DEVICE_NAME,
) {
    private val sanitizedDefaultName = SettingsSanitizer.sanitizeDeviceName(
        raw = defaultDeviceName,
        fallback = UserSettings.DEFAULT_DEVICE_NAME,
    )

    val settings: Flow<UserSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            UserSettings(
                themeMode = SettingsSanitizer.parseThemeMode(prefs[KEY_THEME_MODE]),
                deviceDisplayName = SettingsSanitizer.sanitizeDeviceName(
                    raw = prefs[KEY_DEVICE_DISPLAY_NAME],
                    fallback = sanitizedDefaultName,
                ),
                onboardingCompleted = prefs[KEY_ONBOARDING_COMPLETED] ?: false,
                touchpadSensitivity = SettingsSanitizer.sanitizeSensitivity(
                    prefs[KEY_TOUCHPAD_SENSITIVITY]
                ),
                hapticFeedbackEnabled = prefs[KEY_HAPTIC_FEEDBACK] ?: true,
                preferredStreamQuality = SettingsSanitizer.parseStreamQuality(
                    prefs[KEY_PREFERRED_STREAM_QUALITY]
                ),
            )
        }

    suspend fun updateThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun updateDeviceDisplayName(name: String) {
        val sanitized = SettingsSanitizer.sanitizeDeviceName(name, sanitizedDefaultName)
        dataStore.edit { prefs ->
            prefs[KEY_DEVICE_DISPLAY_NAME] = sanitized
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun updateTouchpadSensitivity(sensitivity: Float) {
        val sanitized = SettingsSanitizer.sanitizeSensitivity(sensitivity)
        dataStore.edit { prefs ->
            prefs[KEY_TOUCHPAD_SENSITIVITY] = sanitized
        }
    }

    suspend fun updateHapticFeedback(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_HAPTIC_FEEDBACK] = enabled
        }
    }

    suspend fun updatePreferredStreamQuality(preset: StreamQualityPreset) {
        dataStore.edit { prefs ->
            prefs[KEY_PREFERRED_STREAM_QUALITY] = preset.name
        }
    }

    companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_DEVICE_DISPLAY_NAME = stringPreferencesKey("device_display_name")
        val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val KEY_TOUCHPAD_SENSITIVITY = floatPreferencesKey("touchpad_sensitivity")
        val KEY_HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback_enabled")
        val KEY_PREFERRED_STREAM_QUALITY = stringPreferencesKey("preferred_stream_quality")

        fun create(context: Context): SettingsRepository {
            val appContext = context.applicationContext
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { appContext.preferencesDataStoreFile("touchbridge_settings") },
            )
            val defaultName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            return SettingsRepository(dataStore = dataStore, defaultDeviceName = defaultName)
        }
    }
}
