package com.touchbridge.app.receiver

object ReceiverRoutes {
    const val ONBOARDING = "receiver/onboarding"
    const val HOME = "receiver/home"
    const val PERMISSIONS = "receiver/permissions"
    const val SETTINGS = "receiver/settings"

    val topLevelRoutes = setOf(HOME, PERMISSIONS, SETTINGS)
}
