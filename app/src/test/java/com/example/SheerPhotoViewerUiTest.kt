package com.example

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.model.PhotoCaptureInfo
import com.example.model.PhotoComparisonVersion
import com.example.model.SheerPhoto
import com.example.model.SheerPhotoMetadataFormatter
import com.example.ui.screens.PhotoViewerScreen
import java.util.Locale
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
class SheerPhotoViewerUiTest {

  @get:Rule val composeTestRule = createComposeRule()

  private fun samplePhoto(
    id: Long,
    displayName: String = "SHEER_JUNE_$id",
    dateAddedSeconds: Long = 1_766_000_000L,
    width: Int = 1600,
    height: Int = 1200,
    sizeBytes: Long = 524_288L,
    profileCode: String? = "June",
  ): SheerPhoto =
    SheerPhoto(
      id = id,
      uri = Uri.parse("content://media/external/images/media/$id"),
      displayName = displayName,
      dateAddedSeconds = dateAddedSeconds,
      width = width,
      height = height,
      sizeBytes = sizeBytes,
      profileCode = profileCode,
    )

  @Test
  fun `comparison toggle and badge appear only when backup exists and switch cleanly`() {
    val photo = samplePhoto(id = 10L)
    val backupInfo =
      PhotoCaptureInfo(
        photoId = 10L,
        profileName = "June",
        dateTakenSeconds = 1_766_000_000L,
        width = 1600,
        height = 1200,
        aspectRatioLabel = "4:3",
        sizeBytes = 524_288L,
        hasOriginalBackup = true,
        originalBackupUri = Uri.parse("file:///tmp/sheer_originals/SHEER_JUNE_10.jpg"),
      )
    val noBackupInfo = backupInfo.copy(hasOriginalBackup = false, originalBackupUri = null)

    var currentInfo by mutableStateOf(noBackupInfo)
    var selectedVersion by mutableStateOf(PhotoComparisonVersion.SHEER)

    composeTestRule.setContent {
      PhotoViewerScreen(
        photo = photo,
        ivorySurface = false,
        captureInfo = currentInfo,
        selectedVersion = selectedVersion,
        onSelectVersion = { selectedVersion = it },
        onDeletePhoto = {},
        onNavigateBack = {},
      )
    }

    // Without backup: toggle and badge must stay hidden
    composeTestRule.waitForIdle()
    assertEquals(0, composeTestRule.onAllNodesWithTag("viewer_compare_toggle").fetchSemanticsNodes().size)
    assertEquals(0, composeTestRule.onAllNodesWithTag("viewer_version_badge").fetchSemanticsNodes().size)

    // With backup: toggle and SHEER badge appear
    currentInfo = backupInfo
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("viewer_compare_toggle").assertIsDisplayed()
    composeTestRule.onNodeWithTag("viewer_version_badge").assertIsDisplayed()
    composeTestRule.onNodeWithTag("viewer_compare_sheer").assertIsSelected()
    composeTestRule.onNodeWithTag("viewer_compare_original").assertIsNotSelected()
    composeTestRule.onNodeWithContentDescription("SHEER_JUNE_10").assertIsDisplayed()

    // Switch to Original
    composeTestRule.onNodeWithTag("viewer_compare_original").performClick()
    composeTestRule.waitForIdle()
    assertEquals(PhotoComparisonVersion.ORIGINAL, selectedVersion)
    composeTestRule.onNodeWithTag("viewer_compare_original").assertIsSelected()
    composeTestRule.onNodeWithTag("viewer_compare_sheer").assertIsNotSelected()
    composeTestRule.onNodeWithText("ORIGINAL").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("SHEER_JUNE_10 (Original)").assertIsDisplayed()

    // Switch back to SHEER
    composeTestRule.onNodeWithTag("viewer_compare_sheer").performClick()
    composeTestRule.waitForIdle()
    assertEquals(PhotoComparisonVersion.SHEER, selectedVersion)
    composeTestRule.onNodeWithTag("viewer_compare_sheer").assertIsSelected()
    composeTestRule.onNodeWithContentDescription("SHEER_JUNE_10").assertIsDisplayed()
  }

