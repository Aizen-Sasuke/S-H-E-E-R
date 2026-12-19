package com.example

import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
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
import org.robolectric.shadows.ShadowContentResolver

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

  private fun insertMediaStoreImage(
    context: Context,
    displayName: String,
    relativePath: String,
  ): SheerPhoto {
    val values =
      ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
      }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
    return samplePhoto(
      id = ContentUris.parseId(uri),
      dateAddedSeconds = 1_766_000_000L,
      uri = uri,
      displayName = displayName.substringBeforeLast('.'),
    )
  }

  private fun mediaStoreRowExists(context: Context, uri: Uri): Boolean =
    context.contentResolver
      .query(uri, arrayOf(MediaStore.Images.Media._ID), null, null, null)
      ?.use { it.moveToFirst() } == true

  @Test
  fun `mediaStore ownership requires exact Pictures SHEER path AND SHEER_ stored filename`() =
    runBlocking<Unit>(Dispatchers.IO) {
      withTimeout(10_000L) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder)

        // Accepted: exact path with trailing slash, without trailing slash, and lowercase casing
        val acceptedExact = insertMediaStoreImage(context, "SHEER_JUNE_OK1.jpg", "Pictures/SHEER/")
        val acceptedNoSlash = insertMediaStoreImage(context, "SHEER_MABEL_OK2.jpg", "Pictures/SHEER")
        val acceptedLower = insertMediaStoreImage(context, "SHEER_FRANKIE_OK3.jpg", "pictures/sheer/")

        // Create matching original backups for accepted and rejected entries
        val acceptedBackup =
          repository.originalCaptureFileFor(acceptedExact.displayName).apply {
            parentFile?.mkdirs()
            writeText("orig-ok")
          }

        // Rejected: directories containing the word SHEER that are not exact Pictures/SHEER/
        val fakeFolder = insertMediaStoreImage(context, "SHEER_JUNE_BAD1.jpg", "Pictures/SHEER_FAKE/")
        val containsSheer = insertMediaStoreImage(context, "SHEER_JUNE_BAD2.jpg", "Pictures/MySheer/")
        val nestedSheer = insertMediaStoreImage(context, "SHEER_JUNE_BAD3.jpg", "Pictures/SHEER/Nested/")
        val wrongRoot = insertMediaStoreImage(context, "SHEER_JUNE_BAD4.jpg", "DCIM/SHEER/")

        // Rejected: SHEER-prefixed filename in another directory
        val sheerNameOtherDir = insertMediaStoreImage(context, "SHEER_JUNE_BAD5.jpg", "Pictures/OtherApp/")

        // Rejected: non-SHEER filename inside Pictures/SHEER/ (must be AND, not OR)
        val nonSheerNameInSheerDir = insertMediaStoreImage(context, "IMG_UNRELATED.jpg", "Pictures/SHEER/")

        // Rejected: spoofed in-memory displayName does not bypass stored metadata check
        val spoofedPhoto = nonSheerNameInSheerDir.copy(displayName = "SHEER_SPOOFED")

        val rejectedPhotos =
          listOf(
            fakeFolder,
            containsSheer,
            nestedSheer,
            wrongRoot,
            sheerNameOtherDir,
            nonSheerNameInSheerDir,
            spoofedPhoto,
          )
        val rejectedBackup =
          repository.originalCaptureFileFor(spoofedPhoto.displayName).apply {
            parentFile?.mkdirs()
            writeText("orig-keep")
          }

        // Missing MediaStore row must be rejected even with SHEER_ displayName
        val missingRowUri =
          ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 9_999_999L)
        val missingRowPhoto =
          samplePhoto(
            id = 9_999_999L,
            dateAddedSeconds = 1_766_000_000L,
            uri = missingRowUri,
            displayName = "SHEER_MISSING_ROW",
          )
        val missingRowBackup =
          repository.originalCaptureFileFor(missingRowPhoto.displayName).apply {
            parentFile?.mkdirs()
            writeText("orig-missing")
          }

        // Verify collection URI itself (without item ID) is rejected
        val collectionPhoto =
          samplePhoto(
            id = 1L,
            dateAddedSeconds = 1_766_000_000L,
            uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            displayName = "SHEER_COLLECTION",
          )

        assertFalse(repository.isWithinSheerCollection(collectionPhoto))
        assertFalse(repository.deletePhoto(collectionPhoto))

        assertFalse(repository.isWithinSheerCollection(missingRowPhoto))
        assertFalse(repository.deletePhoto(missingRowPhoto))
        assertTrue("Backup must remain when row is missing", missingRowBackup.exists())

        for (rejected in rejectedPhotos) {
          assertFalse("Must reject ${rejected.uri} (${rejected.displayName})", repository.isWithinSheerCollection(rejected))
          assertFalse("Must not delete ${rejected.uri}", repository.deletePhoto(rejected))
          assertTrue("MediaStore row must remain for ${rejected.uri}", mediaStoreRowExists(context, rejected.uri))
        }
        assertTrue("Backup must remain when deletion is rejected", rejectedBackup.exists())

        for (accepted in listOf(acceptedExact, acceptedNoSlash, acceptedLower)) {
          assertTrue("Must accept ${accepted.uri}", repository.isWithinSheerCollection(accepted))
          assertTrue("Must delete ${accepted.uri}", repository.deletePhoto(accepted))
          assertFalse("MediaStore row must be deleted for ${accepted.uri}", mediaStoreRowExists(context, accepted.uri))
        }
        assertFalse("Original backup must be removed after successful deletion", acceptedBackup.exists())

        // Clean up test fixtures
        rejectedPhotos.distinctBy { it.uri }.forEach { context.contentResolver.delete(it.uri, null, null) }
        rejectedBackup.delete()
        missingRowBackup.delete()
      }
    }

  @Test
  fun `mediaStore ownership fails closed when query returns null, throws, or omits required columns`() =
    runBlocking<Unit>(Dispatchers.IO) {
      withTimeout(10_000L) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder)
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 505L)
        val photo =
          samplePhoto(
            id = 505L,
            dateAddedSeconds = 1_766_000_000L,
            uri = uri,
            displayName = "SHEER_JUNE_SPOOFED",
          )
        val backup =
          repository.originalCaptureFileFor(photo.displayName).apply {
            parentFile?.mkdirs()
            writeText("orig-protected")
          }

        var queryMode = "null"
        var deleteCallCount = 0
        val fakeProvider =
          object : ContentProvider() {
            override fun onCreate(): Boolean = true

            override fun query(
              uri: Uri,
              projection: Array<out String>?,
              selection: String?,
              selectionArgs: Array<out String>?,
              sortOrder: String?,
            ): Cursor? =
              when (queryMode) {
                "null" -> null
                "throw" -> throw SecurityException("Query denied")
                "empty" -> MatrixCursor(arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH))
                "missing_relative_path" ->
                  MatrixCursor(arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)).apply {
                    addRow(arrayOf("SHEER_JUNE_SPOOFED.jpg"))
                  }
                "null_relative_path" ->
                  MatrixCursor(arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH)).apply {
                    addRow(arrayOf<Any?>("SHEER_JUNE_SPOOFED.jpg", null))
                  }
                "missing_display_name" ->
                  MatrixCursor(arrayOf(MediaStore.Images.Media.RELATIVE_PATH)).apply {
                    addRow(arrayOf("Pictures/SHEER/"))
                  }
                "null_display_name" ->
                  MatrixCursor(arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH)).apply {
                    addRow(arrayOf<Any?>(null, "Pictures/SHEER/"))
                  }
                else -> null
              }

            override fun getType(uri: Uri): String? = null

            override fun insert(uri: Uri, values: ContentValues?): Uri? = null

            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
              deleteCallCount++
              return 1
            }

            override fun update(
              uri: Uri,
              values: ContentValues?,
              selection: String?,
              selectionArgs: Array<out String>?,
            ): Int = 0
          }
        fakeProvider.attachInfo(context, null)
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, fakeProvider)

        try {
          listOf(
            "null",
            "throw",
            "empty",
            "missing_relative_path",
            "null_relative_path",
            "missing_display_name",
            "null_display_name",
          ).forEach { mode ->
            queryMode = mode
            assertFalse("Must fail closed for query mode=$mode", repository.isWithinSheerCollection(photo))
            assertFalse("Must refuse delete for query mode=$mode", repository.deletePhoto(photo))
          }
          assertEquals("Provider delete must never be invoked when ownership fails", 0, deleteCallCount)
          assertTrue("Original backup must remain intact", backup.exists())
        } finally {
          backup.delete()
        }
      }
    }

  @Test
  fun `legacy file deletion allows exact sheer_photos files and rejects external or nested files`() =
    runBlocking<Unit>(Dispatchers.IO) {
      withTimeout(10_000L) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder)
        val legacyDir = File(context.filesDir, "sheer_photos").apply { mkdirs() }

        val validLegacyFile = File(legacyDir, "SHEER_JUNE_LEGACY.jpg").apply { writeText("legacy-photo") }
        val validLegacyPhoto =
          samplePhoto(
            id = 801L,
            dateAddedSeconds = 1_766_000_000L,
            uri = Uri.fromFile(validLegacyFile),
            displayName = "SHEER_JUNE_LEGACY",
          )
        val validBackup =
          repository.originalCaptureFileFor(validLegacyPhoto.displayName).apply {
            parentFile?.mkdirs()
            writeText("legacy-orig")
          }

        val nestedDir = File(legacyDir, "nested").apply { mkdirs() }
        val nestedFile = File(nestedDir, "SHEER_JUNE_NESTED.jpg").apply { writeText("nested") }
        val nestedPhoto =
          samplePhoto(
            id = 802L,
            dateAddedSeconds = 1_766_000_000L,
            uri = Uri.fromFile(nestedFile),
            displayName = "SHEER_JUNE_NESTED",
          )

        val externalSheerNamedFile = createSampleJpeg("SHEER_EXTERNAL_TRAP.jpg")
        val externalPhoto =
          samplePhoto(
            id = 803L,
            dateAddedSeconds = 1_766_000_000L,
            uri = Uri.fromFile(externalSheerNamedFile),
            displayName = "SHEER_EXTERNAL_TRAP",
          )
        val externalBackup =
          repository.originalCaptureFileFor(externalPhoto.displayName).apply {
            parentFile?.mkdirs()
            writeText("external-orig")
          }

        assertFalse(repository.isWithinSheerCollection(nestedPhoto))
        assertFalse(repository.deletePhoto(nestedPhoto))
        assertTrue("Nested file outside exact legacy dir must remain", nestedFile.exists())

        assertFalse(repository.isWithinSheerCollection(externalPhoto))
        assertFalse(repository.deletePhoto(externalPhoto))
        assertTrue("External SHEER-named file must remain", externalSheerNamedFile.exists())
        assertTrue("Backup for rejected external file must remain", externalBackup.exists())

        assertTrue(repository.isWithinSheerCollection(validLegacyPhoto))
        assertTrue(repository.deletePhoto(validLegacyPhoto))
        assertFalse("Valid legacy file must be deleted", validLegacyFile.exists())
        assertFalse("Original backup must be removed after legacy deletion", validBackup.exists())

        nestedFile.delete()
        nestedDir.delete()
        externalBackup.delete()
      }
    }
}
