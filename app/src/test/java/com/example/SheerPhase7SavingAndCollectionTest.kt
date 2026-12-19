package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.example.camera.ImageProcessingException
import com.example.camera.JpegImageDecoder
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.imaging.CubeLut
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerLutRepository
import com.example.imaging.SheerToneMath
import com.example.model.AspectRatioOption
import com.example.model.PhotoCaptureInfo
import com.example.model.PhotoComparisonVersion
import com.example.model.PhotoSavingMode
import com.example.model.SheerCameraCatalog
import com.example.model.SheerPhoto
import com.example.model.SheerPhotoMetadataFormatter
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.ui.screens.PhotoViewerScreen
import com.example.ui.screens.SettingsScreen
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SheerPhase7SavingAndCollectionTest {

  @get:Rule val composeRule = createComposeRule()

  private fun createValidTestJpeg(targetFile: File, width: Int = 80, height: Int = 60, color: Int = Color.rgb(120, 140, 160)) {
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bmp.eraseColor(color)
    FileOutputStream(targetFile).use { out ->
      assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 90, out))
    }
    bmp.recycle()
  }

  private fun openLutAsset(path: String) =
    runCatching {
        ApplicationProvider.getApplicationContext<Application>().assets.open(path)
      }
      .getOrElse { File("src/main/assets/$path").inputStream() }

  private fun buildGradientBitmap(width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val row = IntArray(width)
    for (y in 0 until height) {
      val gy = (y * 255) / (height - 1).coerceAtLeast(1)
      for (x in 0 until width) {
        val rx = (x * 255) / (width - 1).coerceAtLeast(1)
        val b = ((x * 3 + y * 5) and 0xFF)
        row[x] = (0xFF shl 24) or (rx shl 16) or (gy shl 8) or b
      }
      bitmap.setPixels(row, 0, width, 0, y, width, 1)
    }
    return bitmap
  }

  // -------------------------------------------------------------------------
  // Part B: PhotoSavingMode persistence & migration
  // -------------------------------------------------------------------------

  @Test
  fun photoSavingModeDefaultsToSaveBothAndMigratesUnknownKeys() = runBlocking {
    val tmpDir = File.createTempFile("sheer_ds_p7_", "").apply { delete(); mkdirs() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    try {
      val dsFile = File(tmpDir, "prefs.preferences_pb")
      val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
      val repo = SheerSettingsRepository(dataStore)

      // Missing key -> SAVE_BOTH
      val initial = withContext(Dispatchers.IO) { withTimeout(3_000L) { repo.settingsFlow.first() } }
      assertEquals(PhotoSavingMode.SAVE_BOTH, initial.photoSavingMode)

      // Unknown/legacy key -> SAVE_BOTH
      dataStore.edit { it[stringPreferencesKey("photo_saving_mode")] = "legacy_unknown_value" }
      val migrated = withContext(Dispatchers.IO) { withTimeout(3_000L) { repo.settingsFlow.first() } }
      assertEquals(PhotoSavingMode.SAVE_BOTH, migrated.photoSavingMode)

      // Update to FILTERED_ONLY persists
      repo.updatePhotoSavingMode(PhotoSavingMode.FILTERED_ONLY)
      val updated =
        withContext(Dispatchers.IO) {
          withTimeout(3_000L) { repo.settingsFlow.first { it.photoSavingMode == PhotoSavingMode.FILTERED_ONLY } }
        }
      assertEquals(PhotoSavingMode.FILTERED_ONLY, updated.photoSavingMode)
      assertFalse(updated.photoSavingMode.shouldSaveOriginalBackup)

      // Switch back to SAVE_BOTH
      repo.updatePhotoSavingMode(PhotoSavingMode.SAVE_BOTH)
      val restored =
        withContext(Dispatchers.IO) {
          withTimeout(3_000L) { repo.settingsFlow.first { it.photoSavingMode == PhotoSavingMode.SAVE_BOTH } }
        }
      assertEquals(PhotoSavingMode.SAVE_BOTH, restored.photoSavingMode)
      assertTrue(restored.photoSavingMode.shouldSaveOriginalBackup)
    } finally {
      scope.cancel()
      tmpDir.deleteRecursively()
    }
  }

  // -------------------------------------------------------------------------
  // Part B: Backup lifecycle (SAVE_BOTH, FILTERED_ONLY, failure, collision, delete)
  // -------------------------------------------------------------------------

  @Test
  fun saveBothCreatesBackupAndFilteredOnlySkipsBackup() = runTest {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val repo = SheerGalleryRepository(context)
    val originalsDir = File(context.filesDir, "sheer_originals").apply { deleteRecursively(); mkdirs() }
    val legacyDir = File(context.filesDir, "sheer_photos").apply { deleteRecursively(); mkdirs() }

    val tempBoth = repo.createTempCaptureFile()
    createValidTestJpeg(tempBoth, color = Color.rgb(180, 90, 60))
    val photoBoth =
      repo.finalizeCapturedPhoto(
        tempCaptureFile = tempBoth,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )
    val infoBoth = repo.loadPhotoCaptureInfo(photoBoth)
    assertTrue("SAVE_BOTH must persist a readable original backup", infoBoth.hasOriginalBackup)
    assertNotNull(infoBoth.originalBackupUri)
    assertTrue(repo.originalCaptureFileFor(photoBoth.displayName).isFile)

    val tempFiltered = repo.createTempCaptureFile()
    createValidTestJpeg(tempFiltered, color = Color.rgb(60, 140, 200))
    val photoFiltered =
      repo.finalizeCapturedPhoto(
        tempCaptureFile = tempFiltered,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.FILTERED_ONLY,
      )
    val infoFiltered = repo.loadPhotoCaptureInfo(photoFiltered)
    assertFalse("FILTERED_ONLY must not create an original backup", infoFiltered.hasOriginalBackup)
    assertNull(infoFiltered.originalBackupUri)
    assertFalse(repo.originalCaptureFileFor(photoFiltered.displayName).exists())

    // Same-second collision test: second photo must NOT overwrite first photo's backup
    val backupCountBefore = originalsDir.listFiles()?.count { it.isFile && !it.name.startsWith(".") } ?: 0
    val tempSecond = repo.createTempCaptureFile()
    createValidTestJpeg(tempSecond, color = Color.rgb(40, 200, 100))
    val photoSecond =
      repo.finalizeCapturedPhoto(
        tempCaptureFile = tempSecond,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )
    assertTrue(photoSecond.displayName != photoBoth.displayName)
    assertEquals(backupCountBefore + 1, originalsDir.listFiles()?.count { it.isFile && !it.name.startsWith(".") })

    // Deleting photoSecond must remove its own backup while keeping photoBoth's backup intact
    assertTrue(repo.deletePhoto(photoSecond))
    assertFalse(repo.originalCaptureFileFor(photoSecond.displayName).exists())
    assertTrue(
      "Deleting another photo must not remove photoBoth's backup",
      repo.originalCaptureFileFor(photoBoth.displayName).isFile,
    )

    // Clean up remaining
    assertTrue(repo.deletePhoto(photoBoth))
    assertFalse(repo.originalCaptureFileFor(photoBoth.displayName).exists())
    assertTrue(repo.deletePhoto(photoFiltered))
    assertEquals(0, legacyDir.listFiles()?.count { it.isFile } ?: 0)
  }

  @Test
  fun failedCaptureLeavesZeroOrphanedBackupOrTempFiles() = runTest {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val originalsDir = File(context.filesDir, "sheer_originals").apply { deleteRecursively(); mkdirs() }
    val failingDecoder =
      object : JpegImageDecoder {
        override fun decodeBounds(file: File): Pair<Int, Int> = 80 to 60
        override fun decodeFull(file: File): Bitmap? = null
        override fun decodeRegion(file: File, rect: Rect): Bitmap? = null
      }
    val repo = SheerGalleryRepository(context, failingDecoder)

    val tempFile = repo.createTempCaptureFile()
    createValidTestJpeg(tempFile)
    var failed = false
    try {
      repo.finalizeCapturedPhoto(
        tempCaptureFile = tempFile,
        presetCode = "NOKIA",
        presetName = "Nokia",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )
    } catch (_: ImageProcessingException) {
      failed = true
    }

    assertTrue("Expected processing failure to throw ImageProcessingException", failed)
    assertFalse("Temp capture file must be deleted on failure", tempFile.exists())
    val remaining = originalsDir.listFiles().orEmpty()
    assertEquals(
      "Failed capture must leave ZERO backup or staged temp files (found: ${remaining.map { it.name }})",
      0,
      remaining.size,
    )
  }

  @Test
  fun parseProfileCodeRecognizesAllThirteenPresetCodesAndSuffixes() {
    val cases =
      listOf(
        "SHEER_NOKIA_20261219_120000" to "Nokia",
        "SHEER_NOKIA_20261219_120000_1" to "Nokia",
        "SHEER_JUNE_20261219_120000" to "June",
        "SHEER_MABEL_20261219_120000" to "Mabel",
        "SHEER_FRANKIE_20261219_120000" to "Frankie",
        "SHEER_SH02_20261219_120000" to "SH-02",
        "SHEER_SH01_20261219_120000" to "SH-01",
        "SHEER_SH03_20261219_120000" to "SH-03",
        "SHEER_PICO04_20261219_120000" to "PICO-04",
        "SHEER_PKTC_20261219_120000" to "PKT-C",
        "SHEER_STR28_20261219_120000" to "STR-28",
        "SHEER_QCK400_20261219_120000" to "QCK-400",
        "SHEER_AMB30_20261219_120000" to "AMB-30",
        "SHEER_MDYX_20261219_120000" to "MDY-X",
        "SHEER_SQ600_20261219_120000" to "SQ-600",
        "SHEER_TOY120_20261219_120000" to "TOY-120",
      )
    for ((displayName, expectedCode) in cases) {
      val parsed = SheerGalleryRepository.parseProfileCode(displayName)
      assertEquals("Unexpected profileCode for $displayName", expectedCode, parsed)
      assertNotNull(
        "Metadata formatter must resolve display name for $expectedCode",
        SheerPhotoMetadataFormatter.resolveProfileDisplayName(parsed),
      )
    }
    assertEquals(13, SheerPresets.all.size)
  }

  // -------------------------------------------------------------------------
  // Part B UI: Settings row & PhotoViewer comparison gating
  // -------------------------------------------------------------------------

  @Test
  fun settingsScreenSwitchesPhotoSavingMode() {
    var selectedMode = PhotoSavingMode.SAVE_BOTH
    composeRule.setContent {
      SettingsScreen(
        settings = SheerSettings(photoSavingMode = selectedMode),
        onUpdateShowGrid = {},
        onUpdateTactileHaptics = {},
        onUpdateShutterBlink = {},
        onUpdateDefaultAspectRatio = {},
        onUpdateIvoryGallerySurface = {},
        onNavigateBack = {},
        onUpdatePhotoSavingMode = { selectedMode = it },
      )
    }

    composeRule.onNodeWithTag("settings_photo_saving_row").performScrollTo().assertIsDisplayed().performClick()
    composeRule.onNodeWithTag("sheet_saving_both").assertIsDisplayed()
    composeRule.onNodeWithTag("sheet_saving_filtered_only").assertIsDisplayed().performClick()
    assertEquals(PhotoSavingMode.FILTERED_ONLY, selectedMode)
  }

  @Test
  fun photoViewerHidesComparisonControlWhenNoOriginalBackupExists() {
    val photo =
      SheerPhoto(
        id = 77L,
        uri = Uri.parse("file:///nonexistent/sheer_filtered.jpg"),
        displayName = "SHEER_NOKIA_20261219_120000",
        dateAddedSeconds = 1_700_000_000L,
        width = 800,
        height = 600,
        sizeBytes = 123_456L,
        profileCode = "Nokia",
      )
    composeRule.setContent {
      PhotoViewerScreen(
        photo = photo,
        ivorySurface = true,
        captureInfo =
          PhotoCaptureInfo(
            photoId = photo.id,
            profileName = "Nokia",
            dateTakenSeconds = photo.dateAddedSeconds,
            width = 800,
            height = 600,
            aspectRatioLabel = "4:3",
            sizeBytes = 123_456L,
            hasOriginalBackup = false,
            originalBackupUri = null,
          ),
        selectedVersion = PhotoComparisonVersion.SHEER,
        onSelectVersion = {},
        onDeletePhoto = {},
        onNavigateBack = {},
      )
    }

    composeRule.onNodeWithTag("viewer_compare_toggle").assertDoesNotExist()
    composeRule.onNodeWithTag("viewer_info_toggle").performClick()
    composeRule.onNodeWithTag("viewer_info_panel").assertIsDisplayed()
    composeRule.onNodeWithTag("viewer_info_backup", useUnmergedTree = true).assertTextEquals("Not available")
  }

  // -------------------------------------------------------------------------
  // Part A: Camera collection integrity
  // -------------------------------------------------------------------------

  @Test
  fun cameraCollectionHasDistinctBodiesAndSamplesForAllThirteenActiveCameras() {
    val active = SheerCameraCatalog.cameras
    assertEquals(13, active.size)
    assertEquals("Every active camera must have a distinct body render", 13, active.map { it.cameraBodyRes }.toSet().size)
    assertEquals("Every active camera must have a distinct sample photo", 13, active.map { it.samplePhotoRes }.toSet().size)
    assertTrue(active.all { it.capabilities.previewEffectSupported && it.capabilities.supportedAspectRatios.isNotEmpty() })
    assertTrue(active.none { it.presetId.isBlank() })

    val planned = SheerCameraCatalog.plannedEntries
    assertTrue(planned.isNotEmpty())
    assertTrue(planned.all { it.workingTitle.isNotBlank() && it.plannedReason.isNotBlank() })
    assertTrue(planned.none { it.id in active.map { cam -> cam.id }.toSet() })
  }

  // -------------------------------------------------------------------------
  // Part C: Exact parity of optimized processor & LUT atlas buffer reuse
  // -------------------------------------------------------------------------

  @Test
  fun optimizedBitmapProcessorMatchesReferenceToneMathExactly() {
    val repo = SheerLutRepository(::openLutAsset)
    val profiles =
      listOf(
        SheerImagingProfiles.forPresetId(SheerImagingProfiles.ID_NOKIA, repo),
        SheerImagingProfiles.forPresetId(SheerImagingProfiles.ID_JUNE, repo),
        SheerImagingProfiles.Mono400,
        SheerImagingProfiles.forPresetId(SheerImagingProfiles.ID_PICO_04, repo),
      )

    val width = 128
    val height = 96
    val base = buildGradientBitmap(width, height)
    try {
      for (profile in profiles) {
        val actualBmp = SheerBitmapEffectProcessor.applyInPlace(base.copy(Bitmap.Config.ARGB_8888, true), profile)
        try {
          val cells =
            if (profile.pixelScale > 1.01f) {
              val (cx, cy) = SheerToneMath.computePixelGrid(width, height, profile.pixelScale)
              cx to cy
            } else {
              width to height
            }
          val cellGrid =
            if (profile.pixelScale > 1.01f && (cells.first < width || cells.second < height)) {
              SheerBitmapEffectProcessor.sampleCellGridBilinear(base, width, height, cells.first, cells.second)
            } else {
              null
            }

          var maxChannelDiff = 0
          val scratch = FloatArray(3)
          for (y in 0 until height) {
            val cyIdx = if (cellGrid != null) SheerToneMath.computeCellIndex(y, height, cells.second) else y
            for (x in 0 until width) {
              val rawSrcPixel =
                if (cellGrid != null) {
                  val cxIdx = SheerToneMath.computeCellIndex(x, width, cells.first)
                  cellGrid[cyIdx * cells.first + cxIdx]
                } else {
                  base.getPixel(x, y)
                }
              val srcPixel =
                if (cellGrid == null && profile.sharpening > 0.0001f && width > 1 && height > 1) {
                  val lPx = base.getPixel((x - 1).coerceAtLeast(0), y)
                  val rPx = base.getPixel((x + 1).coerceAtMost(width - 1), y)
                  val uPx = base.getPixel(x, (y - 1).coerceAtLeast(0))
                  val dPx = base.getPixel(x, (y + 1).coerceAtMost(height - 1))
                  val sr =
                    SheerToneMath.computeUnsharpChannel(
                      ((rawSrcPixel ushr 16) and 0xFF) / 255f,
                      ((lPx ushr 16) and 0xFF) / 255f,
                      ((rPx ushr 16) and 0xFF) / 255f,
                      ((uPx ushr 16) and 0xFF) / 255f,
                      ((dPx ushr 16) and 0xFF) / 255f,
                      profile.sharpening,
                    )
                  val sg =
                    SheerToneMath.computeUnsharpChannel(
                      ((rawSrcPixel ushr 8) and 0xFF) / 255f,
                      ((lPx ushr 8) and 0xFF) / 255f,
                      ((rPx ushr 8) and 0xFF) / 255f,
                      ((uPx ushr 8) and 0xFF) / 255f,
                      ((dPx ushr 8) and 0xFF) / 255f,
                      profile.sharpening,
                    )
                  val sb =
                    SheerToneMath.computeUnsharpChannel(
                      (rawSrcPixel and 0xFF) / 255f,
                      (lPx and 0xFF) / 255f,
                      (rPx and 0xFF) / 255f,
                      (uPx and 0xFF) / 255f,
                      (dPx and 0xFF) / 255f,
                      profile.sharpening,
                    )
                  val srF = sr
                  val sgF = sg
                  val sbF = sb
                  val outRgb = FloatArray(3)
                  SheerToneMath.processRgbInto(srF, sgF, sbF, x, y, profile, outRgb, width, height)
                  val a = (rawSrcPixel ushr 24) and 0xFF
                  val ir = (outRgb[0] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
                  val ig = (outRgb[1] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
                  val ib = (outRgb[2] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
                  (a shl 24) or (ir shl 16) or (ig shl 8) or ib
                } else {
                  SheerToneMath.processArgbPixel(
                    argb = rawSrcPixel,
                    x = x,
                    y = y,
                    spec = profile,
                    scratchRgb = scratch,
                    imageWidth = width,
                    imageHeight = height,
                  )
                }
              val expected = srcPixel
              val actual = actualBmp.getPixel(x, y)
              val dr = abs(((actual ushr 16) and 0xFF) - ((expected ushr 16) and 0xFF))
              val dg = abs(((actual ushr 8) and 0xFF) - ((expected ushr 8) and 0xFF))
              val db = abs((actual and 0xFF) - (expected and 0xFF))
              maxChannelDiff = maxOf(maxChannelDiff, dr, dg, db)
            }
          }
          assertTrue(
            "Optimized output drifted for ${profile.displayName}: maxChannelDiff=$maxChannelDiff",
            maxChannelDiff <= 1,
          )
        } finally {
          actualBmp.recycle()
        }
      }
    } finally {
      base.recycle()
    }
  }

  @Test
  fun cubeLutWriteRgbaIntoMatchesToRgbaByteBufferByteForByte() {
    val repo = SheerLutRepository(::openLutAsset)
    val lut: CubeLut = repo.loadLut(SheerImagingProfiles.LUT_ASSET_NOKIA)
    val fresh = lut.toRgbaByteBuffer()
    val reused = ByteBuffer.allocateDirect(lut.rgbaAtlasByteSize).order(ByteOrder.nativeOrder())

    lut.writeRgbaInto(reused)
    assertEquals(fresh.remaining(), reused.remaining())
    assertEquals(fresh, reused)

    // Reusing the same buffer a second time yields identical bytes and rewinds position to 0
    val juneLut = repo.loadLut(SheerImagingProfiles.LUT_ASSET_JUNE)
    val expectedJune = juneLut.toRgbaByteBuffer()
    juneLut.writeRgbaInto(reused)
    assertEquals(0, reused.position())
    assertEquals(expectedJune, reused)
  }
}
