package com.touchbridge.app

import android.os.Build
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.touchbridge.app.core.security.AndroidKeyStoreAesGcmCipher
import com.touchbridge.app.core.security.AndroidKeyStoreIdentityProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

class ControllerUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun controllerFlow_m2DevicesNavigationAndM3ControlsDisabledWhileDisconnected() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Continue to Controller").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithText("Not Connected (Idle)").fetchSemanticsNodes().isNotEmpty()
        }

        if (composeRule.onAllNodesWithText("Continue to Controller").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithText("Continue to Controller").performScrollTo().performClick()
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Not Connected (Idle)").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("TouchBridge Controller").assertIsDisplayed()
        composeRule.onNodeWithText("Not Connected (Idle)").performScrollTo().assertIsDisplayed()

        // M3 remote controls stay disabled
        composeRule.onNodeWithText("Touchpad").performScrollTo().performClick()
        composeRule.onNodeWithText("Touchpad Disabled (Not Connected)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Left Click").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText("Back").performScrollTo().assertIsNotEnabled()

        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithText("Control Modes").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("Smart Remote").performScrollTo().performClick()
        composeRule.onNodeWithText("Vol +").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText("Play / Pause").performScrollTo().assertIsNotEnabled()

        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

        // M2 Devices tab exposes active discovery, QR scan, manual IP fallback, and trusted list
        composeRule.onNodeWithText("Devices").performClick()
        composeRule.onNodeWithText("Nearby Receivers (NSD)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Scan for Receivers").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithText("Scan Receiver QR Code").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithText("Manual Connection (LAN IP & Port)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Trusted Devices").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Dark").performScrollTo().performClick()
        composeRule.onNodeWithText("com.touchbridge.controller").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun androidKeyStoreKeys_verifySecurityLevel() {
        val ecAlias = "touchbridge_identity_controller_v2"
        val aesAlias = "touchbridge_store_controller"
        val provider = AndroidKeyStoreIdentityProvider(ecAlias)
        provider.getOrCreateIdentity()
        val cipher = AndroidKeyStoreAesGcmCipher(aesAlias)
        val roundtrip = cipher.decrypt(cipher.encrypt("probe".toByteArray()))
        assertEquals("probe", String(roundtrip))

        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val ecKey = ks.getKey(ecAlias, null) as PrivateKey
        val aesKey = ks.getKey(aesAlias, null) as SecretKey
        val ecInfo = KeyFactory.getInstance("EC", "AndroidKeyStore").getKeySpec(ecKey, KeyInfo::class.java)
        val aesInfo = SecretKeyFactory.getInstance("AES", "AndroidKeyStore").getKeySpec(aesKey, KeyInfo::class.java) as KeyInfo

        val report = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val ecLevel = (ecInfo as KeyInfo).securityLevel
            val aesLevel = aesInfo.securityLevel
            val msg = "Device=${Build.MODEL} API=${Build.VERSION.SDK_INT} EC=$ecLevel(${securityLabel(ecLevel)}) AES=$aesLevel(${securityLabel(aesLevel)})"
            assertTrue("Expected hardware-backed EC key, got $msg", ecLevel != KeyProperties.SECURITY_LEVEL_SOFTWARE)
            assertTrue("Expected hardware-backed AES key, got $msg", aesLevel != KeyProperties.SECURITY_LEVEL_SOFTWARE)
            msg
        } else {
            @Suppress("DEPRECATION")
            val ecHw = (ecInfo as KeyInfo).isInsideSecureHardware
            @Suppress("DEPRECATION")
            val aesHw = aesInfo.isInsideSecureHardware
            val msg = "Device=${Build.MODEL} API=${Build.VERSION.SDK_INT} EC_HW=$ecHw AES_HW=$aesHw"
            assertTrue("Expected hardware-backed EC key, got $msg", ecHw)
            assertTrue("Expected hardware-backed AES key, got $msg", aesHw)
            msg
        }
        Log.i("TouchBridgeKeystore", report)
    }

    private fun securityLabel(level: Int): String = when (level) {
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
        KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "UNKNOWN_SECURE"
        else -> "UNKNOWN($level)"
    }
}
