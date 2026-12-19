package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.util.Range
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraBackend
import com.example.camera.CameraBindConfig
import com.example.camera.CameraProviderHandle
import com.example.camera.CameraSessionHandle
import com.example.camera.SheerCameraController
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.feedback.DeviceShutterPolicy
import com.example.feedback.SheerShutterSoundPlayer
import com.example.feedback.ShutterSoundBackend
import com.example.feedback.ShutterSoundProfile
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerToneMath
import com.example.model.AntiFlickerMode
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.SheerSettings
import com.example.ui.screens.SettingsScreen
import com.example.viewmodel.SheerViewModel
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Image-level mathematical parity tests for the unified cell-center pixelation model
 * and unit/UI tests for the Camera2 anti-flicker (AE antibanding) setting.
 *
 * IMPORTANT SCOPE NOTE:
 * These tests verify mathematical parity between SHEER's CPU capture processor
 * ([SheerBitmapEffectProcessor]) and an independent floating-point reference implementation
 * of the GLSL fragment shader cell-center + `GL_LINEAR` + `GL_CLAMP_TO_EDGE` sampling formula
 * used in [com.example.imaging.SheerGlPreviewProcessor]. They do NOT execute OpenGL ES shaders
 * on physical GPU hardware; real hardware GPU validation (OES YUV-to-RGB conversion, driver
 * texture filter precision, and `uTexMatrix` cropping) still requires on-device testing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerPixelationParityAndAntiFlickerTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val mainDispatcher = StandardTestDispatcher()

  private val picoPixelOnlyProfile =
    ImagingProfileSpec(
      id = "pico_pixel_only",
      displayName = "Pico Pixel Only",
      isProcessingEnabled = true,
      pixelScale = 3.5f,
    )

  @Before
  fun setUp() {
    Dispatchers.setMain(mainDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private enum class SyntheticPattern {
    UNIFORM,
    GRADIENT_2D,
    HIGH_FREQ_CHECKER,
  }

  /**
   * Independent reference implementation of GLSL `main()` pixelation sampling +
   * OpenGL ES `GL_LINEAR` + `GL_CLAMP_TO_EDGE` texture lookup for a pixel at `(x, y)`.
   */
  private fun gpuReferenceSampleArgb(
    width: Int,
    height: Int,
    cellsX: Int,
    cellsY: Int,
    x: Int,
    y: Int,
    pixelAt: (Int, Int) -> Int,
  ): Int {
    val u = (x + 0.5) / width.toDouble()
    val v = (y + 0.5) / height.toDouble()

    // Matches GLSL:
    // vec2 cellIndex = clamp(floor(vTexCoord * cellCount), vec2(0.0), cellCount - 1.0);
    // sampleUv = (cellIndex + 0.5) / cellCount;
    val cellX = floor(u * cellsX.toDouble()).toInt().coerceIn(0, cellsX - 1)
    val cellY = floor(v * cellsY.toDouble()).toInt().coerceIn(0, cellsY - 1)
    val sampleU = (cellX + 0.5) / cellsX.toDouble()
    val sampleV = (cellY + 0.5) / cellsY.toDouble()

    // Matches OpenGL ES GL_LINEAR + GL_CLAMP_TO_EDGE around texel center (i + 0.5) / dim.
    val px = (sampleU * width.toDouble() - 0.5).coerceIn(0.0, (width - 1).toDouble())
    val py = (sampleV * height.toDouble() - 0.5).coerceIn(0.0, (height - 1).toDouble())
    val x0 = floor(px).toInt().coerceIn(0, width - 1)
    val y0 = floor(py).toInt().coerceIn(0, height - 1)
    val x1 = (x0 + 1).coerceAtMost(width - 1)
    val y1 = (y0 + 1).coerceAtMost(height - 1)
    val fx = px - x0.toDouble()
    val fy = py - y0.toDouble()

    val c00 = pixelAt(x0, y0)
    val c10 = pixelAt(x1, y0)
    val c01 = pixelAt(x0, y1)
    val c11 = pixelAt(x1, y1)

    fun lerpChannel(shift: Int): Int {
      val v00 = (c00 ushr shift) and 0xFF
      val v10 = (c10 ushr shift) and 0xFF
      val v01 = (c01 ushr shift) and 0xFF
      val v11 = (c11 ushr shift) and 0xFF
      val top = v00 * (1.0 - fx) + v10 * fx
      val bot = v01 * (1.0 - fx) + v11 * fx
      return (top * (1.0 - fy) + bot * fy + 0.5).toInt().coerceIn(0, 255)
    }

    return (lerpChannel(24) shl 24) or
      (lerpChannel(16) shl 16) or
      (lerpChannel(8) shl 8) or
      lerpChannel(0)
  }

  private fun syntheticColor(
    pattern: SyntheticPattern,
    x: Int,
    y: Int,
    width: Int,
    height: Int,
  ): Int =
    when (pattern) {
      SyntheticPattern.UNIFORM -> Color.rgb(124, 168, 92)
      SyntheticPattern.GRADIENT_2D -> {
        val r = ((x.toDouble() / (width - 1).coerceAtLeast(1)) * 255.0).toInt().coerceIn(0, 255)
        val g = ((y.toDouble() / (height - 1).coerceAtLeast(1)) * 255.0).toInt().coerceIn(0, 255)
        val b = (((x + y).toDouble() / ((width - 1) + (height - 1)).coerceAtLeast(1)) * 255.0).toInt().coerceIn(0, 255)
        Color.rgb(r, g, b)
      }
      SyntheticPattern.HIGH_FREQ_CHECKER -> {
        val bright = ((x xor y) and 1) == 0
        if (bright) Color.rgb(240, 232, 220) else Color.rgb(22, 34, 48)
      }
    }

  private fun buildSyntheticBitmap(width: Int, height: Int, pattern: SyntheticPattern): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val row = IntArray(width)
    for (y in 0 until height) {
      for (x in 0 until width) {
        row[x] = syntheticColor(pattern, x, y, width, height)
      }
      bitmap.setPixels(row, 0, width, 0, y, width, 1)
    }
    return bitmap
  }

  private fun maxChannelDiff(a: Int, b: Int): Int {
    val dr = abs(Color.red(a) - Color.red(b))
    val dg = abs(Color.green(a) - Color.green(b))
    val db = abs(Color.blue(a) - Color.blue(b))
    return maxOf(dr, dg, db)
  }

  // -------------------------------------------------------------------------
  // Image-level CPU vs GPU-reference parity across real Bitmaps
  // -------------------------------------------------------------------------

  @Test
  fun `CPU pixelation matches GPU-equivalent cell-center bilinear math across preview, portrait, and non-integer aspect bitmaps`() {
    val testDimensions =
      listOf(
        1280 to 720,   // 720p landscape
        720 to 1280,   // 720p portrait
        1920 to 1080,  // 1080p landscape
        1080 to 1920,  // 1080p portrait
        1000 to 777,   // non-integer aspect landscape
        777 to 1000,   // non-integer aspect portrait
        903 to 511,    // odd dimensions & irregular edge blocks
      )

    for ((width, height) in testDimensions) {
      val (cellsX, cellsY) = SheerToneMath.computePixelGrid(width, height, picoPixelOnlyProfile.pixelScale)

      for (pattern in SyntheticPattern.entries) {
        val tolerance = if (pattern == SyntheticPattern.UNIFORM) 0 else 1
        val bitmap = buildSyntheticBitmap(width, height, pattern)
        val processed = SheerBitmapEffectProcessor.applyInPlace(bitmap, picoPixelOnlyProfile)
        val pixelAt: (Int, Int) -> Int = { sx, sy -> syntheticColor(pattern, sx, sy, width, height) }

        // Check representative grid cells including all four corner edge blocks and center blocks.
        val sampleCellsX = linkedSetOf(0, 1, cellsX / 3, cellsX / 2, (cellsX * 2) / 3, cellsX - 2, cellsX - 1)
        val sampleCellsY = linkedSetOf(0, 1, cellsY / 3, cellsY / 2, (cellsY * 2) / 3, cellsY - 2, cellsY - 1)

        var worstDiff = 0
        for (cy in sampleCellsY) {
          val yCenter = ((cy + 0.5) / cellsY * height).toInt().coerceIn(0, height - 1)
          for (cx in sampleCellsX) {
            val xCenter = ((cx + 0.5) / cellsX * width).toInt().coerceIn(0, width - 1)
            val cpuArgb = processed.getPixel(xCenter, yCenter)
            val gpuRefArgb = gpuReferenceSampleArgb(width, height, cellsX, cellsY, xCenter, yCenter, pixelAt)
            val diff = maxChannelDiff(cpuArgb, gpuRefArgb)
            if (diff > worstDiff) worstDiff = diff
            assertTrue(
              "Mismatch for ${width}x${height} $pattern cell ($cx,$cy) at ($xCenter,$yCenter): cpu=#${Integer.toHexString(cpuArgb)} ref=#${Integer.toHexString(gpuRefArgb)} diff=$diff > $tolerance",
              diff <= tolerance,
            )
          }
        }

        // Verify extreme border pixels belong to edge cells and match cell interior (no border drift).
        val borderPoints =
          listOf(
            0 to 0,
            width - 1 to 0,
            0 to height - 1,
            width - 1 to height - 1,
            width / 2 to 0,
            width / 2 to height - 1,
            0 to height / 2,
            width - 1 to height / 2,
          )
        for ((bx, by) in borderPoints) {
          val cpuArgb = processed.getPixel(bx, by)
          val gpuRefArgb = gpuReferenceSampleArgb(width, height, cellsX, cellsY, bx, by, pixelAt)
          val diff = maxChannelDiff(cpuArgb, gpuRefArgb)
          assertTrue(
            "Edge block mismatch for ${width}x${height} $pattern at ($bx,$by): diff=$diff > $tolerance",
            diff <= tolerance,
          )
        }

        // Verify every pixel within a single interior cell has identical color (no bilinear blur on upscale).
        val midCellX = cellsX / 2
        val midCellY = cellsY / 2
        val xStart = (0 until width).first { SheerToneMath.computeCellIndex(it, width, cellsX) == midCellX }
        val xEnd = (0 until width).last { SheerToneMath.computeCellIndex(it, width, cellsX) == midCellX }
        val yStart = (0 until height).first { SheerToneMath.computeCellIndex(it, height, cellsY) == midCellY }
        val yEnd = (0 until height).last { SheerToneMath.computeCellIndex(it, height, cellsY) == midCellY }
        val firstCellColor = processed.getPixel(xStart, yStart)
        for (py in yStart..yEnd) {
          for (px in xStart..xEnd) {
            assertEquals(
              "Intra-cell pixel drift in ${width}x${height} $pattern at ($px,$py)",
              firstCellColor,
              processed.getPixel(px, py),
            )
          }
        }

        processed.recycle()
      }
    }
  }

  @Test
  fun `12MP and 50MP landscape and portrait dimensions match GPU-equivalent cell-center math across all patterns`() {
    // Uses procedural pixel evaluation so 50MP (8160x6120) parity is exhaustively checked
    // without allocating a ~200 MB Bitmap inside the Robolectric JVM heap.
    val captureDimensions =
      listOf(
        4000 to 3000,  // 12MP landscape (4:3)
        3000 to 4000,  // 12MP portrait (3:4)
        8160 to 6120,  // 50MP landscape (4:3)
        6120 to 8160,  // 50MP portrait (3:4)
      )

    for ((width, height) in captureDimensions) {
      val (cellsX, cellsY) = SheerToneMath.computePixelGrid(width, height, picoPixelOnlyProfile.pixelScale)
      assertTrue(
        "50MP/12MP cell grid must remain compact and resolution-independent for ${width}x${height} (got ${cellsX}x${cellsY})",
        maxOf(cellsX, cellsY) in 256..258,
      )

      for (pattern in SyntheticPattern.entries) {
        val tolerance = if (pattern == SyntheticPattern.UNIFORM) 0 else 1
        val pixelAt: (Int, Int) -> Int = { sx, sy -> syntheticColor(pattern, sx, sy, width, height) }

        // Check every single cell across the entire 12MP / 50MP grid!
        for (cy in 0 until cellsY) {
          val uvY = SheerToneMath.computeCellCenterUv(cy, cellsY)
          val tapY = SheerToneMath.computeBilinearTap1D(uvY, height)
          val yCenter = ((cy + 0.5) / cellsY * height).toInt().coerceIn(0, height - 1)
          for (cx in 0 until cellsX) {
            val uvX = SheerToneMath.computeCellCenterUv(cx, cellsX)
            val tapX = SheerToneMath.computeBilinearTap1D(uvX, width)
            val xCenter = ((cx + 0.5) / cellsX * width).toInt().coerceIn(0, width - 1)

            val cpuArgb =
              SheerToneMath.bilinearBlendArgb(
                c00 = pixelAt(tapX.i0, tapY.i0),
                c10 = pixelAt(tapX.i1, tapY.i0),
                c01 = pixelAt(tapX.i0, tapY.i1),
                c11 = pixelAt(tapX.i1, tapY.i1),
                fx = tapX.frac,
                fy = tapY.frac,
              )
            val gpuRefArgb = gpuReferenceSampleArgb(width, height, cellsX, cellsY, xCenter, yCenter, pixelAt)
            val diff = maxChannelDiff(cpuArgb, gpuRefArgb)
            assertTrue(
              "Capture math mismatch for ${width}x${height} $pattern cell ($cx,$cy): diff=$diff > $tolerance",
              diff <= tolerance,
            )
          }
        }
      }
    }
  }

  @Test
  fun `edge clamping handles normalized UV boundaries and tiny frames safely without out-of-bounds`() {
    val tapZero = SheerToneMath.computeBilinearTap1D(0.0f, 100)
    assertEquals(0, tapZero.i0)
    assertEquals(0f, tapZero.frac, 0.0001f)

    val tapOne = SheerToneMath.computeBilinearTap1D(1.0f, 100)
    assertEquals(99, tapOne.i0)
    assertEquals(99, tapOne.i1)

    assertEquals(0, SheerToneMath.computeCellIndex(0, 100, 16))
    assertEquals(15, SheerToneMath.computeCellIndex(99, 100, 16))
    assertEquals(0, SheerToneMath.computeCellIndex(0, 1, 1))
  }

  // -------------------------------------------------------------------------
  // Anti-Flicker (Camera2 AE Antibanding) tests
  // -------------------------------------------------------------------------

  @Test
  fun `AntiFlickerMode maps keys and Camera2 antibanding constants accurately`() {
    assertEquals(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO, AntiFlickerMode.AUTO.camera2Mode)
    assertEquals(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_50HZ, AntiFlickerMode.HZ_50.camera2Mode)
    assertEquals(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_60HZ, AntiFlickerMode.HZ_60.camera2Mode)
    assertEquals(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_OFF, AntiFlickerMode.OFF.camera2Mode)

    assertEquals(AntiFlickerMode.HZ_50, AntiFlickerMode.fromKey("50hz"))
    assertEquals(AntiFlickerMode.HZ_60, AntiFlickerMode.fromKey("60hz"))
    assertEquals(AntiFlickerMode.OFF, AntiFlickerMode.fromKey("off"))
    assertEquals(AntiFlickerMode.AUTO, AntiFlickerMode.fromKey("auto"))
    assertEquals(AntiFlickerMode.AUTO, AntiFlickerMode.fromKey(null))
    assertEquals(AntiFlickerMode.AUTO, AntiFlickerMode.fromKey("unknown_hz"))
  }

  @Test
  fun `anti-flicker setting persists in DataStore and updates active camera session without rebinding`() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val tempFile = File.createTempFile("sheer_antiflicker_prefs_", ".preferences_pb")
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val session = TrackingAntiFlickerSession()
    val provider = TrackingProvider(session)
    val controller =
      SheerCameraController(
        backend =
          object : CameraBackend {
            override fun requestProvider(
              onSuccess: (CameraProviderHandle) -> Unit,
              onError: (Throwable) -> Unit,
            ) {
              onSuccess(provider)
            }
          },
        mainExecutor = { it.run() },
      )
    val lifecycleOwner =
      object : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
      }

    try {
      val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { tempFile })
      val repo = SheerSettingsRepository(dataStore)
      val vm =
        SheerViewModel(
          application = app,
          settingsRepository = repo,
          galleryRepository = SheerGalleryRepository(app),
          cameraController = controller,
          refreshOnInit = false,
          shutterSoundPlayer =
            SheerShutterSoundPlayer(
              backend =
                object : ShutterSoundBackend {
                  override fun preload(profiles: Iterable<ShutterSoundProfile>) {}
                  override fun playCustom(profile: ShutterSoundProfile) = true
                  override fun playSystemMandatory() = true
                  override fun stopAll() {}
                  override fun release() {}
                },
              policy =
                object : DeviceShutterPolicy {
                  override val isSystemShutterSoundMandatory: Boolean = false
                  override val isRingerNormal: Boolean = true
                },
            ),
        )

      advanceUntilIdle()
      assertEquals(AntiFlickerMode.AUTO, repo.settingsFlow.first().antiFlickerMode)

      controller.bindToLifecycle(
        lifecycleOwner = lifecycleOwner,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_4_3,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
      val initialBindCount = provider.bindCount

      vm.updateAntiFlickerMode(AntiFlickerMode.HZ_50)
      advanceUntilIdle()
      val persistedHz50 =
        withContext(Dispatchers.IO) {
          withTimeout(3_000L) {
            repo.settingsFlow.first { it.antiFlickerMode == AntiFlickerMode.HZ_50 }
          }
        }
      assertEquals(AntiFlickerMode.HZ_50, persistedHz50.antiFlickerMode)
      assertEquals(AntiFlickerMode.HZ_50, session.lastAntiFlickerMode)
      assertEquals("Changing anti-flicker must not rebind CameraX", initialBindCount, provider.bindCount)

      vm.updateAntiFlickerMode(AntiFlickerMode.HZ_60)
      advanceUntilIdle()
      val persistedHz60 =
        withContext(Dispatchers.IO) {
          withTimeout(3_000L) {
            repo.settingsFlow.first { it.antiFlickerMode == AntiFlickerMode.HZ_60 }
          }
        }
      assertEquals(AntiFlickerMode.HZ_60, persistedHz60.antiFlickerMode)
      assertEquals(AntiFlickerMode.HZ_60, session.lastAntiFlickerMode)
      assertEquals(initialBindCount, provider.bindCount)
    } finally {
      lifecycleOwner.registry.currentState = Lifecycle.State.DESTROYED
      scope.cancel()
      tempFile.delete()
    }
  }

  @Test
  fun `SettingsScreen renders anti-flicker row and lets user select 50 Hz`() {
    var selectedMode: AntiFlickerMode? = null
    composeTestRule.setContent {
      SettingsScreen(
        settings = SheerSettings(antiFlickerMode = AntiFlickerMode.AUTO),
        onUpdateShowGrid = {},
        onUpdateTactileHaptics = {},
        onUpdateShutterBlink = {},
        onUpdateDefaultAspectRatio = {},
        onUpdateIvoryGallerySurface = {},
        onUpdateAntiFlickerMode = { selectedMode = it },
        onNavigateBack = {},
      )
    }

    composeTestRule
      .onNodeWithTag("settings_antiflicker_row")
      .performScrollTo()
      .assertIsDisplayed()
      .performClick()
    composeTestRule.onNodeWithTag("sheet_antiflicker_50hz").assertIsDisplayed().performClick()
    assertEquals(AntiFlickerMode.HZ_50, selectedMode)
  }

  private class TrackingProvider(private val session: CameraSessionHandle) : CameraProviderHandle {
    var bindCount = 0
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
      return session
    }
  }

  private class TrackingAntiFlickerSession : CameraSessionHandle {
    override val minZoom: Float = 1f
    override val maxZoom: Float = 4f
    override val hasFlash: Boolean = true
    override val exposureRange: Range<Int> = Range(-4, 4)
    override val exposureStepEv: Float = 0.5f
    override val previewEffectActive: Boolean = false
    var lastAntiFlickerMode: AntiFlickerMode = AntiFlickerMode.AUTO
    override fun setFlashMode(flashMode: FlashMode) {}
    override fun setAntiFlickerMode(mode: AntiFlickerMode) {
      lastAntiFlickerMode = mode
    }
    override fun setTargetRotation(rotation: Int) {}
    override fun applyZoom(zoomRatio: Float) {}
    override fun applyExposureEv(targetEv: Float) {}
    override fun setImagingProfile(profile: ImagingProfileSpec) {}
    override fun release() {}
    override fun takePicture(
      outputOptions: ImageCapture.OutputFileOptions,
      onSuccess: (Uri?) -> Unit,
      onError: (String) -> Unit,
    ) {
      onSuccess(null)
    }
  }
}
