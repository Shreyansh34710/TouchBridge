package com.touchbridge.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.touchbridge.app.flavor.FlavorRoot

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val settingsRepository = (application as TouchBridgeApplication).settingsRepository
        setContent {
            FlavorRoot(settingsRepository = settingsRepository)
        }
    }
}
