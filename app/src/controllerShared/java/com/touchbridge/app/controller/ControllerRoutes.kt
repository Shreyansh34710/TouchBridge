package com.touchbridge.app.controller

object ControllerRoutes {
    const val ONBOARDING = "controller/onboarding"
    const val HOME = "controller/home"
    const val DEVICES = "controller/devices"
    const val SETTINGS = "controller/settings"
    const val TOUCHPAD = "controller/touchpad"
    const val LIVE_SCREEN = "controller/live_screen"
    const val SMART_REMOTE = "controller/smart_remote"

    val topLevelRoutes = setOf(HOME, DEVICES, SETTINGS)
}
