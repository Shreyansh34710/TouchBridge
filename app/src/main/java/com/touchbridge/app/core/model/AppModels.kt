package com.touchbridge.app.core.model

enum class AppRole(val displayTitle: String) {
    CONTROLLER("Controller"),
    RECEIVER("Receiver"),
    DIAGNOSTIC("Diagnostics"),
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light"),
}

enum class StreamQualityPreset(val label: String, val detail: String) {
    LOW_480P("480p", "Lower bandwidth (active in M4)"),
    BALANCED_720P("720p", "Balanced default (active in M4)"),
    HIGH_1080P("1080p", "Higher detail (active in M4)"),
}

enum class StatusTone {
    NEUTRAL,
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val deviceDisplayName: String = DEFAULT_DEVICE_NAME,
    val onboardingCompleted: Boolean = false,
    val touchpadSensitivity: Float = DEFAULT_TOUCHPAD_SENSITIVITY,
    val hapticFeedbackEnabled: Boolean = true,
    val preferredStreamQuality: StreamQualityPreset = StreamQualityPreset.BALANCED_720P,
) {
    companion object {
        const val DEFAULT_DEVICE_NAME = "TouchBridge Device"
        const val MAX_DEVICE_NAME_LENGTH = 40
        const val MIN_TOUCHPAD_SENSITIVITY = 0.5f
        const val MAX_TOUCHPAD_SENSITIVITY = 3.0f
        const val DEFAULT_TOUCHPAD_SENSITIVITY = 1.0f
    }
}
