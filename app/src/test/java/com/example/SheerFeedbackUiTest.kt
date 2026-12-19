package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.model.SheerSettings
import com.example.ui.screens.SettingsScreen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerFeedbackUiTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `settings shutter sound row toggles normally and reflects OS mandatory restriction honestly`() {
    var settings by mutableStateOf(SheerSettings(shutterSound = true, tactileHaptics = true))
    var mandatory by mutableStateOf(false)

    composeTestRule.setContent {
      SettingsScreen(
        settings = settings,
        onUpdateShowGrid = {},
        onUpdateTactileHaptics = { settings = settings.copy(tactileHaptics = it) },
        onUpdateShutterSound = { settings = settings.copy(shutterSound = it) },
        isSystemShutterSoundMandatory = mandatory,
        onUpdateShutterBlink = {},
        onUpdateDefaultAspectRatio = {},
        onUpdateIvoryGallerySurface = {},
        onNavigateBack = {},
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_shutter_sound_row").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("settings_shutter_sound_row").assertIsEnabled().assertIsOn()
    composeTestRule
      .onNodeWithText("Subtle mechanical sound matched to each camera")
      .assertIsDisplayed()

    // Toggle shutter sound off
    composeTestRule.onNodeWithTag("settings_shutter_sound_row").performClick()
    composeTestRule.waitForIdle()
    assertFalse(settings.shutterSound)
    composeTestRule.onNodeWithTag("settings_shutter_sound_row").assertIsOff()

    // Toggle tactile haptics off independently
    composeTestRule.onNodeWithTag("settings_haptics_row").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertFalse(settings.tactileHaptics)

    // When OS mandates shutter sound, row becomes disabled & checked with honest subtitle
    mandatory = true
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_shutter_sound_row").assertIsNotEnabled().assertIsOn()
    composeTestRule
      .onNodeWithText("Required by your device or region. System shutter sound is used.")
      .assertIsDisplayed()

    // Clicking disabled mandatory row does not alter user preference
    composeTestRule.onNodeWithTag("settings_shutter_sound_row").performClick()
    composeTestRule.waitForIdle()
    assertFalse(settings.shutterSound)
    assertTrue(mandatory)
  }
}
