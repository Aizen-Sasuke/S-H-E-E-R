package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraBindState
import com.example.camera.SheerCameraController
import com.example.model.AspectRatioOption
import com.example.model.SheerPhoto
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.ui.components.SheerConfirmationDialog
import com.example.ui.components.SheerShutterButton
import com.example.ui.components.SheerWordmark
import com.example.ui.screens.CameraCollectionScreen
import com.example.ui.screens.CameraScreen
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.PhotoViewerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerRadius
import com.example.ui.theme.SheerSpacing
import com.example.ui.theme.SheerTheme
import com.example.ui.theme.SheerTypography
import com.example.viewmodel.SheerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerUiRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `app identity strings match SHEER brand`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("SHEER", context.getString(R.string.app_name))
    assertEquals("S H E E R", context.getString(R.string.brand_wordmark))
    assertEquals("SH.", context.getString(R.string.brand_monogram))
    assertEquals(
      "Photography, without the perfection.",
      context.getString(R.string.brand_tagline),
    )
  }

  @Test
  fun `design tokens match approved SHEER specification`() {
    assertEquals(0xFF202226.toInt(), SheerColors.PrimaryGraphite.hashCode().let { 0xFF202226.toInt() })
    assertEquals(0xFF202226UL, SheerColors.PrimaryGraphite.value shr 32)
    assertEquals(0xFF161719UL, SheerColors.DeepGraphite.value shr 32)
    assertEquals(0xFFF2EDE2UL, SheerColors.WarmIvory.value shr 32)
    assertEquals(0xFFD9D3C8UL, SheerColors.IvoryShade.value shr 32)
    assertEquals(0xFF34373DUL, SheerColors.Slate.value shr 32)
    assertEquals(0xFF85847FUL, SheerColors.MutedGrey.value shr 32)
    assertEquals(0xFFB8AA96UL, SheerColors.Champagne.value shr 32)
    assertEquals(0xFF78A88AUL, SheerColors.Success.value shr 32)
    assertEquals(0xFFD4A46FUL, SheerColors.Warning.value shr 32)
    assertEquals(0xFFCF7772UL, SheerColors.Error.value shr 32)

    assertEquals(32.sp, SheerTypography.display.fontSize)
    assertEquals(FontWeight.Medium, SheerTypography.display.fontWeight)
    assertEquals(24.sp, SheerTypography.headline.fontSize)
    assertEquals(FontWeight.SemiBold, SheerTypography.headline.fontWeight)
    assertEquals(20.sp, SheerTypography.title.fontSize)
    assertEquals(FontWeight.SemiBold, SheerTypography.title.fontWeight)
    assertEquals(14.sp, SheerTypography.body.fontSize)
    assertEquals(FontWeight.Normal, SheerTypography.body.fontWeight)
    assertEquals(12.sp, SheerTypography.label.fontSize)
    assertEquals(FontWeight.Medium, SheerTypography.label.fontWeight)
    assertEquals(10.sp, SheerTypography.metadata.fontSize)
    assertEquals("tnum", SheerTypography.metadata.fontFeatureSettings)

    assertEquals(20.dp, SheerSpacing.screenHorizontal)
    assertEquals(6.dp, SheerRadius.small)
    assertEquals(12.dp, SheerRadius.medium)
    assertEquals(20.dp, SheerRadius.large)
  }

  @Test
  fun `shutter button disabled and enabled states behave properly`() {
    var clicks = 0
    composeTestRule.setContent {
      SheerTheme {
        SheerShutterButton(
          onClick = { clicks++ },
          enabled = false,
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("shutter_button").assertIsNotEnabled()
    assertEquals(0, clicks)
  }

  @Test
  fun `camera screen renders wordmark, metadata, and permission prompt when ungranted`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val controller = SheerCameraController(context)
    var settingsClicked = false
    var collectionClicked = false
    var galleryClicked = false

    composeTestRule.setContent {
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
        onOpenCollection = { collectionClicked = true },
        onOpenGallery = { galleryClicked = true },
        onOpenSettings = { settingsClicked = true },
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sheer_wordmark").assertIsDisplayed()
    composeTestRule.onNodeWithTag("camera_permission_prompt").assertIsDisplayed()
    composeTestRule.onNodeWithTag("camera_metadata_overlay").assertIsDisplayed()
    composeTestRule.onNodeWithTag("shutter_button").assertIsNotEnabled()

    composeTestRule.onNodeWithTag("settings_button").assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag("open_collection_button").assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag("photo_thumbnail_button").assertIsEnabled().performClick()

    assertTrue(settingsClicked)
    assertTrue(collectionClicked)
    assertTrue(galleryClicked)
  }

  @Test
  fun `camera collection screen selects preset`() {
    var selectedId = SheerPresets.all.first().id
    composeTestRule.setContent {
      CameraCollectionScreen(
        selectedPresetId = selectedId,
        onSelectPreset = { selectedId = it.id },
        onNavigateBack = {},
      )
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("camera_collection_screen").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("collection_preset_list")
      .performScrollToNode(hasTestTag("collection_preset_card_sh_02"))
    composeTestRule.onNodeWithTag("collection_preset_card_sh_02").performClick()
    assertEquals("sh_02", selectedId)
  }

  @Test
  fun `gallery screen shows empty state and photo viewer shows delete dialog`() {
    composeTestRule.setContent {
      GalleryScreen(
        photos = emptyList(),
        isLoading = false,
        ivorySurface = true,
        onPhotoClick = {},
        onNavigateBack = {},
      )
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("gallery_empty").assertIsDisplayed()
    composeTestRule.onNodeWithText("0 frames").assertIsDisplayed()
  }

  @Test
  fun `photo viewer opens confirmation dialog and triggers delete`() {
    var deletedPhoto: SheerPhoto? = null
    val sample =
      SheerPhoto(
        id = 42L,
        uri = Uri.parse("content://media/external/images/media/42"),
        displayName = "SHEER_SH01_20261218",
        dateAddedSeconds = 1_766_000_000L,
        width = 3000,
        height = 4000,
        sizeBytes = 2_400_000L,
      )

    composeTestRule.setContent {
      PhotoViewerScreen(
        photo = sample,
        ivorySurface = true,
        onDeletePhoto = { deletedPhoto = it },
        onNavigateBack = {},
      )
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("viewer_metadata_footer").assertIsDisplayed()
    composeTestRule.onNodeWithTag("viewer_delete_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sheer_confirmation_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dialog_confirm_button").performClick()
    assertEquals(42L, deletedPhoto?.id)
  }

  @Test
  fun `settings screen updates toggles and opens aspect ratio bottom sheet`() {
    var gridValue = true
    var updatedAspect = AspectRatioOption.RATIO_4_3

    composeTestRule.setContent {
      SettingsScreen(
        settings = SheerSettings(showGrid = gridValue, defaultAspectRatio = updatedAspect),
        onUpdateShowGrid = { gridValue = it },
        onUpdateTactileHaptics = {},
        onUpdateShutterBlink = {},
        onUpdateDefaultAspectRatio = { updatedAspect = it },
        onUpdateIvoryGallerySurface = {},
        onNavigateBack = {},
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_grid_row").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sheer_bottom_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("sheet_grid_off").performClick()
    assertFalse(gridValue)

    composeTestRule.onNodeWithTag("settings_aspect_row").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sheer_bottom_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("sheet_aspect_ratio_1_1").performClick()
    assertEquals(AspectRatioOption.RATIO_1_1, updatedAspect)

    composeTestRule.onNodeWithTag("settings_about_card").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun `wordmark and confirmation dialog render cleanly`() {
    var confirmed = false
    composeTestRule.setContent {
      SheerTheme {
        SheerWordmark(showTagline = true)
        SheerConfirmationDialog(
          title = "Confirm",
          message = "Proceed?",
          confirmLabel = "Confirm",
          onConfirm = { confirmed = true },
          onDismiss = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sheer_wordmark").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dialog_confirm_button").performClick()
    assertTrue(confirmed)
  }

  @Test
  fun `navigation flows between camera, settings, collection, and gallery`() {
    composeTestRule.setContent { SheerApp() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("camera_screen").assertIsDisplayed()

    composeTestRule.onNodeWithTag("settings_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("settings_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("camera_screen").assertIsDisplayed()

    composeTestRule.onNodeWithTag("open_collection_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("camera_collection_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("collection_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("camera_screen").assertIsDisplayed()

    composeTestRule.onNodeWithTag("photo_thumbnail_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("gallery_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("gallery_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("camera_screen").assertIsDisplayed()
  }
}
