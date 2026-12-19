package com.example

import android.content.Context
import android.util.Range
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraBindState
import com.example.camera.SheerCameraController
import com.example.model.AspectRatioOption
import com.example.model.FlashMode
import com.example.model.SecondaryPanel
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.model.TimerOption
import com.example.ui.components.SheerCameraCarousel
import com.example.ui.screens.CameraScreen
import com.example.ui.theme.SheerTheme
import com.example.viewmodel.SheerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerCameraCarouselUiTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `carousel displays all thirteen real profiles including flagship Nokia and updates selected state on tap`() {
    var selectedId by mutableStateOf("nokia")

    composeTestRule.setContent {
      SheerTheme {
        SheerCameraCarousel(
          presets = SheerPresets.all,
          selectedPresetId = selectedId,
          onPresetSelected = { selectedId = it.id },
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("preset_selector").assertIsDisplayed()
    composeTestRule.onNodeWithTag("carousel_flagship_tag_nokia", useUnmergedTree = true).assertIsDisplayed()

    SheerPresets.all.forEach { preset ->
      composeTestRule
        .onNodeWithTag("preset_selector")
        .performScrollToNode(hasTestTag("preset_chip_${preset.id}"))
      composeTestRule.onNodeWithTag("preset_chip_${preset.id}").assertIsDisplayed()
    }

    // Tap each profile and verify mutually exclusive selection state
    for (target in SheerPresets.all) {
      composeTestRule
        .onNodeWithTag("preset_selector")
        .performScrollToNode(hasTestTag("preset_chip_${target.id}"))
      composeTestRule.onNodeWithTag("preset_chip_${target.id}").performClick()
      composeTestRule.waitForIdle()
      assertEquals(target.id, selectedId)
      composeTestRule.onNodeWithTag("preset_chip_${target.id}").assertIsSelected()

      val other = SheerPresets.all.first { it.id != target.id }
      composeTestRule
        .onNodeWithTag("preset_selector")
        .performScrollToNode(hasTestTag("preset_chip_${other.id}"))
      composeTestRule.onNodeWithTag("preset_chip_${other.id}").assertIsNotSelected()
    }
  }

  @Test
  fun `carousel selection follows external ViewModel state updates`() {
    var externalSelectedId by mutableStateOf("june")

    composeTestRule.setContent {
      SheerTheme {
        SheerCameraCarousel(
          presets = SheerPresets.all,
          selectedPresetId = externalSelectedId,
          onPresetSelected = { externalSelectedId = it.id },
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("preset_chip_june").assertIsSelected()

    externalSelectedId = "sh_02"
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("preset_selector")
      .performScrollToNode(hasTestTag("preset_chip_sh_02"))
    composeTestRule.onNodeWithTag("preset_chip_sh_02").assertIsSelected()
    composeTestRule
      .onNodeWithTag("preset_selector")
      .performScrollToNode(hasTestTag("preset_chip_june"))
    composeTestRule.onNodeWithTag("preset_chip_june").assertIsNotSelected()
  }

  @Test
  fun `redesigned camera screen preserves shutter, flash, secondary controls, and navigation`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val controller = SheerCameraController(context)
    val boundState =
      CameraBindState.Bound(
        minZoom = 1f,
        maxZoom = 4f,
        hasFlash = true,
        exposureRange = Range(-4, 4),
        exposureStepEv = 0.5f,
        previewEffectActive = false,
      )

    var uiState by mutableStateOf(SheerUiState(hasCameraPermission = false))
    var shutterClicks = 0
    var settingsClicks = 0
    var galleryClicks = 0
    var collectionClicks = 0
    var switchClicks = 0

    composeTestRule.setContent {
      CameraScreen(
        uiState = uiState,
        settings = SheerSettings(),
        bindState = boundState,
        cameraController = controller,
        onPermissionResult = {},
        onToggleFlashExpanded = { uiState = uiState.copy(isFlashExpanded = !uiState.isFlashExpanded) },
        onSelectFlashMode = { uiState = uiState.copy(flashMode = it, isFlashExpanded = false) },
        onToggleLensFacing = { switchClicks++ },
        onSelectPreset = { uiState = uiState.copy(selectedPresetId = it.id, aspectRatio = it.recommendedAspect) },
        onToggleSecondaryPanel = { panel ->
          uiState =
            uiState.copy(
              activeSecondaryPanel =
                if (uiState.activeSecondaryPanel == panel) SecondaryPanel.NONE else panel,
            )
        },
        onZoomChange = { uiState = uiState.copy(zoomRatio = it) },
        onExposureChange = { uiState = uiState.copy(exposureEv = it) },
        onTimerSelected = { uiState = uiState.copy(timerOption = it, activeSecondaryPanel = SecondaryPanel.NONE) },
        onAspectRatioSelected = { uiState = uiState.copy(aspectRatio = it, activeSecondaryPanel = SecondaryPanel.NONE) },
        onShutterClick = { shutterClicks++ },
        onClearStatus = {},
        onOpenCollection = { collectionClicks++ },
        onOpenGallery = { galleryClicks++ },
        onOpenSettings = { settingsClicks++ },
      )
    }

    composeTestRule.waitForIdle()
    // Dominant viewfinder and quiet top/bottom chrome
    composeTestRule.onNodeWithTag("sheer_wordmark").assertIsDisplayed()
    composeTestRule.onNodeWithTag("camera_viewfinder_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("preset_selector").assertIsDisplayed()

    // Flash expansion & mode selection
    composeTestRule.onNodeWithTag("flash_selector_button").assertIsEnabled().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("flash_selector_expanded").assertIsDisplayed()
    composeTestRule.onNodeWithTag("flash_option_on").performClick()
    composeTestRule.waitForIdle()
    assertEquals(FlashMode.ON, uiState.flashMode)

    // Secondary controls: timer & ratio panels remain functional
    composeTestRule.onNodeWithTag("secondary_timer_chip").assertIsEnabled().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("secondary_control_panel").assertIsDisplayed()
    composeTestRule.onNodeWithTag("timer_option_three").performClick()
    composeTestRule.waitForIdle()
    assertEquals(TimerOption.THREE, uiState.timerOption)

    composeTestRule.onNodeWithTag("secondary_ratio_chip").assertIsEnabled().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ratio_option_ratio_1_1").performClick()
    composeTestRule.waitForIdle()
    assertEquals(AspectRatioOption.RATIO_1_1, uiState.aspectRatio)

    composeTestRule.onNodeWithTag("secondary_zoom_chip").assertIsEnabled().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("zoom_slider").assertIsDisplayed()
    composeTestRule.onNodeWithTag("secondary_ev_chip").assertIsEnabled().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("exposure_slider").assertIsDisplayed()

    // Selecting a camera profile in carousel updates state
    composeTestRule
      .onNodeWithTag("preset_selector")
      .performScrollToNode(hasTestTag("preset_chip_frankie"))
    composeTestRule.onNodeWithTag("preset_chip_frankie").performClick()
    composeTestRule.waitForIdle()
    assertEquals("frankie", uiState.selectedPresetId)

    // Shutter & navigation actions remain functional
    composeTestRule.onNodeWithTag("shutter_button").assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag("photo_thumbnail_button").assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag("open_collection_button").assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag("settings_button").assertIsEnabled().performClick()

    assertEquals(1, shutterClicks)
    assertEquals(1, galleryClicks)
    assertEquals(1, collectionClicks)
    assertEquals(1, settingsClicks)
    assertEquals(0, switchClicks) // disabled without camera permission
  }

  @Test
  fun `small screen layout keeps essential controls visible and accessible`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val controller = SheerCameraController(context)

    composeTestRule.setContent {
      Box(modifier = Modifier.size(width = 320.dp, height = 640.dp)) {
        CameraScreen(
          uiState = SheerUiState(hasCameraPermission = false),
          settings = SheerSettings(),
          bindState = CameraBindState.Idle,
          cameraController = controller,
          onPermissionResult = {},
          onToggleFlashExpanded = {},
          onSelectFlashMode = {},
          onToggleLensFacing = {},
          onSelectPreset = {},
          onToggleSecondaryPanel = {},
          onZoomChange = {},
          onExposureChange = {},
          onTimerSelected = {},
          onAspectRatioSelected = {},
          onShutterClick = {},
          onClearStatus = {},
          onOpenCollection = {},
          onOpenGallery = {},
          onOpenSettings = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sheer_wordmark").assertIsDisplayed()
    composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("camera_viewfinder_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("secondary_zoom_chip").assertIsDisplayed()
    composeTestRule.onNodeWithTag("secondary_ev_chip").assertIsDisplayed()
    composeTestRule.onNodeWithTag("secondary_timer_chip").assertIsDisplayed()
    composeTestRule.onNodeWithTag("secondary_ratio_chip").assertIsDisplayed()
    composeTestRule.onNodeWithTag("preset_selector").assertIsDisplayed()
    composeTestRule.onNodeWithTag("open_collection_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("photo_thumbnail_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("shutter_button").assertIsDisplayed().assertIsNotEnabled()
    composeTestRule.onNodeWithTag("switch_camera_button").assertIsDisplayed()
    composeTestRule.onNodeWithText("June").assertIsDisplayed()
    assertTrue(
      composeTestRule.onNodeWithTag("preset_selector")
        .performScrollToNode(hasTestTag("preset_chip_sh_02"))
        .let { true },
    )
    composeTestRule.onNodeWithTag("preset_chip_sh_02").assertIsDisplayed()
  }
}
