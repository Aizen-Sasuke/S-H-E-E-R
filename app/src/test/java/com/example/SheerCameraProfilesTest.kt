package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.Looper
import android.util.Range
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraBackend
import com.example.camera.CameraBindConfig
import com.example.camera.CameraBindState
import com.example.camera.CameraProviderHandle
import com.example.camera.CameraSessionHandle
import com.example.camera.SheerCameraController
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.imaging.CubeLut
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.LutAssetLoadException
import com.example.imaging.SheerGlPreviewProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerLutRepository
import com.example.imaging.SheerToneMath
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.SheerPresets
import com.example.viewmodel.SheerViewModel
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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
class SheerCameraProfilesTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private class TestLifecycleOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle
      get() = registry
  }

  private class FakeSession(
    override val minZoom: Float = 1.0f,
    override val maxZoom: Float = 4.0f,
    override val hasFlash: Boolean = true,
    override val exposureRange: Range<Int> = Range(-4, 4),
    override val exposureStepEv: Float = 0.5f,
    override val previewEffectActive: Boolean = true,
    private val captureWriter: ((ImageCapture.OutputFileOptions) -> Unit)? = null,
  ) : CameraSessionHandle {
    val profileHistory = mutableListOf<ImagingProfileSpec>()

    override fun setFlashMode(flashMode: FlashMode) {}

    override fun setTargetRotation(rotation: Int) {}

    override fun applyZoom(zoomRatio: Float) {}

    override fun applyExposureEv(targetEv: Float) {}

    override fun setImagingProfile(profile: ImagingProfileSpec) {
      profileHistory.add(profile)
    }

    override fun release() {}

    override fun takePicture(
      outputOptions: ImageCapture.OutputFileOptions,
      onSuccess: (Uri?) -> Unit,
      onError: (String) -> Unit,
    ) {
      captureWriter?.invoke(outputOptions)
      onSuccess(Uri.parse("file:///tmp/fake_profile_capture.jpg"))
    }
  }

  private class FakeBackend(
    private val captureWriter: ((ImageCapture.OutputFileOptions) -> Unit)? = null,
  ) : CameraBackend {
    var bindCount = 0
    val sessions = mutableListOf<FakeSession>()

    override fun requestProvider(
      onSuccess: (CameraProviderHandle) -> Unit,
      onError: (Throwable) -> Unit,
    ) {
      val provider =
        object : CameraProviderHandle {
          override fun hasCamera(lensFacing: CameraLensFacing): Boolean = true

          override fun unbindAll() {}

          override fun bind(
            lifecycleOwner: LifecycleOwner,
            surfaceProvider: Preview.SurfaceProvider?,
            config: CameraBindConfig,
            flashMode: FlashMode,
            imagingProfile: ImagingProfileSpec,
            usePreviewEffect: Boolean,
            onPreviewEffectError: (Throwable) -> Unit,
          ): CameraSessionHandle {
            bindCount++
            return FakeSession(captureWriter = captureWriter).also {
              it.setImagingProfile(imagingProfile)
              sessions.add(it)
            }
          }
        }
      onSuccess(provider)
    }
  }

  @Test
  fun `bundled LUT assets load cleanly, cache instances, and fail explicitly when missing or malformed`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = SheerLutRepository(context)

    val juneLut = repo.loadLut(SheerImagingProfiles.LUT_ASSET_JUNE)
    val mabelLut = repo.loadLut(SheerImagingProfiles.LUT_ASSET_MABEL)
    val frankieLut = repo.loadLut(SheerImagingProfiles.LUT_ASSET_FRANKIE)

    assertEquals(33, juneLut.size)
    assertEquals(33, mabelLut.size)
    assertEquals(33, frankieLut.size)
    assertEquals(198, juneLut.atlasWidth)
    assertEquals(198, juneLut.atlasHeight)
    assertNotEquals(juneLut, mabelLut)
    assertNotEquals(mabelLut, frankieLut)

    // Subsequent loads reuse exact cached instance
    assertSame(juneLut, repo.loadLut(SheerImagingProfiles.LUT_ASSET_JUNE))
    assertSame(mabelLut, repo.loadLut(SheerImagingProfiles.LUT_ASSET_MABEL))
    assertSame(frankieLut, repo.loadLut(SheerImagingProfiles.LUT_ASSET_FRANKIE))
    assertEquals(3, repo.cachedCount())

    val p1 = SheerImagingProfiles.forPresetId("june", repo)
    val p2 = SheerImagingProfiles.forPresetId("june", repo)
    assertSame(p1.lut?.lut, p2.lut?.lut)

    // Missing asset throws LutAssetLoadException (no silent identity fallback)
    val missingError =
      runCatching { repo.loadLut("luts/does_not_exist.cube") }.exceptionOrNull()
    assertTrue(missingError is LutAssetLoadException)

    // Malformed .cube asset throws LutAssetLoadException (no silent identity fallback)
    val malformedRepo =
      SheerLutRepository {
        ByteArrayInputStream("LUT_1D_SIZE 4\n0.0 0.0 0.0\n".toByteArray())
      }
    val malformedError =
      runCatching {
        SheerImagingProfiles.forPresetId("june", malformedRepo)
      }.exceptionOrNull()
    assertTrue(malformedError is LutAssetLoadException)

    // Uninitialized null repository fails explicitly for LUT-backed camera IDs
    val noRepoError =
      runCatching {
        SheerImagingProfiles.forPresetId("mabel", lutRepository = null)
      }.exceptionOrNull()
    assertTrue(noRepoError is LutAssetLoadException)
  }

  @Test
  fun `June, Mabel, and Frankie exhibit distinct early-2000s personalities and sane skin and neutral tones`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = SheerLutRepository(context)
    val june = SheerImagingProfiles.forPresetId("june", repo).copy(sensorNoiseAmount = 0f)
    val mabel = SheerImagingProfiles.forPresetId("mabel", repo).copy(sensorNoiseAmount = 0f)
    val frankie = SheerImagingProfiles.forPresetId("frankie", repo).copy(sensorNoiseAmount = 0f)

    // Neutral gray ramp must remain monotonic and within [0, 1] for all three cameras
    val graySteps = listOf(0.0f, 0.12f, 0.25f, 0.50f, 0.72f, 0.88f, 1.0f)
    listOf("June" to june, "Mabel" to mabel, "Frankie" to frankie).forEach { (name, profile) ->
      var prevLuma = -1f
      graySteps.forEach { v ->
        val (r, g, b) = SheerToneMath.processRgbNormalized(v, v, v, 10, 10, profile)
        assertTrue("$name channel out of range at $v", r in 0f..1f && g in 0f..1f && b in 0f..1f)
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        assertTrue("$name tone ramp not monotonic at $v ($luma <= $prevLuma)", luma >= prevLuma - 0.0005f)
        prevLuma = luma
      }
    }

    // Cross-profile distinctiveness on representative colors
    val representativeColors =
      listOf(
        Triple(0.12f, 0.12f, 0.12f),
        Triple(0.50f, 0.50f, 0.50f),
        Triple(0.76f, 0.56f, 0.44f),
        Triple(0.88f, 0.18f, 0.18f),
        Triple(0.20f, 0.42f, 0.85f),
      )
    fun maxPairwiseDiff(a: ImagingProfileSpec, b: ImagingProfileSpec): Float {
      var best = 0f
      representativeColors.forEach { (cr, cg, cb) ->
        val outA = SheerToneMath.processRgbNormalized(cr, cg, cb, 0, 0, a)
        val outB = SheerToneMath.processRgbNormalized(cr, cg, cb, 0, 0, b)
        best = max(best, abs(outA.first - outB.first))
        best = max(best, abs(outA.second - outB.second))
        best = max(best, abs(outA.third - outB.third))
      }
      return best
    }
    assertTrue("June and Mabel must be clearly distinct", maxPairwiseDiff(june, mabel) > 0.08f)
    assertTrue("Mabel and Frankie must be clearly distinct", maxPairwiseDiff(mabel, frankie) > 0.08f)
    assertTrue("June and Frankie must be clearly distinct", maxPairwiseDiff(june, frankie) > 0.04f)

    // June: anchored blacks, slightly warm-neutral daylight midgray, crisp sky blue
    val juneBlack = SheerToneMath.processRgbNormalized(0f, 0f, 0f, 0, 0, june)
    assertTrue(juneBlack.first < 0.01f && juneBlack.third < 0.01f)
    val juneMid = SheerToneMath.processRgbNormalized(0.5f, 0.5f, 0.5f, 0, 0, june)
    assertTrue("June midgray should lean warm-neutral", juneMid.first > juneMid.third)

    // Mabel: cooler shadow tint on dark grays, punchier snapshot spread, controlled reds
    val mabelDark = SheerToneMath.processRgbNormalized(0.12f, 0.12f, 0.12f, 0, 0, mabel)
    assertTrue(
      "Mabel shadows should lean cooler slate (B=${mabelDark.third} > R=${mabelDark.first})",
      mabelDark.third > mabelDark.first,
    )
    val mabelHigh = SheerToneMath.processRgbNormalized(0.88f, 0.88f, 0.88f, 0, 0, mabel)
    val mabelSpread = luma(mabelHigh) - luma(mabelDark)
    val juneDark = SheerToneMath.processRgbNormalized(0.12f, 0.12f, 0.12f, 0, 0, june)
    val juneHigh = SheerToneMath.processRgbNormalized(0.88f, 0.88f, 0.88f, 0, 0, june)
    assertTrue(
      "Mabel snapshot contrast spread should exceed June",
      mabelSpread > (luma(juneHigh) - luma(juneDark)),
    )
    val mabelRed = SheerToneMath.processRgbNormalized(0.88f, 0.18f, 0.18f, 0, 0, mabel)
    val juneRed = SheerToneMath.processRgbNormalized(0.88f, 0.18f, 0.18f, 0, 0, june)
    assertTrue("Mabel should tame hot reds below June", mabelRed.first < juneRed.first)

    // Frankie: warmest midtones, lifted forgiving shadow detail, highest grain
    val frankieDark = SheerToneMath.processRgbNormalized(0.12f, 0.12f, 0.12f, 0, 0, frankie)
    val frankieMid = SheerToneMath.processRgbNormalized(0.50f, 0.50f, 0.50f, 0, 0, frankie)
    assertTrue(
      "Frankie low-light shadows should be lifted above June & Mabel",
      luma(frankieDark) > luma(juneDark) && luma(juneDark) > luma(mabelDark),
    )
    assertTrue(
      "Frankie tungsten bias (R-B) should exceed June and Mabel",
      (frankieMid.first - frankieMid.third) > (juneMid.first - juneMid.third) &&
        (frankieMid.first - frankieMid.third) > (mabelDark.first - mabelDark.third),
    )

    // Check configured grain ordering
    val fullJune = SheerImagingProfiles.forPresetId("june", repo)
    val fullMabel = SheerImagingProfiles.forPresetId("mabel", repo)
    val fullFrankie = SheerImagingProfiles.forPresetId("frankie", repo)
    assertTrue(fullFrankie.sensorNoiseAmount > fullMabel.sensorNoiseAmount)
    assertTrue(fullMabel.sensorNoiseAmount > fullJune.sensorNoiseAmount)

    // Skin tones must preserve natural R > G > B warmth without green or magenta corruption
    val skinTones =
      listOf(
        Triple(0.84f, 0.67f, 0.56f),
        Triple(0.68f, 0.48f, 0.36f),
        Triple(0.38f, 0.24f, 0.18f),
      )
    listOf(june, mabel, frankie).forEach { profile ->
      skinTones.forEach { (sr, sg, sb) ->
        val (or, og, ob) = SheerToneMath.processRgbNormalized(sr, sg, sb, 12, 12, profile)
        assertTrue(
          "Skin tone sanity violated for ${profile.displayName}: ($or, $og, $ob)",
          or > og && og > ob,
        )
      }
    }
  }

  @Test
  fun `CPU SheerToneMath and GPU 2D-atlas shader sampling match within 8-bit texture quantization for June, Mabel, Frankie`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = SheerLutRepository(context)
    val profiles =
      listOf(
        SheerImagingProfiles.forPresetId("june", repo),
        SheerImagingProfiles.forPresetId("mabel", repo),
        SheerImagingProfiles.forPresetId("frankie", repo),
      )

    val steps = listOf(0.0f, 0.20f, 0.45f, 0.72f, 1.0f)
    val cpuOut = FloatArray(3)
    val gpuOut = FloatArray(3)

    profiles.forEach { profile ->
      val noiseFreeProfile = profile.copy(sensorNoiseAmount = 0f, chromaNoiseAmount = 0f)
      val lut = profile.lut!!.lut
      val atlas = lut.toRgbaByteBuffer()
      var maxDelta = 0f

      for (r in steps) {
        for (g in steps) {
          for (b in steps) {
            SheerToneMath.processRgbInto(r, g, b, 17, 29, noiseFreeProfile, cpuOut)
            simulateFragmentShader(noiseFreeProfile, atlas, r, g, b, gpuOut)
            for (c in 0..2) {
              val diff = abs(cpuOut[c] - gpuOut[c])
              if (diff > maxDelta) maxDelta = diff
              assertEquals(
                "${profile.displayName} GPU/CPU mismatch at ($r,$g,$b) ch=$c",
                cpuOut[c],
                gpuOut[c],
                0.008f,
              )
            }
          }
        }
      }
      assertTrue("Max deterministic delta should remain <= 0.008 (was $maxDelta)", maxDelta <= 0.008f)

      // With active sensor noise, CPU & GPU stay within 8-bit LUT precision + bounded noise envelope
      val (nr, ng, nb) = SheerToneMath.processRgbNormalized(0.55f, 0.45f, 0.38f, 17, 29, profile)
      simulateFragmentShader(profile, atlas, 0.55f, 0.45f, 0.38f, gpuOut, pixelX = 17, pixelY = 29)
      val noiseBound = 0.008f + 2.0f * (profile.sensorNoiseAmount + profile.chromaNoiseAmount)
      assertEquals(nr, gpuOut[0], noiseBound)
      assertEquals(ng, gpuOut[1], noiseBound)
      assertEquals(nb, gpuOut[2], noiseBound)
    }
  }

  @Test
  fun `live switching among June, Mabel, Frankie, and Mono 400 updates camera controller without restart`() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    val backend = FakeBackend()
    val controller = SheerCameraController(backend, Executor { it.run() })
    val settingsRepo = SheerSettingsRepository(application)
    val galleryRepo = SheerGalleryRepository(application)
    val lutRepo = SheerLutRepository(application)
    lutRepo.preload(SheerImagingProfiles.ALL_LUT_ASSETS)

    val viewModel =
      SheerViewModel(
        application = application,
        settingsRepository = settingsRepo,
        galleryRepository = galleryRepo,
        cameraController = controller,
        refreshOnInit = false,
        lutRepository = lutRepo,
      )
    val lifecycle = TestLifecycleOwner()
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    assertEquals(1, backend.bindCount)

    listOf("june", "mabel", "frankie", "sh_02").forEach { id ->
      val preset = SheerPresets.findById(id)
      viewModel.selectPreset(preset)
      shadowOf(Looper.getMainLooper()).idle()
      assertEquals(id, controller.currentImagingProfile().id)
    }

    assertEquals("Camera must NOT restart when switching virtual cameras", 1, backend.bindCount)
    val historyIds = backend.sessions.single().profileHistory.map { it.id }
    assertTrue(historyIds.containsAll(listOf("june", "mabel", "frankie", "sh_02")))

    // Legacy IDs migrate cleanly while Mono 400 and named cameras stay intact
    assertEquals("june", SheerPresets.normalizePresetId("sh_01"))
    assertEquals("frankie", SheerPresets.normalizePresetId("sh_03"))
    assertEquals("sh_02", SheerPresets.normalizePresetId("sh_02"))
    assertEquals("mabel", SheerPresets.normalizePresetId("mabel"))

    // Verify public camera names do not leak SH-01 / sh_03
    assertTrue(
      SheerPresets.all.none {
        it.id == "sh_01" || it.id == "sh_03" || it.code == "SH-01" || it.code == "SH-03"
      },
    )

    // Verify GL preview processor accepts June/Mabel/Frankie profiles cleanly
    val glProcessor = SheerGlPreviewProcessor(SheerImagingProfiles.forPresetId("june", lutRepo))
    glProcessor.updateProfile(SheerImagingProfiles.forPresetId("mabel", lutRepo))
    assertEquals("mabel", glProcessor.activeProfile().id)
    glProcessor.updateProfile(SheerImagingProfiles.forPresetId("frankie", lutRepo))
    assertEquals("frankie", glProcessor.activeProfile().id)
    glProcessor.release()
  }

  @Test
  fun `full JPEG capture pipeline saves June, Mabel, Frankie photos with distinct outputs, EXIF, and backups`() =
    runBlocking {
      val context = ApplicationProvider.getApplicationContext<Context>()
      val originalsDir = File(context.filesDir, "sheer_originals").apply { deleteRecursively() }
      val photosDir = File(context.filesDir, "sheer_photos").apply { deleteRecursively() }
      context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }

      val lutRepo = SheerLutRepository(context)
      val galleryRepo = SheerGalleryRepository(context)

      fun writeTestScene(file: File) {
        val bmp = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888)
        for (y in 0 until 60) {
          for (x in 0 until 80) {
            val c =
              when {
                y < 20 -> Color.rgb(55, 110, 215) // sky
                y < 40 -> Color.rgb(195, 145, 115) // warm skin
                else -> Color.rgb(36, 36, 36) // indoor shadow
              }
            bmp.setPixel(x, y, c)
          }
        }
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 96, it) }
        bmp.recycle()
      }

      val centerPixels = mutableMapOf<String, Int>()
      listOf("june", "mabel", "frankie").forEach { presetId ->
        val preset = SheerPresets.findById(presetId)
        val profile = SheerImagingProfiles.forPresetId(presetId, lutRepo)
        val tempFile = galleryRepo.createTempCaptureFile()
        writeTestScene(tempFile)

        val saved =
          galleryRepo.finalizeCapturedPhoto(
            tempCaptureFile = tempFile,
            presetCode = preset.code,
            presetName = preset.name,
            targetAspectRatio = AspectRatioOption.RATIO_4_3,
            imagingProfile = profile,
          )

        assertTrue(saved.displayName.startsWith("SHEER_${preset.code}_"))
        assertEquals(preset.name, saved.profileCode)
        assertEquals(preset.name, SheerGalleryRepository.parseProfileCode(saved.displayName))

        val backupFile = galleryRepo.originalCaptureFileFor(saved.displayName)
        assertTrue("Original backup must be created for ${preset.name}", backupFile.exists())

        val persistedBytes =
          if (saved.uri.scheme == "file") {
            File(saved.uri.path!!).readBytes()
          } else {
            context.contentResolver.openInputStream(saved.uri)!!.use { it.readBytes() }
          }
        assertTrue("Persisted JPEG must be non-empty", persistedBytes.isNotEmpty())

        val exif = ByteArrayInputStream(persistedBytes).use { ExifInterface(it) }
        assertEquals(
          "SHEER ${preset.name}",
          exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION),
        )
        assertEquals("SHEER", exif.getAttribute(ExifInterface.TAG_SOFTWARE))

        val decoded = BitmapFactory.decodeByteArray(persistedBytes, 0, persistedBytes.size)
        assertNotNull(decoded)
        centerPixels[presetId] = decoded.getPixel(40, 30)
        decoded.recycle()
      }

      assertNotEquals(centerPixels["june"], centerPixels["mabel"])
      assertNotEquals(centerPixels["mabel"], centerPixels["frankie"])
      assertNotEquals(centerPixels["june"], centerPixels["frankie"])

      // Legacy metadata filename parsing compatibility preserved
      assertEquals("SH-01", SheerGalleryRepository.parseProfileCode("SHEER_SH01_20261218_120000"))
      assertEquals("SH-02", SheerGalleryRepository.parseProfileCode("SHEER_SH02_20261218_120000"))
      assertEquals("SH-03", SheerGalleryRepository.parseProfileCode("SHEER_SH03_20261218_120000"))

      originalsDir.deleteRecursively()
      photosDir.deleteRecursively()
      Unit
    }

  @Test
  fun `viewModel surfaces explicit error instead of saving unprocessed photo if LUT asset fails to load`() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    application.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    File(application.filesDir, "sheer_photos").deleteRecursively()

    val backend =
      FakeBackend(
        captureWriter = { options ->
          val targetField = ImageCapture.OutputFileOptions::class.java.getDeclaredField("mFile")
          targetField.isAccessible = true
          val targetFile = targetField.get(options) as? File
          val bmp = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
          if (targetFile != null) {
            FileOutputStream(targetFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
          }
          bmp.recycle()
        },
      )
    val failingLutRepo = SheerLutRepository { throw java.io.FileNotFoundException("Missing test LUT") }
    val controller = SheerCameraController(backend, Executor { it.run() })
    val galleryRepo = SheerGalleryRepository(application)
    val settingsRepo = SheerSettingsRepository(application)
    val viewModel =
      SheerViewModel(
        application = application,
        settingsRepository = settingsRepo,
        galleryRepository = galleryRepo,
        cameraController = controller,
        refreshOnInit = false,
        lutRepository = failingLutRepo,
      )
    val lifecycle = TestLifecycleOwner()
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )

    viewModel.selectPreset(SheerPresets.findById("frankie"))
    viewModel.onShutterPressed()
    for (attempt in 0 until 40) {
      shadowOf(Looper.getMainLooper()).idle()
      if (!viewModel.uiState.value.isCapturing && viewModel.uiState.value.statusMessage != null) {
        break
      }
      Thread.sleep(25L)
    }

    val state = viewModel.uiState.value
    assertFalse(state.isCapturing)
    assertTrue("No photo may be saved when LUT asset fails", state.photos.isEmpty())
    assertFalse(state.statusMessage == "Frame saved")
    assertTrue(
      "Expected explicit LUT load error message (was: ${state.statusMessage})",
      state.statusMessage?.contains("LUT", ignoreCase = true) == true,
    )
  }

  private fun luma(rgb: Triple<Float, Float, Float>): Float =
    0.2126f * rgb.first + 0.7152f * rgb.second + 0.0722f * rgb.third

  /**
   * Simulates the full fragment shader color pipeline in [SheerGlPreviewProcessor.FRAGMENT_SHADER]:
   * 3D LUT RGBA8 2D-atlas sample -> saturation -> applyToneCurve -> optional spatial noise.
   */
  private fun simulateFragmentShader(
    profile: ImagingProfileSpec,
    atlas: ByteBuffer,
    r: Float,
    g: Float,
    b: Float,
    outRgb: FloatArray,
    pixelX: Int = 0,
    pixelY: Int = 0,
  ) {
    var curR = r.coerceIn(0f, 1f)
    var curG = g.coerceIn(0f, 1f)
    var curB = b.coerceIn(0f, 1f)

    val lutSpec = profile.lut
    if (lutSpec != null && lutSpec.intensity > 0f) {
      val lut = lutSpec.lut
      val nr = ((curR - lut.domainMinR) * lut.domainInvRangeR).coerceIn(0f, 1f)
      val ng = ((curG - lut.domainMinG) * lut.domainInvRangeG).coerceIn(0f, 1f)
      val nb = ((curB - lut.domainMinB) * lut.domainInvRangeB).coerceIn(0f, 1f)

      val maxIndex = (lut.size - 1).toFloat()
      val blueCoord = nb * maxIndex
      val slice0 = floor(blueCoord)
      val slice1 = min(slice0 + 1f, maxIndex)
      val sliceFrac = blueCoord - slice0

      val cols = lut.gridCols.toFloat()
      val row0 = floor((slice0 + 0.1f) / cols)
      val col0Tile = floor(slice0 - row0 * cols + 0.5f)
      val row1 = floor((slice1 + 0.1f) / cols)
      val col1Tile = floor(slice1 - row1 * cols + 0.5f)

      val atlasW = lut.atlasWidth.toFloat()
      val atlasH = lut.atlasHeight.toFloat()
      val stepX = lut.size / atlasW
      val stepY = lut.size / atlasH
      val scaleX = maxIndex / atlasW
      val scaleY = maxIndex / atlasH
      val halfX = 0.5f / atlasW
      val halfY = 0.5f / atlasH

      val u0 = col0Tile * stepX + halfX + nr * scaleX
      val v0 = row0 * stepY + halfY + ng * scaleY
      val u1 = col1Tile * stepX + halfX + nr * scaleX
      val v1 = row1 * stepY + halfY + ng * scaleY

      val c0 = sampleTexture2DLinear(atlas, lut.atlasWidth, lut.atlasHeight, u0, v0)
      val c1 = sampleTexture2DLinear(atlas, lut.atlasWidth, lut.atlasHeight, u1, v1)
      val lutR = (c0[0] + (c1[0] - c0[0]) * sliceFrac).coerceIn(0f, 1f)
      val lutG = (c0[1] + (c1[1] - c0[1]) * sliceFrac).coerceIn(0f, 1f)
      val lutB = (c0[2] + (c1[2] - c0[2]) * sliceFrac).coerceIn(0f, 1f)

      curR = (curR + (lutR - curR) * lutSpec.intensity).coerceIn(0f, 1f)
      curG = (curG + (lutG - curG) * lutSpec.intensity).coerceIn(0f, 1f)
      curB = (curB + (lutB - curB) * lutSpec.intensity).coerceIn(0f, 1f)
    }

    if (abs(profile.saturation - 1.0f) >= 0.0001f) {
      val satLuma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      curR = (satLuma + (curR - satLuma) * profile.saturation).coerceIn(0f, 1f)
      curG = (satLuma + (curG - satLuma) * profile.saturation).coerceIn(0f, 1f)
      curB = (satLuma + (curB - satLuma) * profile.saturation).coerceIn(0f, 1f)
    }

    if (abs(profile.contrast - 1.0f) >= 0.0001f ||
      abs(profile.shadowLift) >= 0.0001f ||
      abs(profile.highlightRollOff) >= 0.0001f
    ) {
      val luma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val target =
        SheerToneMath.applyToneCurve(
          luma,
          profile.contrast,
          profile.shadowLift,
          profile.highlightRollOff,
        )
      if (luma > 0.0005f) {
        val ratio = target / luma
        curR = (curR * ratio).coerceIn(0f, 1f)
        curG = (curG * ratio).coerceIn(0f, 1f)
        curB = (curB * ratio).coerceIn(0f, 1f)
      } else {
        curR = target
        curG = target
        curB = target
      }
    }

    if (profile.sensorNoiseAmount > 0f || profile.chromaNoiseAmount > 0f) {
      val luma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val guard = min(luma * 8.0f, 1.0f) * min((1.0f - luma) * 8.0f, 1.0f)
      val lumaNoise =
        if (profile.sensorNoiseAmount > 0f) {
          val noiseEnv = SheerToneMath.computeNoiseEnvelope(luma, profile.shadowNoiseBoost)
          SheerToneMath.spatialHashSigned(pixelX, pixelY) *
            profile.sensorNoiseAmount *
            noiseEnv *
            guard
        } else {
          0f
        }
      if (profile.chromaNoiseAmount > 0f) {
        val chromaAmp =
          profile.chromaNoiseAmount *
            SheerToneMath.computeChromaNoiseEnvelope(luma) *
            guard
        val dR =
          SheerToneMath.spatialHashSignedOffset(
            pixelX,
            pixelY,
            SheerToneMath.CHROMA_R_OFFSET_X,
            SheerToneMath.CHROMA_R_OFFSET_Y,
          ) * chromaAmp
        val dB =
          SheerToneMath.spatialHashSignedOffset(
            pixelX,
            pixelY,
            SheerToneMath.CHROMA_B_OFFSET_X,
            SheerToneMath.CHROMA_B_OFFSET_Y,
          ) * chromaAmp
        val dG = SheerToneMath.CHROMA_GREEN_COUNTER * (dR + dB)
        curR = (curR + lumaNoise + dR).coerceIn(0f, 1f)
        curG = (curG + lumaNoise + dG).coerceIn(0f, 1f)
        curB = (curB + lumaNoise + dB).coerceIn(0f, 1f)
      } else {
        curR = (curR + lumaNoise).coerceIn(0f, 1f)
        curG = (curG + lumaNoise).coerceIn(0f, 1f)
        curB = (curB + lumaNoise).coerceIn(0f, 1f)
      }
    }

    outRgb[0] = curR
    outRgb[1] = curG
    outRgb[2] = curB
  }

  private fun sampleTexture2DLinear(
    atlas: ByteBuffer,
    width: Int,
    height: Int,
    u: Float,
    v: Float,
  ): FloatArray {
    val tx = (u * width - 0.5f).coerceIn(0f, (width - 1).toFloat())
    val ty = (v * height - 0.5f).coerceIn(0f, (height - 1).toFloat())
    val x0 = floor(tx).toInt().coerceIn(0, width - 1)
    val y0 = floor(ty).toInt().coerceIn(0, height - 1)
    val x1 = (x0 + 1).coerceIn(0, width - 1)
    val y1 = (y0 + 1).coerceIn(0, height - 1)
    val fx = (tx - x0).coerceIn(0f, 1f)
    val fy = (ty - y0).coerceIn(0f, 1f)

    fun readTexel(x: Int, y: Int, ch: Int): Float {
      val idx = ((y * width) + x) * 4 + ch
      return (atlas.get(idx).toInt() and 0xFF) / 255.0f
    }

    return FloatArray(3) { ch ->
      val p00 = readTexel(x0, y0, ch)
      val p10 = readTexel(x1, y0, ch)
      val p01 = readTexel(x0, y1, ch)
      val p11 = readTexel(x1, y1, ch)
      val top = p00 + (p10 - p00) * fx
      val bot = p01 + (p11 - p01) * fx
      top + (bot - top) * fy
    }
  }
}
