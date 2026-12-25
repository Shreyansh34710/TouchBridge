package com.touchbridge.app

import android.app.Application
import com.touchbridge.app.core.storage.SettingsRepository

class TouchBridgeApplication : Application() {
    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository.create(this)
    }
}
