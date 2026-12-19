package com.example

import android.app.Application
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.camera.SheerCameraController
import com.example.camera.SheerImageProcessor
import com.example.data.BulkDeleteResult
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.imaging.SheerImagingProfiles
import com.example.model.AspectRatioOption
import com.example.model.SheerGalleryGrouper
import com.example.model.SheerPhoto
import com.example.viewmodel.SheerViewModel
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerGalleryOrganizationTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private fun epochSeconds(
    year: Int,
    monthZeroBased: Int,
    dayOfMonth: Int,
    hour: Int,
    minute: Int,
    timeZone: TimeZone = TimeZone.getTimeZone("UTC"),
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

  private fun createSampleJpeg(name: String): File {
    val file = tempFolder.newFile(name)
    val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.rgb(120, 140, 160))
    FileOutputStream(file).use { out ->
      bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
    }
    bitmap.recycle()
    return file
  }

  private fun waitForUiState(
    viewModel: SheerViewModel,
    predicate: (com.example.viewmodel.SheerUiState) -> Boolean,
  ) {
    for (attempt in 0 until 80) {
      shadowOf(Looper.getMainLooper()).idle()
      if (predicate(viewModel.uiState.value)) return
      Thread.sleep(20L)
    }
    shadowOf(Looper.getMainLooper()).idle()
  }

  @Test
  fun `date grouper groups Today, Yesterday, and older dates newest-first across years`() {
    val utc = TimeZone.getTimeZone("UTC")
    // Now: January 1, 2027 15:00 UTC -> Yesterday is December 31, 2026!
    val nowMillis = epochSeconds(2027, Calendar.JANUARY, 1, 15, 0, utc) * 1000L

    val olderDec16 = samplePhoto(1L, epochSeconds(2026, Calendar.DECEMBER, 16, 10, 0, utc))
    val olderDec16Later = samplePhoto(2L, epochSeconds(2026, Calendar.DECEMBER, 16, 18, 30, utc))
    val yesterday = samplePhoto(3L, epochSeconds(2026, Calendar.DECEMBER, 31, 22, 15, utc))
    val todayMorning = samplePhoto(4L, epochSeconds(2027, Calendar.JANUARY, 1, 8, 0, utc))
    val todayAfternoon = samplePhoto(5L, epochSeconds(2027, Calendar.JANUARY, 1, 14, 45, utc))

    val sections =
      SheerGalleryGrouper.groupByDate(
        photos = listOf(olderDec16, yesterday, todayMorning, olderDec16Later, todayAfternoon),
        todayLabel = "Today",
        yesterdayLabel = "Yesterday",
        nowMillis = nowMillis,
        timeZone = utc,
        locale = Locale.US,
      )

    assertEquals(3, sections.size)
    assertEquals("today", sections[0].key)
    assertEquals("Today", sections[0].title)
    assertEquals(listOf(5L, 4L), sections[0].photos.map { it.id })

    assertEquals("yesterday", sections[1].key)
    assertEquals("Yesterday", sections[1].title)
    assertEquals(listOf(3L), sections[1].photos.map { it.id })

    assertEquals("2026-12-16", sections[2].key)
    assertEquals("December 16, 2026", sections[2].title)
    assertEquals(listOf(2L, 1L), sections[2].photos.map { it.id })
  }

  @Test
  fun `favorites persist in DataStore by stable URI and survive gallery reordering`() =
    runBlocking<Unit>(Dispatchers.IO) {
      withTimeout(5_000L) {
        val prefsFile = File(tempFolder.root, "favorites_test.preferences_pb")
        val uriA = "content://media/external/images/media/901"
        val uriB = "content://media/external/images/media/902"

        val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
          val ds1 = PreferenceDataStoreFactory.create(scope = scope1, produceFile = { prefsFile })
          val repo1 = SheerSettingsRepository(ds1)
          assertFalse(uriA in repo1.favoritePhotoUrisFlow.first())
          assertTrue(repo1.toggleFavoritePhoto(uriA))
        } finally {
          scope1.cancel()
        }

        val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
          val ds2 = PreferenceDataStoreFactory.create(scope = scope2, produceFile = { prefsFile })
          val freshRepo = SheerSettingsRepository(ds2)
          val persisted = freshRepo.favoritePhotoUrisFlow.first()
          assertTrue(uriA in persisted)
          assertFalse(uriB in persisted)

          assertFalse(freshRepo.toggleFavoritePhoto(uriA))
          assertFalse(uriA in freshRepo.favoritePhotoUrisFlow.first())
        } finally {
          scope2.cancel()
        }
      }
    }

  @Test
  fun `repository deletePhoto and deletePhotos remove originals backups and refuse non-SHEER URIs`() =
    runBlocking<Unit>(Dispatchers.IO) {
      withTimeout(10_000L) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lutRepo = SheerImagingProfiles.initialize(context)
        val repository = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder)

        val saved1 =
          repository.finalizeCapturedPhoto(
            tempCaptureFile = createSampleJpeg("capture1.jpg"),
            presetCode = "JUNE",
            presetName = "June",
            targetAspectRatio = AspectRatioOption.RATIO_4_3,
            imagingProfile = SheerImagingProfiles.forPresetId("june", lutRepo),
          )
        val saved2 =
          repository.finalizeCapturedPhoto(
            tempCaptureFile = createSampleJpeg("capture2.jpg"),
            presetCode = "MABEL",
            presetName = "Mabel",
            targetAspectRatio = AspectRatioOption.RATIO_1_1,
            imagingProfile = SheerImagingProfiles.forPresetId("mabel", lutRepo),
          )
        val backup1 = repository.originalCaptureFileFor(saved1.displayName)
        val backup2 = repository.originalCaptureFileFor(saved2.displayName)
        assertTrue("Expected original backup 1 to exist", backup1.exists())
        assertTrue("Expected original backup 2 to exist", backup2.exists())

        val externalFile = createSampleJpeg("unrelated_external.jpg")
        val externalPhoto =
          samplePhoto(
            id = 777L,
            dateAddedSeconds = 1_766_000_000L,
            uri = Uri.fromFile(externalFile),
            displayName = "IMG_UNRELATED",
          )

        val otherValues =
          ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "IMG_EXTERNAL_CAMERA.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/OtherApp")
          }
        val otherUri =
          context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, otherValues)!!
        val externalMediaStorePhoto =
          samplePhoto(
            id = ContentUris.parseId(otherUri),
            dateAddedSeconds = 1_766_000_000L,
            uri = otherUri,
            displayName = "IMG_EXTERNAL_CAMERA",
          )

        assertFalse(repository.deletePhoto(externalPhoto))
        assertTrue("External file must never be deleted", externalFile.exists())
        assertFalse(repository.deletePhoto(externalMediaStorePhoto))

        val result =
          repository.deletePhotos(listOf(saved1, externalPhoto, saved2, externalMediaStorePhoto))
        assertEquals(2, result.deletedCount)
        assertEquals(2, result.failedCount)
        assertFalse(result.allSucceeded)
        assertEquals(listOf(saved1.id, saved2.id), result.deletedPhotos.map { it.id })
        assertEquals(
          listOf(externalPhoto.id, externalMediaStorePhoto.id),
          result.failedPhotos.map { it.id },
        )

        assertFalse("Original backup 1 must be removed", backup1.exists())
        assertFalse("Original backup 2 must be removed", backup2.exists())
        assertTrue("External file must still exist after bulk delete", externalFile.exists())

        context.contentResolver.delete(otherUri, null, null)
      }
    }

  @Test
  fun `viewModel selection, bulk partial failure retention, and favorite cleanup behave honestly`() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val testPrefsFile = File(tempFolder.root, "vm_test.preferences_pb")
    val settingsRepo =
      SheerSettingsRepository(
        PreferenceDataStoreFactory.create(scope = dataStoreScope, produceFile = { testPrefsFile }),
      )
    val cameraController = SheerCameraController(application)

    val photo1 = samplePhoto(101L, 1_766_100_000L)
    val photo2 = samplePhoto(102L, 1_766_090_000L)
    val photo3 = samplePhoto(103L, 1_766_080_000L)

    val partialFailRepo =
      object : SheerGalleryRepository(application) {
        var storedPhotos = listOf(photo1, photo2, photo3)

        override suspend fun loadSheerPhotos(): List<SheerPhoto> = storedPhotos

        override suspend fun deletePhoto(photo: SheerPhoto): Boolean {
          if (photo.id == photo2.id) return false
          storedPhotos = storedPhotos.filterNot { it.id == photo.id }
          return true
        }

        override suspend fun deletePhotos(photos: List<SheerPhoto>): BulkDeleteResult {
          val deleted = photos.filter { it.id != photo2.id }
          val failed = photos.filter { it.id == photo2.id }
          val deletedIds = deleted.map { it.id }.toSet()
          storedPhotos = storedPhotos.filterNot { it.id in deletedIds }
          return BulkDeleteResult(deletedPhotos = deleted, failedPhotos = failed)
        }
      }

    runBlocking(Dispatchers.IO) {
      settingsRepo.removeFavoritePhotos(
        listOf(photo1.uri.toString(), photo2.uri.toString(), photo3.uri.toString()),
      )
    }

    val viewModel =
      SheerViewModel(
        application = application,
        settingsRepository = settingsRepo,
        galleryRepository = partialFailRepo,
        cameraController = cameraController,
        refreshOnInit = true,
      )

    try {
      waitForUiState(viewModel) { !it.isGalleryLoading && it.photos.size == 3 }
      assertEquals(listOf(101L, 102L, 103L), viewModel.uiState.value.photos.map { it.id })

      viewModel.toggleFavorite(photo1)
      viewModel.toggleFavorite(photo2)
      waitForUiState(viewModel) {
        photo1.uri.toString() in it.favoritePhotoUris && photo2.uri.toString() in it.favoritePhotoUris
      }

      var singleOnDeletedCalled = false
      viewModel.deletePhoto(photo2) { singleOnDeletedCalled = true }
      waitForUiState(viewModel) { it.galleryNotice != null }
      assertFalse(singleOnDeletedCalled)
      assertTrue(viewModel.uiState.value.photos.any { it.id == photo2.id })
      assertTrue(viewModel.uiState.value.galleryNotice?.contains("Could not delete") == true)

      viewModel.enterSelectionMode(photo1)
      assertTrue(viewModel.uiState.value.isSelectionMode)
      assertEquals(setOf(101L), viewModel.uiState.value.selectedPhotoIds)

      viewModel.togglePhotoSelection(photo3)
      assertEquals(setOf(101L, 103L), viewModel.uiState.value.selectedPhotoIds)

      viewModel.togglePhotoSelection(photo1)
      viewModel.togglePhotoSelection(photo3)
      assertFalse(viewModel.uiState.value.isSelectionMode)

      viewModel.enterSelectionMode(photo1)
      viewModel.selectAllPhotos()
      assertEquals(setOf(101L, 102L, 103L), viewModel.uiState.value.selectedPhotoIds)

      viewModel.deleteSelectedPhotos()
      waitForUiState(viewModel) { !it.isBulkDeleting && it.photos.size == 1 }

      val afterState = viewModel.uiState.value
      assertFalse("Selection must clear after bulk deletion", afterState.isSelectionMode)
      assertEquals("Only failed photo2 should remain", listOf(102L), afterState.photos.map { it.id })
      assertFalse(
        "Deleted photo1 favorite must be cleaned up",
        photo1.uri.toString() in afterState.favoritePhotoUris,
      )
      assertTrue(
        "Retained photo2 favorite must still be preserved",
        photo2.uri.toString() in afterState.favoritePhotoUris,
      )
      val notice = afterState.galleryNotice
      assertNotNull(notice)
      assertTrue(
        "Partial failure notice must state both deleted and remaining counts (was: $notice)",
        notice != null &&
          notice.contains("Deleted 2 frames") &&
          notice.contains("1 frame could not be deleted"),
      )
    } finally {
      cameraController.unbind()
      dataStoreScope.cancel()
    }
  }
}