  @Test
  fun `expandable capture info shows full metadata and neutral placeholders when missing`() {
    val fullPhoto = samplePhoto(id = 21L, displayName = "SHEER_FRANKIE_21", profileCode = "Frankie")
    val expectedDate =
      SheerPhotoMetadataFormatter.formatDateTime(1_766_000_000L, locale = Locale.getDefault())!!
    val fullInfo =
      PhotoCaptureInfo(
        photoId = 21L,
        profileName = "Frankie",
        dateTakenSeconds = 1_766_000_000L,
        width = 1600,
        height = 1200,
        aspectRatioLabel = "4:3",
        sizeBytes = 524_288L,
        hasOriginalBackup = true,
        originalBackupUri = Uri.parse("file:///tmp/sheer_originals/SHEER_FRANKIE_21.jpg"),
      )

    val sparsePhoto =
      samplePhoto(
        id = 22L,
        displayName = "UNKNOWN_FRAME",
        dateAddedSeconds = 0L,
        width = 0,
        height = 0,
        sizeBytes = 0L,
        profileCode = null,
      )
    val sparseInfo = PhotoCaptureInfo(photoId = 22L)

    var activePhoto by mutableStateOf(fullPhoto)
    var activeInfo by mutableStateOf(fullInfo)

    composeTestRule.setContent {
      PhotoViewerScreen(
        photo = activePhoto,
        ivorySurface = true,
        captureInfo = activeInfo,
        onDeletePhoto = {},
        onNavigateBack = {},
      )
    }

    composeTestRule.waitForIdle()
    assertEquals(0, composeTestRule.onAllNodesWithTag("viewer_info_panel").fetchSemanticsNodes().size)

    // Expand info panel for full photo
    composeTestRule.onNodeWithTag("viewer_info_toggle").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("viewer_info_panel").assertIsDisplayed()
    composeTestRule.onNodeWithTag("viewer_info_profile", useUnmergedTree = true)
      .assertIsDisplayed()
      .assertTextEquals("Frankie")
    composeTestRule.onNodeWithTag("viewer_info_date", useUnmergedTree = true)
      .assertIsDisplayed()
      .assertTextEquals(expectedDate)
    composeTestRule.onNodeWithTag("viewer_info_dimensions", useUnmergedTree = true)
      .assertIsDisplayed()
      .assertTextEquals("1600 × 1200 px")
    composeTestRule.onNodeWithTag("viewer_info_aspect_ratio", useUnmergedTree = true)
      .assertIsDisplayed()
      .assertTextEquals("4:3")
    composeTestRule.onNodeWithTag("viewer_info_file_size", useUnmergedTree = true)
      .assertIsDisplayed()
      .assertTextEquals("512 KB")
    composeTestRule.onNodeWithTag("viewer_info_backup", useUnmergedTree = true)
      .assertIsDisplayed()
      .assertTextEquals("Available")

    // Switch to sparse photo: expanded panel must collapse and stale metadata must not leak
    activePhoto = sparsePhoto
    activeInfo = sparseInfo
    composeTestRule.waitForIdle()
    assertEquals(0, composeTestRule.onAllNodesWithTag("viewer_info_panel").fetchSemanticsNodes().size)
    assertEquals(0, composeTestRule.onAllNodesWithTag("viewer_compare_toggle").fetchSemanticsNodes().size)
    assertEquals(0, composeTestRule.onAllNodesWithTag("viewer_version_badge").fetchSemanticsNodes().size)

    // Expand sparse photo: neutral Unavailable / Not available placeholders shown
    composeTestRule.onNodeWithTag("viewer_info_toggle").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("viewer_info_panel").assertIsDisplayed()
    composeTestRule.onNodeWithText("Not available").assertIsDisplayed()
    val unavailableCount =
      composeTestRule.onAllNodesWithTag("viewer_info_profile", useUnmergedTree = true)
        .fetchSemanticsNodes().size
    assertEquals(1, unavailableCount)
    assertEquals(
      "Expected Unavailable placeholders for missing profile/date/dimensions/ratio/size",
      5,
      composeTestRule.onAllNodesWithText("Unavailable", useUnmergedTree = true)
        .fetchSemanticsNodes().size,
    )
  }

  @Test
  fun `comparison error banner dismisses cleanly while keeping favorite, share, and delete actions`() {
    val photo = samplePhoto(id = 33L, displayName = "SHEER_MABEL_33", profileCode = "Mabel")
    var notice by mutableStateOf<String?>("Original capture could not be loaded. Showing the SHEER photo.")
    var isFavorite by mutableStateOf(false)
    var deletedPhotoId: Long? = null

    composeTestRule.setContent {
      PhotoViewerScreen(
        photo = photo,
        ivorySurface = false,
        isFavorite = isFavorite,
        onToggleFavorite = { isFavorite = !isFavorite },
        comparisonErrorMessage = notice,
        onDismissComparisonError = { notice = null },
        captureInfo = PhotoCaptureInfo(photoId = 33L, profileName = "Mabel", hasOriginalBackup = false),
        onDeletePhoto = { deletedPhotoId = it.id },
        onNavigateBack = {},
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("viewer_error_banner").assertIsDisplayed()
    composeTestRule
      .onNodeWithText("Original capture could not be loaded. Showing the SHEER photo.")
      .assertIsDisplayed()

    composeTestRule.onNodeWithTag("viewer_dismiss_error_button").performClick()
    composeTestRule.waitForIdle()
    assertNull(notice)
    assertEquals(0, composeTestRule.onAllNodesWithTag("viewer_error_banner").fetchSemanticsNodes().size)

    // Existing favorite, share, and delete confirmation remain functional
    composeTestRule.onNodeWithTag("viewer_share_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("viewer_favorite_button").performClick()
    composeTestRule.waitForIdle()
    assertTrue(isFavorite)

    composeTestRule.onNodeWithTag("viewer_delete_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sheer_confirmation_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dialog_confirm_button").performClick()
    composeTestRule.waitForIdle()
    assertEquals(33L, deletedPhotoId)
  }
}
