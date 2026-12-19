package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import android.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.example.camera.SheerCameraController
import com.example.camera.SheerImageProcessor
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.model.PhotoCaptureInfo
import com.example.model.PhotoComparisonVersion
import com.example.model.SheerPhoto
import com.example.model.SheerPhotoMetadataFormatter
import com.example.viewmodel.SheerUiState
import com.example.viewmodel.SheerViewModel
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class SheerPhotoViewerTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private fun createValidJpeg(file: File, width: Int = 24, height: Int = 18): File {
    file.parentFile?.mkdirs()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.rgb(90, 120, 150))
    FileOutputStream(file).use { out ->
      bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
    }
    bitmap.recycle()
    return file
  }

  private fun samplePhoto(
    id: Long,
    uri: Uri = Uri.parse("content://media/external/images/media/$id"),
    displayName: String = "SHEER_JUNE_20261218_$id",
    dateAddedSeconds: Long = 1_766_000_000L,
    width: Int = 1600,
    height: Int = 1200,
    sizeBytes: Long = 420_000L,
    profileCode: String? = "June",
  ): SheerPhoto =
    SheerPhoto(
      id = id,
      uri = uri,
      displayName = displayName,
      dateAddedSeconds = dateAddedSeconds,
      width = width,
      height = height,
      sizeBytes = sizeBytes,
      profileCode = profileCode,
    )

  private fun waitForUiState(
    viewModel: SheerViewModel,
    predicate: (SheerUiState) -> Boolean,
  ) {
    for (attempt in 0 until 100) {
      shadowOf(Looper.getMainLooper()).idle()
      if (predicate(viewModel.uiState.value)) return
      Thread.sleep(20L)
    }
    shadowOf(Looper.getMainLooper()).idle()
  }

  private fun createIsolatedSettingsRepo(scope: CoroutineScope, name: String): SheerSettingsRepository {
    val file = File(tempFolder.root, "$name.preferences_pb")
    return SheerSettingsRepository(
      PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
    )
  }

  @Test
  fun `metadata formatter resolves current, legacy, EXIF description, and unknown profiles`() {
    assertEquals("June", SheerPhotoMetadataFormatter.resolveProfileDisplayName("june"))
    assertEquals("Mabel", SheerPhotoMetadataFormatter.resolveProfileDisplayName("mabel"))
    assertEquals("Frankie", SheerPhotoMetadataFormatter.resolveProfileDisplayName("frankie"))
    assertEquals("Mono 400", SheerPhotoMetadataFormatter.resolveProfileDisplayName("sh_02"))
    assertEquals("Mono 400", SheerPhotoMetadataFormatter.resolveProfileDisplayName("SH-02"))
    assertEquals("Mono 400", SheerPhotoMetadataFormatter.resolveProfileDisplayName("Mono 400"))

    // Historical IDs mapped to their authentic profile names
    assertEquals("June", SheerPhotoMetadataFormatter.resolveProfileDisplayName("sh_01"))
    assertEquals("June", SheerPhotoMetadataFormatter.resolveProfileDisplayName("SH-01"))
    assertEquals("Frankie", SheerPhotoMetadataFormatter.resolveProfileDisplayName("sh_03"))
    assertEquals("Frankie", SheerPhotoMetadataFormatter.resolveProfileDisplayName("SH-03"))

    // EXIF image description fallback when profileCode is missing
    assertEquals(
      "June",
      SheerPhotoMetadataFormatter.resolveProfileDisplayName(null, "SHEER SH-01 Classic"),
    )
    assertEquals(
      "Mabel",
      SheerPhotoMetadataFormatter.resolveProfileDisplayName("   ", "SHEER MABEL Mabel"),
    )
    assertEquals(
      "Mono 400",
      SheerPhotoMetadataFormatter.resolveProfileDisplayName(null, "SHEER SH-02 Mono 400"),
    )
    assertEquals(
      "Frankie",
      SheerPhotoMetadataFormatter.resolveProfileDisplayName(null, "SHEER SH-03 Warm"),
    )

    // Unknown explicit profileCode preserved; blank/unrecognized description returns null
    assertEquals(
      "CustomCam",
      SheerPhotoMetadataFormatter.resolveProfileDisplayName("CustomCam"),
    )
    assertNull(SheerPhotoMetadataFormatter.resolveProfileDisplayName(null, null))
    assertNull(SheerPhotoMetadataFormatter.resolveProfileDisplayName("  ", "Unknown camera note"))
  }

  @Test
  fun `metadata formatter handles aspect ratios, dates, file sizes, and EXIF timestamps`() {
    assertEquals("1:1", SheerPhotoMetadataFormatter.formatAspectRatio(1000, 1000, Locale.US))
    assertEquals("4:3", SheerPhotoMetadataFormatter.formatAspectRatio(1600, 1200, Locale.US))
    assertEquals("3:4", SheerPhotoMetadataFormatter.formatAspectRatio(1200, 1600, Locale.US))
    assertEquals("16:9", SheerPhotoMetadataFormatter.formatAspectRatio(1920, 1080, Locale.US))
    assertEquals("9:16", SheerPhotoMetadataFormatter.formatAspectRatio(1080, 1920, Locale.US))
    assertEquals("3:2", SheerPhotoMetadataFormatter.formatAspectRatio(1500, 1000, Locale.US))
    assertEquals("5:4", SheerPhotoMetadataFormatter.formatAspectRatio(1250, 1000, Locale.US))
    // Standard ratio tolerance (within 2.5%)
    assertEquals("4:3", SheerPhotoMetadataFormatter.formatAspectRatio(1620, 1200, Locale.US))
    // Reduced GCD ratio (<= 20)
    assertEquals("7:5", SheerPhotoMetadataFormatter.formatAspectRatio(1400, 1000, Locale.US))
    // Decimal fallback (> 20)
    assertEquals("2.39:1", SheerPhotoMetadataFormatter.formatAspectRatio(2390, 1000, Locale.US))
    assertEquals("1:2.39", SheerPhotoMetadataFormatter.formatAspectRatio(1000, 2390, Locale.US))
    // Invalid dimensions
    assertNull(SheerPhotoMetadataFormatter.formatAspectRatio(0, 1000, Locale.US))
    assertNull(SheerPhotoMetadataFormatter.formatAspectRatio(1000, -1, Locale.US))

    // File sizes
    assertNull(SheerPhotoMetadataFormatter.formatFileSize(0L, Locale.US))
    assertNull(SheerPhotoMetadataFormatter.formatFileSize(-50L, Locale.US))
    assertEquals("1 KB", SheerPhotoMetadataFormatter.formatFileSize(512L, Locale.US))
    assertEquals("410 KB", SheerPhotoMetadataFormatter.formatFileSize(410L * 1024L, Locale.US))
    assertEquals("2.5 MB", SheerPhotoMetadataFormatter.formatFileSize((2.5 * 1024 * 1024).toLong(), Locale.US))

    // Timezone-respecting date/time formatting and EXIF parsing
    val nyTz = TimeZone.getTimeZone("America/New_York")
    val utcTz = TimeZone.getTimeZone("UTC")
    val cal =
      Calendar.getInstance(utcTz, Locale.US).apply {
        set(2026, Calendar.DECEMBER, 18, 17, 30, 0)
        set(Calendar.MILLISECOND, 0)
      }
    val epochSeconds = cal.timeInMillis / 1000L
    assertEquals(
      "Dec 18, 2026 • 17:30",
      SheerPhotoMetadataFormatter.formatDateTime(epochSeconds, utcTz, Locale.US),
    )
    assertEquals(
      "Dec 18, 2026 • 12:30",
      SheerPhotoMetadataFormatter.formatDateTime(epochSeconds, nyTz, Locale.US),
    )
    assertNull(SheerPhotoMetadataFormatter.formatDateTime(null, utcTz, Locale.US))
    assertNull(SheerPhotoMetadataFormatter.formatDateTime(0L, utcTz, Locale.US))

    assertEquals(
      epochSeconds,
      SheerPhotoMetadataFormatter.parseExifDateTimeSeconds("2026:12:18 17:30:00", utcTz),
    )
    assertNull(SheerPhotoMetadataFormatter.parseExifDateTimeSeconds("", utcTz))
    assertNull(SheerPhotoMetadataFormatter.parseExifDateTimeSeconds("2026-12-18 17:30:00", utcTz))
    assertNull(SheerPhotoMetadataFormatter.parseExifDateTimeSeconds("not-a-date", utcTz))
  }

  @Test
  fun `repository validates original backups and rejects missing, empty, corrupted, or traversal files`() =
    runBlocking<Unit>(Dispatchers.IO) {
      withTimeout(10_000L) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder)
        val originalsDir = File(context.filesDir, "sheer_originals").apply { mkdirs() }

        val validPhoto = samplePhoto(id = 1L, displayName = "SHEER_JUNE_VALID_4B")
        val validBackup = createValidJpeg(repository.originalCaptureFileFor(validPhoto.displayName))

        val missingPhoto = samplePhoto(id = 2L, displayName = "SHEER_JUNE_MISSING_4B")

        val emptyPhoto = samplePhoto(id = 3L, displayName = "SHEER_JUNE_EMPTY_4B")
        val emptyBackup =
          repository.originalCaptureFileFor(emptyPhoto.displayName).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(0))
          }

        val corruptPhoto = samplePhoto(id = 4L, displayName = "SHEER_JUNE_CORRUPT_4B")
        val corruptBackup =
          repository.originalCaptureFileFor(corruptPhoto.displayName).apply {
            parentFile?.mkdirs()
            writeText("not-a-real-jpeg-header-garbage")
          }

        val outsideFile = createValidJpeg(File(context.filesDir, "outside_escape_target.jpg"))
        val traversalPhoto = samplePhoto(id = 5L, displayName = "../outside_escape_target")

        try {
          val found = repository.findReadableOriginalBackup(validPhoto)
          assertNotNull("Expected valid backup to be returned", found)
          assertEquals(validBackup.canonicalPath, found?.canonicalPath)

          assertNull(repository.findReadableOriginalBackup(missingPhoto))
          assertNull(repository.findReadableOriginalBackup(emptyPhoto))
          assertNull(repository.findReadableOriginalBackup(corruptPhoto))
          assertNull(
            "Path traversal must never resolve outside sheer_originals",
            repository.findReadableOriginalBackup(traversalPhoto),
          )
          assertTrue(originalsDir.exists())
        } finally {
          validBackup.delete()
          emptyBackup.delete()
          corruptBackup.delete()
          outsideFile.delete()
        }
      }
    }

  @Test
  fun `loadPhotoCaptureInfo reads EXIF fallbacks and omits missing metadata safely`() =
    runBlocking<Unit>(Dispatchers.IO) {
      withTimeout(10_000L) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder)

        val photoFile = createValidJpeg(File(tempFolder.root, "SHEER_EXIF_FALLBACK.jpg"), 32, 24)
        ExifInterface(photoFile.absolutePath).apply {
          setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "SHEER SH-03 Frankie")
          setAttribute(ExifInterface.TAG_DATETIME, "2026:12:15 09:45:00")
          saveAttributes()
        }
        val expectedExifDate =
          SheerPhotoMetadataFormatter.parseExifDateTimeSeconds("2026:12:15 09:45:00")

        val photoWithExif =
          samplePhoto(
            id = 42L,
            uri = Uri.fromFile(photoFile),
            displayName = "SHEER_EXIF_FALLBACK",
            dateAddedSeconds = 0L,
            width = 32,
            height = 24,
            sizeBytes = photoFile.length(),
            profileCode = null,
          )
        val backup = createValidJpeg(repository.originalCaptureFileFor(photoWithExif.displayName))

        val minimalPhoto =
          samplePhoto(
            id = 43L,
            uri = Uri.fromFile(File(tempFolder.root, "does_not_exist.jpg")),
            displayName = "UNKNOWN_FRAME",
            dateAddedSeconds = 0L,
            width = 0,
            height = 0,
            sizeBytes = 0L,
            profileCode = null,
          )

        try {
          val info = repository.loadPhotoCaptureInfo(photoWithExif)
          assertEquals(42L, info.photoId)
          assertEquals("Frankie", info.profileName)
          assertEquals(expectedExifDate, info.dateTakenSeconds)
          assertEquals(32, info.width)
          assertEquals(24, info.height)
          assertEquals("4:3", info.aspectRatioLabel)
          assertEquals(photoFile.length(), info.sizeBytes)
          assertTrue(info.hasOriginalBackup)
          assertEquals(Uri.fromFile(backup), info.originalBackupUri)

          val minimalInfo = repository.loadPhotoCaptureInfo(minimalPhoto)
          assertEquals(43L, minimalInfo.photoId)
          assertNull(minimalInfo.profileName)
          assertNull(minimalInfo.dateTakenSeconds)
          assertEquals(0, minimalInfo.width)
          assertEquals(0, minimalInfo.height)
          assertNull(minimalInfo.aspectRatioLabel)
          assertEquals(0L, minimalInfo.sizeBytes)
          assertFalse(minimalInfo.hasOriginalBackup)
          assertNull(minimalInfo.originalBackupUri)
        } finally {
          backup.delete()
        }
      }
    }

  @Test
  fun `viewModel comparison switching, load failure recovery, and rapid photo navigation stay consistent`() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val settingsRepo = createIsolatedSettingsRepo(dsScope, "viewer_vm_test")
    val cameraController = SheerCameraController(application)

    val photoA = samplePhoto(id = 201L, displayName = "SHEER_JUNE_A", profileCode = "June")
    val photoB = samplePhoto(id = 202L, displayName = "SHEER_MABEL_B", profileCode = "Mabel")
    val backupUriA = Uri.parse("file:///tmp/sheer_originals/SHEER_JUNE_A.jpg")
    val deferredA = CompletableDeferred<PhotoCaptureInfo>()
    val infoB =
      PhotoCaptureInfo(
        photoId = 202L,
        profileName = "Mabel",
        dateTakenSeconds = 1_766_050_000L,
        width = 1200,
        height = 1200,
        aspectRatioLabel = "1:1",
        sizeBytes = 310_000L,
        hasOriginalBackup = false,
        originalBackupUri = null,
      )

    var useDeferredForA = false
    val fakeRepo =
      object : SheerGalleryRepository(application) {
        override suspend fun loadSheerPhotos(): List<SheerPhoto> = listOf(photoA, photoB)

        override suspend fun loadPhotoCaptureInfo(photo: SheerPhoto): PhotoCaptureInfo {
          return when (photo.id) {
            photoA.id ->
              if (useDeferredForA) {
                deferredA.await()
              } else {
                PhotoCaptureInfo(
                  photoId = photoA.id,
                  profileName = "June",
                  dateTakenSeconds = 1_766_000_000L,
                  width = 1600,
                  height = 1200,
                  aspectRatioLabel = "4:3",
                  sizeBytes = 500_000L,
                  hasOriginalBackup = true,
                  originalBackupUri = backupUriA,
                )
              }
            else -> infoB
          }
        }

        override suspend fun deletePhoto(photo: SheerPhoto): Boolean = photo.id == photoA.id
      }

    val viewModel =
      SheerViewModel(
        application = application,
        settingsRepository = settingsRepo,
        galleryRepository = fakeRepo,
        cameraController = cameraController,
        refreshOnInit = false,
      )

    try {
      // Load photoA with backup -> toggle ORIGINAL -> toggle back to SHEER
      viewModel.loadViewerPhoto(photoA)
      waitForUiState(viewModel) {
        !it.viewerState.isLoadingInfo && it.viewerState.captureInfo?.photoId == photoA.id
      }
      assertTrue(viewModel.uiState.value.viewerState.captureInfo?.hasOriginalBackup == true)
      assertEquals(PhotoComparisonVersion.SHEER, viewModel.uiState.value.viewerState.selectedVersion)

      viewModel.selectViewerVersion(PhotoComparisonVersion.ORIGINAL)
      assertEquals(PhotoComparisonVersion.ORIGINAL, viewModel.uiState.value.viewerState.selectedVersion)

      viewModel.selectViewerVersion(PhotoComparisonVersion.SHEER)
      assertEquals(PhotoComparisonVersion.SHEER, viewModel.uiState.value.viewerState.selectedVersion)

      // Stale photoId load failure must be ignored
      viewModel.selectViewerVersion(PhotoComparisonVersion.ORIGINAL)
      viewModel.onOriginalImageLoadFailed(photoB.id)
      assertEquals(PhotoComparisonVersion.ORIGINAL, viewModel.uiState.value.viewerState.selectedVersion)
      assertFalse(viewModel.uiState.value.viewerState.originalLoadFailed)

      // Matching photoId load failure reverts to SHEER, clears backup, sets notice
      viewModel.onOriginalImageLoadFailed(photoA.id)
      val failedState = viewModel.uiState.value.viewerState
      assertEquals(PhotoComparisonVersion.SHEER, failedState.selectedVersion)
      assertTrue(failedState.originalLoadFailed)
      assertFalse(failedState.captureInfo?.hasOriginalBackup == true)
      assertNull(failedState.captureInfo?.originalBackupUri)
      viewModel.clearViewerComparisonNotice()
      assertFalse(viewModel.uiState.value.viewerState.originalLoadFailed)

      // Photo without backup refuses switching to ORIGINAL
      viewModel.loadViewerPhoto(photoB)
      waitForUiState(viewModel) {
        !it.viewerState.isLoadingInfo && it.viewerState.captureInfo?.photoId == photoB.id
      }
      viewModel.selectViewerVersion(PhotoComparisonVersion.ORIGINAL)
      assertEquals(PhotoComparisonVersion.SHEER, viewModel.uiState.value.viewerState.selectedVersion)

      // Rapid navigation from slow photoA to fast photoB must never leak A's metadata into B
      useDeferredForA = true
      viewModel.loadViewerPhoto(photoA)
      assertEquals(photoA.id, viewModel.uiState.value.viewerState.photoId)
      assertNull(viewModel.uiState.value.viewerState.captureInfo)

      viewModel.loadViewerPhoto(photoB)
      waitForUiState(viewModel) {
        !it.viewerState.isLoadingInfo && it.viewerState.captureInfo?.photoId == photoB.id
      }
      deferredA.complete(
        PhotoCaptureInfo(
          photoId = photoA.id,
          profileName = "June",
          hasOriginalBackup = true,
          originalBackupUri = backupUriA,
        ),
      )
      shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(30L)
      shadowOf(Looper.getMainLooper()).idle()
      assertEquals(photoB.id, viewModel.uiState.value.viewerState.photoId)
      assertEquals("Mabel", viewModel.uiState.value.viewerState.captureInfo?.profileName)
      assertFalse(viewModel.uiState.value.viewerState.captureInfo?.hasOriginalBackup == true)

      // Deleting viewed photo resets viewerState only when deletion succeeds
      viewModel.deletePhoto(photoB) // fails in fakeRepo
      waitForUiState(viewModel) { it.galleryNotice != null }
      assertEquals(photoB.id, viewModel.uiState.value.viewerState.photoId)

      viewModel.loadViewerPhoto(photoA)
      assertEquals(photoA.id, viewModel.uiState.value.viewerState.photoId)
      viewModel.deletePhoto(photoA) // succeeds in fakeRepo
      waitForUiState(viewModel) { it.viewerState.photoId == null }
      assertNull(viewModel.uiState.value.viewerState.captureInfo)
    } finally {
      cameraController.unbind()
      dsScope.cancel()
    }
  }
}
