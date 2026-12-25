package com.touchbridge.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

class DiagnosticSmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun diagnosticScreen_displaysAllFiveSectionsAndPassthroughIncrements() {
        composeRule.onNodeWithText("TouchBridge — M0 Diagnostics").assertIsDisplayed()
        composeRule.onNodeWithText("1. Accessibility Service").assertIsDisplayed()
        composeRule.onNodeWithText("2. Consent-Based Gesture Dispatch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("3. Non-Touchable Cursor Overlay").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("Tap Through Overlay (0)").performScrollTo().performClick()
        composeRule.onNodeWithText("Tap Through Overlay (1)").assertIsDisplayed()

        composeRule.onNodeWithText("4. MediaProjection Capture Lifecycle").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("5. Local Network Reachability").performScrollTo().assertIsDisplayed()
    }
}
