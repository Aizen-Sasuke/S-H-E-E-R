package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.model.SheerPresets
import com.example.ui.components.SheerCameraCarousel
import com.example.ui.screens.CameraCollectionScreen
import com.example.ui.theme.SheerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerCameraCollectionUiTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `hero card toggles between processed sample and original base frame`() {
    composeTestRule.setContent {
      CameraCollectionScreen(
        selectedPresetId = "june",
        favoriteCameraIds = emptySet(),
        onToggleFavoriteCamera = {},
        onSelectPreset = {},
        onNavigateBack = {},
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_featured_card_june").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("collection_sample_toggle_june")
      .performScrollTo()
    composeTestRule
      .onNodeWithContentDescription("Sample photograph captured through June imaging profile")
      .assertIsDisplayed()

    composeTestRule.onNodeWithTag("collection_sample_toggle_june").performClick()
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithContentDescription("Unprocessed base reference photograph")
      .assertIsDisplayed()
  }

  @Test
  fun `category tabs filter active cameras, favorites, and future roadmap states`() {
    var favorites by mutableStateOf(emptySet<String>())
    var selectedId by mutableStateOf("june")

    composeTestRule.setContent {
      CameraCollectionScreen(
        selectedPresetId = selectedId,
        favoriteCameraIds = favorites,
        onToggleFavoriteCamera = { id ->
          favorites = if (id in favorites) favorites - id else favorites + id
        },
        onSelectPreset = { selectedId = it.id },
        onNavigateBack = {},
      )
    }

    composeTestRule.waitForIdle()

    // Empty favorites state
    composeTestRule.onNodeWithTag("collection_category_favorites").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_empty_favorites").assertIsDisplayed()

    // Pin June from Digital & CCD and verify Favorites populates
    composeTestRule.onNodeWithTag("collection_category_digital_ccd").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_hero_favorite_june").performClick()
    composeTestRule.waitForIdle()
    assertTrue("june" in favorites)

    composeTestRule.onNodeWithTag("collection_category_favorites").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_featured_card_june").assertIsDisplayed()

    // Future category shows honest notice and non-selectable planned cards
    composeTestRule
      .onNodeWithTag("collection_category_strip")
      .performScrollToNode(hasTestTag("collection_category_video"))
    composeTestRule.onNodeWithTag("collection_category_video").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_future_category_state").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("collection_preset_list")
      .performScrollToNode(hasTestTag("collection_roadmap_section"))
    composeTestRule.onNodeWithTag("collection_roadmap_section").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("collection_preset_list")
      .performScrollToNode(hasTestTag("collection_planned_card_planned_vhs"))
    composeTestRule
      .onNodeWithTag("collection_planned_card_planned_vhs")
      .assertIsDisplayed()
      .assertHasNoClickAction()
  }

  @Test
  fun `search filters active cameras and planned entries with honest non-clickable planned cards`() {
    composeTestRule.setContent {
      CameraCollectionScreen(
        selectedPresetId = "june",
        favoriteCameraIds = emptySet(),
        onToggleFavoriteCamera = {},
        onSelectPreset = {},
        onNavigateBack = {},
      )
    }

    composeTestRule.waitForIdle()

    // Search flagship Nokia camera directly
    composeTestRule.onNodeWithTag("collection_search_input").performTextInput("Nokia")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_featured_card_nokia").assertIsDisplayed()
    composeTestRule.onNodeWithTag("collection_flagship_badge_nokia").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("collection_use_camera_button")
      .performScrollTo()
      .assertIsDisplayed()

    // Clear and search Pico 04 by its Early Mobile VGA reference label
    composeTestRule.onNodeWithTag("collection_search_clear").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_search_input").performTextInput("Early Mobile VGA")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_featured_card_pico_04").assertIsDisplayed()

    // Clear and search planned video entry
    composeTestRule.onNodeWithTag("collection_search_clear").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_search_input").performTextInput("VHS")
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("collection_preset_list")
      .performScrollToNode(hasTestTag("collection_planned_card_planned_vhs"))
    composeTestRule
      .onNodeWithTag("collection_planned_card_planned_vhs")
      .assertIsDisplayed()
      .assertHasNoClickAction()
    composeTestRule.onNodeWithTag("collection_use_camera_button").assertDoesNotExist()

    // Clear and search unmatched query
    composeTestRule.onNodeWithTag("collection_search_clear").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_search_input").performTextInput("zzzz")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_empty_search").assertIsDisplayed()

    // Clear restores default list
    composeTestRule.onNodeWithTag("collection_search_clear").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("collection_featured_card_june").assertIsDisplayed()
  }

  @Test
  fun `camera carousel displays real camera cards with scrolling, selection semantics, and callbacks`() {
    var selectedId by mutableStateOf("june")
    composeTestRule.setContent {
      SheerTheme {
        SheerCameraCarousel(
          presets = SheerPresets.all,
          selectedPresetId = selectedId,
          favoriteCameraIds = setOf("frankie"),
          onPresetSelected = { selectedId = it.id },
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("preset_chip_june").assertIsDisplayed().assertIsSelected()
    composeTestRule.onNodeWithTag("preset_chip_mabel").assertIsDisplayed()
    composeTestRule.onNodeWithTag("preset_chip_frankie").performClick()
    composeTestRule.waitForIdle()
    assertEquals("frankie", selectedId)
    composeTestRule.onNodeWithTag("preset_chip_frankie").assertIsSelected()

    // Scroll to later expansion profiles and Mono 400
    composeTestRule
      .onNodeWithTag("preset_selector")
      .performScrollToNode(hasTestTag("preset_chip_sh_02"))
    composeTestRule.onNodeWithText("Mono 400").assertIsDisplayed()

    composeTestRule
      .onNodeWithTag("preset_selector")
      .performScrollToNode(hasTestTag("preset_chip_toy_120"))
    composeTestRule.onNodeWithTag("preset_chip_toy_120").performClick()
    composeTestRule.waitForIdle()
    assertEquals("toy_120", selectedId)
    composeTestRule.onNodeWithTag("preset_chip_toy_120").assertIsSelected()
  }
}
