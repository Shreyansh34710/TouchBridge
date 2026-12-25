package com.touchbridge.app

import android.os.Build
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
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

class ReceiverUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun receiverFlow_m2SessionControlsReadinessSeparationAndSettingsWork() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Continue to Receiver").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithText("Start Receiver Availability").fetchSemanticsNodes().isNotEmpty()
        }

        if (composeRule.onAllNodesWithText("Continue to Receiver").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithText("Continue to Receiver").performScrollTo().performClick()
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Start Receiver Availability").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("TouchBridge Receiver").assertIsDisplayed()
        composeRule.onNodeWithText("Start Receiver Availability").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithText("Trusted Controllers").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("Permissions").performClick()
        composeRule.onNodeWithText("TouchBridge Gesture & Cursor Service").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Screen Capture Consent (MediaProjection)").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Dark").performScrollTo().performClick()
        composeRule.onNodeWithText("com.touchbridge.receiver").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun androidKeyStoreKeys_verifySecurityLevel() {
        val ecAlias = "touchbridge_identity_receiver_v2"
        val aesAlias = "touchbridge_store_receiver"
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
