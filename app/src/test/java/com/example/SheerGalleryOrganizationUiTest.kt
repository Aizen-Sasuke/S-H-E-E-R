package com.example

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import com.example.model.SheerPhoto
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.PhotoViewerScreen
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerGalleryOrganizationUiTest {

  @get:Rule val composeTestRule = createComposeRule()

  private fun epochSeconds(
    year: Int,
    monthZeroBased: Int,
    dayOfMonth: Int,
    hour: Int,
    minute: Int,
    timeZone: TimeZone = TimeZone.getDefault(),
  ): Long {
    val cal =
      Calendar.getInstance(timeZone, Locale.US).apply {
        set(year, monthZeroBased, dayOfMonth, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
      }
    return cal.timeInMillis / 1000L
  }

  private fun samplePhoto(
    id: Long,
    dateAddedSeconds: Long,
    uri: Uri = Uri.parse("content://media/external/images/media/$id"),
    displayName: String = "SHEER_JUNE_$id",
  ): SheerPhoto =
    SheerPhoto(
      id = id,
      uri = uri,
      displayName = displayName,
      dateAddedSeconds = dateAddedSeconds,
      width = 1200,
      height = 1600,
      sizeBytes = 500_000L,
      profileCode = "June",
    )

  @Test
  fun `gallery screen renders date groups, favorite badges, and full selection workflow`() {
    val tz = TimeZone.getDefault()
    val nowMillis = epochSeconds(2026, Calendar.DECEMBER, 18, 16, 0, tz) * 1000L
    val todayPhoto = samplePhoto(11L, epochSeconds(2026, Calendar.DECEMBER, 18, 11, 0, tz))
    val yesterdayPhoto = samplePhoto(12L, epochSeconds(2026, Calendar.DECEMBER, 17, 19, 0, tz))
    val earlierPhoto = samplePhoto(13L, epochSeconds(2026, Calendar.DECEMBER, 14, 9, 30, tz))
    val allPhotos = listOf(todayPhoto, yesterdayPhoto, earlierPhoto)

    var selectedIds by mutableStateOf(emptySet<Long>())
    val favoriteUris by mutableStateOf(setOf(todayPhoto.uri.toString()))
    var clickedPhotoId: Long? = null
    var bulkDeleteTriggered = false

    composeTestRule.setContent {
      GalleryScreen(
        photos = allPhotos,
        isLoading = false,
        ivorySurface = false,
        favoritePhotoUris = favoriteUris,
        selectedPhotoIds = selectedIds,
        onPhotoClick = { clickedPhotoId = it.id },
        onNavigateBack = {},
        onPhotoLongClick = { selectedIds = selectedIds + it.id },
        onTogglePhotoSelection = { photo ->
          selectedIds =
            if (photo.id in selectedIds) selectedIds - photo.id
            else selectedIds + photo.id
        },
        onSelectAll = { selectedIds = allPhotos.map { it.id }.toSet() },
        onClearSelection = { selectedIds = emptySet() },
        onBulkDeleteConfirm = { bulkDeleteTriggered = true },
        nowMillis = nowMillis,
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("gallery_date_header_today").assertIsDisplayed()
    composeTestRule.onNodeWithTag("gallery_date_header_yesterday").assertIsDisplayed()
    composeTestRule.onNodeWithText("Today").assertIsDisplayed()
    composeTestRule.onNodeWithText("Yesterday").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("gallery_photo_grid")
      .performScrollToNode(hasText("December 14, 2026"))
    composeTestRule.onNodeWithText("December 14, 2026").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("gallery_photo_grid")
      .performScrollToNode(hasTestTag("gallery_item_11"))

    composeTestRule.onNodeWithTag("gallery_favorite_badge_11", useUnmergedTree = true).assertIsDisplayed()
    assertEquals(
      0,
      composeTestRule.onAllNodesWithTag("gallery_favorite_badge_12", useUnmergedTree = true)
        .fetchSemanticsNodes().size,
    )

    composeTestRule.onNodeWithTag("gallery_item_12").performClick()
    assertEquals(12L, clickedPhotoId)

    composeTestRule.onNodeWithTag("gallery_item_11").performTouchInput { longClick() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("gallery_selection_topbar").assertIsDisplayed()
    composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()

    composeTestRule.onNodeWithTag("gallery_item_12").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("2 selected").assertIsDisplayed()

    composeTestRule.onNodeWithTag("gallery_select_all_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("3 selected").assertIsDisplayed()

    composeTestRule.onNodeWithTag("gallery_cancel_selection_button").performClick()
    composeTestRule.waitForIdle()
    assertTrue(selectedIds.isEmpty())
    composeTestRule.onNodeWithText("3 frames").assertIsDisplayed()

    composeTestRule.onNodeWithTag("gallery_item_11").performTouchInput { longClick() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("gallery_bulk_delete_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sheer_confirmation_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dialog_confirm_button").performClick()
    composeTestRule.waitForIdle()
    assertTrue(bulkDeleteTriggered)
  }

  @Test
  fun `gallery loading state and partial failure banner display cleanly`() {
    var loading by mutableStateOf(true)
    var notice by mutableStateOf<String?>("Deleted 1 frame; 1 frame could not be deleted and remain in your gallery.")

    composeTestRule.setContent {
      GalleryScreen(
        photos = emptyList(),
        isLoading = loading,
        ivorySurface = true,
        galleryNotice = notice,
        onPhotoClick = {},
        onNavigateBack = {},
        onDismissNotice = { notice = null },
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("gallery_loading").assertIsDisplayed()
    composeTestRule.onNodeWithTag("gallery_status_banner").assertIsDisplayed()

    composeTestRule.onNodeWithTag("gallery_dismiss_notice_button").performClick()
    composeTestRule.waitForIdle()
    assertNull(notice)

    loading = false
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("gallery_empty").assertIsDisplayed()
  }

  @Test
  fun `photo viewer favorite toggle and delete error banner work cleanly`() {
    val photo = samplePhoto(55L, 1_766_000_000L)
    var isFav by mutableStateOf(false)
    var errorMsg by mutableStateOf<String?>("Could not delete SHEER_JUNE_55.")

    composeTestRule.setContent {
      PhotoViewerScreen(
        photo = photo,
        ivorySurface = true,
        isFavorite = isFav,
        onToggleFavorite = { isFav = !isFav },
        errorMessage = errorMsg,
        onDismissError = { errorMsg = null },
        onDeletePhoto = {},
        onNavigateBack = {},
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithContentDescription("Add to favorites").assertIsDisplayed()
    composeTestRule.onNodeWithTag("viewer_error_banner").assertIsDisplayed()

    composeTestRule.onNodeWithTag("viewer_favorite_button").performClick()
    composeTestRule.waitForIdle()
    assertTrue(isFav)
    composeTestRule.onNodeWithContentDescription("Remove from favorites").assertIsDisplayed()

    composeTestRule.onNodeWithTag("viewer_dismiss_error_button").performClick()
    composeTestRule.waitForIdle()
    assertNull(errorMsg)
  }
}
