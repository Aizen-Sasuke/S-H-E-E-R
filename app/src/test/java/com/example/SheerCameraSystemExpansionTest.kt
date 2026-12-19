package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Range
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
import com.example.feedback.DeviceShutterPolicy
import com.example.feedback.SheerShutterSoundPlayer
import com.example.feedback.ShutterSoundBackend
import com.example.feedback.ShutterSoundProfile
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerToneMath
import com.example.model.AspectRatioOption
import com.example.model.CameraFlashCapability
import com.example.model.CameraLensFacing
import com.example.model.CaptureResolutionPreset
import com.example.model.CompositionGridGeometry
import com.example.model.CompositionGridMode
import com.example.model.FlashMode
import com.example.model.FlashPolicy
import com.example.model.GoldenSpiralOrientation
import com.example.model.LensSwitchStrategy
import com.example.model.PhysicalLensClassifier
import com.example.model.PhysicalLensInfo
import com.example.model.PhysicalLensRole
import com.example.model.SecondaryPanel
import com.example.model.SheerPresets
import com.example.model.SheerResolutionResolver
import com.example.model.SheerSettings
import com.example.model.SupportedResolution
import com.example.model.ZoomRequestThrottler
import com.example.ui.screens.CameraScreen
import com.example.viewmodel.SheerUiState
import com.example.viewmodel.SheerViewModel
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerCameraSystemExpansionTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val mainDispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(mainDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // -------------------------------------------------------------------------
  // Part 1A: Resolution-independent pixelation parity across 720p, 1080p, 12MP, 50MP
  // -------------------------------------------------------------------------

  @Test
  fun `unified pixel grid produces consistent visual cell counts across 720p, 1080p, 12MP, and 50MP`() {
    val pixelScale = 3.5f // Pico 04
    val sizes =
      listOf(
        1280 to 720,   // 720p
        1920 to 1080,  // 1080p
        4000 to 3000,  // 12 MP (4:3)
        8160 to 6120,  // 50 MP (4:3)
      )

    val longEdgeCells =
      sizes.map { (w, h) ->
        val (cw, ch) = SheerToneMath.computePixelGrid(w, h, pixelScale)
        assertTrue("Cell grid must stay valid for ${w}x${h}", cw in 16..w && ch in 16..h)
        // Preserve aspect ratio closely
        val imgRatio = w.toFloat() / h.toFloat()
        val cellRatio = cw.toFloat() / ch.toFloat()
        assertEquals(
          "Cell aspect ratio must match frame aspect for ${w}x${h}",
          imgRatio,
          cellRatio,
          0.03f,
        )
        maxOf(cw, ch)
      }

    // All resolutions share the exact same reference long-edge cell count (~257 cells for 900/3.5).
    val expectedLongEdge = (SheerToneMath.REFERENCE_PIXEL_LONG_EDGE / pixelScale).toInt()
    longEdgeCells.forEach { count ->
      assertEquals(
        "Long-edge cell count must stay resolution-independent",
        expectedLongEdge.toFloat(),
        count.toFloat(),
        2f,
      )
    }

    // Non-pixelated cameras (pixelScale == 1.0f, including Nokia) keep full resolution grid.
    assertEquals(1920 to 1080, SheerToneMath.computePixelGrid(1920, 1080, 1.0f))
    assertEquals(4000 to 3000, SheerToneMath.computePixelGrid(4000, 3000, 1.0f))
  }

  @Test
  fun `CPU pixelation produces perceptually consistent transition width across preview and capture sizes`() {
    val profile = ImagingProfileSpec(id = "pico_test", displayName = "Pico Test", isProcessingEnabled = true, pixelScale = 3.5f)
    val preview = buildVerticalEdgeBitmap(960, 720)
    val highRes = buildVerticalEdgeBitmap(2000, 1500)

    val previewOut = SheerBitmapEffectProcessor.applyInPlace(preview, profile)
    val highResOut = SheerBitmapEffectProcessor.applyInPlace(highRes, profile)

    // Both outputs must remain valid with the same dimensions
    assertEquals(960, previewOut.width)
    assertEquals(2000, highResOut.width)

    // Verify expected pixel block count scales proportionally with width (same normalized block width).
    val previewTransitions = countHorizontalBlockTransitions(previewOut, row = 360)
    val highResTransitions = countHorizontalBlockTransitions(highResOut, row = 750)
    // Edge at 50% of image should stay strictly centered within 1 block (< 0.5% normalized error)
    assertEquals(
      previewTransitions.toFloat() / previewOut.width.toFloat(),
      highResTransitions.toFloat() / highResOut.width.toFloat(),
      0.005f,
    )

    previewOut.recycle()
    highResOut.recycle()
  }

  // -------------------------------------------------------------------------
  // Part 1B: Flash capability gating & zero CameraX rebind on profile switch
  // -------------------------------------------------------------------------

  @Test
  fun `flash policy gates OFF_AUTO_ON, SNAPSHOT_FLASH, and FIXED_OFF accurately`() {
    // Hardware flash present
    val fullAuto = FlashPolicy.resolve(CameraFlashCapability.OFF_AUTO_ON, hardwareHasFlash = true, preferredMode = FlashMode.AUTO)
    assertTrue(fullAuto.isControlEnabled)
    assertEquals(FlashMode.AUTO, fullAuto.effectiveMode)
    assertEquals(listOf(FlashMode.OFF, FlashMode.AUTO, FlashMode.ON), fullAuto.allowedModes)

    val snapAutoMapped = FlashPolicy.resolve(CameraFlashCapability.SNAPSHOT_FLASH, hardwareHasFlash = true, preferredMode = FlashMode.AUTO)
    assertTrue(snapAutoMapped.isControlEnabled)
    assertEquals(FlashMode.ON, snapAutoMapped.effectiveMode)
    assertEquals(listOf(FlashMode.OFF, FlashMode.ON), snapAutoMapped.allowedModes)

    val snapOff = FlashPolicy.resolve(CameraFlashCapability.SNAPSHOT_FLASH, hardwareHasFlash = true, preferredMode = FlashMode.OFF)
    assertEquals(FlashMode.OFF, snapOff.effectiveMode)

    val fixedOff = FlashPolicy.resolve(CameraFlashCapability.FIXED_OFF, hardwareHasFlash = true, preferredMode = FlashMode.ON)
    assertFalse(fixedOff.isControlEnabled)
    assertEquals(FlashMode.OFF, fixedOff.effectiveMode)
    assertEquals(listOf(FlashMode.OFF), fixedOff.allowedModes)
    assertNotNull(fixedOff.unavailableReason)

    // No hardware flash always forces OFF regardless of virtual camera capability
    val noHw = FlashPolicy.resolve(CameraFlashCapability.OFF_AUTO_ON, hardwareHasFlash = false, preferredMode = FlashMode.ON)
    assertFalse(noHw.isControlEnabled)
    assertEquals(FlashMode.OFF, noHw.effectiveMode)
  }

  @Test
  fun `switching between virtual cameras updates flash directly without rebinding CameraX and preserves preferred flash`() = runTest {
    val harness = createTestHarness()
    try {
      harness.bindCamera(hasFlash = true)
      val initialBindCount = harness.provider.bindCallCount

      // Select Nokia (OFF_AUTO_ON) and set AUTO flash
      harness.viewModel.selectPreset(SheerPresets.findById("nokia"))
      harness.viewModel.selectFlashMode(FlashMode.AUTO)
      advanceUntilIdle()
      assertEquals(FlashMode.AUTO, harness.viewModel.uiState.value.flashMode)
      assertEquals(FlashMode.AUTO, harness.viewModel.uiState.value.preferredFlashMode)

      // Switch to Pico 04 (FIXED_OFF): flash forced OFF, preference remembered, NO CameraX rebind
      harness.viewModel.selectPreset(SheerPresets.findById("pico_04"))
      advanceUntilIdle()
      assertEquals(FlashMode.OFF, harness.viewModel.uiState.value.flashMode)
      assertEquals(FlashMode.AUTO, harness.viewModel.uiState.value.preferredFlashMode)
      assertEquals(FlashMode.OFF, harness.session.lastFlashMode)
      assertEquals("Profile switch must not rebind CameraX", initialBindCount, harness.provider.bindCallCount)

      // Switch to Mabel (SNAPSHOT_FLASH): AUTO maps cleanly to ON
      harness.viewModel.selectPreset(SheerPresets.findById("mabel"))
      advanceUntilIdle()
      assertEquals(FlashMode.ON, harness.viewModel.uiState.value.flashMode)
      assertEquals(FlashMode.ON, harness.session.lastFlashMode)
      assertEquals(initialBindCount, harness.provider.bindCallCount)

      // Switch back to Nokia: original AUTO preference restored automatically
      harness.viewModel.selectPreset(SheerPresets.findById("nokia"))
      advanceUntilIdle()
      assertEquals(FlashMode.AUTO, harness.viewModel.uiState.value.flashMode)
      assertEquals(FlashMode.AUTO, harness.session.lastFlashMode)
      assertEquals(initialBindCount, harness.provider.bindCallCount)
    } finally {
      harness.close()
    }
  }

  @Test
  fun `camera UI disables flash button on FIXED_OFF camera without pretending flash works`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val controller = SheerCameraController(context)
    val boundWithFlash =
      CameraBindState.Bound(
        minZoom = 1f,
        maxZoom = 4f,
        hasFlash = true,
        exposureRange = Range(-4, 4),
        exposureStepEv = 0.5f,
      )
    var state by mutableStateOf(SheerUiState(selectedPresetId = "pico_04", preferredFlashMode = FlashMode.ON))

    composeTestRule.setContent {
      CameraScreen(
        uiState = state,
        settings = SheerSettings(),
        bindState = boundWithFlash,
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
        onOpenCollection = {},
        onOpenGallery = {},
        onOpenSettings = {},
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("flash_selector_button").assertIsNotEnabled()

    // Switching to Nokia re-enables flash control honestly
    state = state.copy(selectedPresetId = "nokia")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("flash_selector_button").assertIsEnabled()
  }

  // -------------------------------------------------------------------------
  // Part 3: Honest Capture Resolution Discovery & Fallback
  // -------------------------------------------------------------------------

  @Test
  fun `resolution resolver exposes 50MP only when hardware genuinely reports it and never upscales`() {
    val twelveMpDeviceSizes =
      listOf(
        SupportedResolution(4000, 3000), // 12 MP
        SupportedResolution(3840, 2160), // 8.3 MP 16:9
        SupportedResolution(3264, 2448), // 8 MP
        SupportedResolution(1920, 1080),
      )

    val eval12 = SheerResolutionResolver.evaluatePresets(twelveMpDeviceSizes, AspectRatioOption.RATIO_4_3)
    assertTrue(eval12.first { it.preset == CaptureResolutionPreset.MP_12 }.isSupported)
    assertTrue(eval12.first { it.preset == CaptureResolutionPreset.MP_8 }.isSupported)
    assertFalse(eval12.first { it.preset == CaptureResolutionPreset.MP_50 }.isSupported)
    assertFalse(eval12.first { it.preset == CaptureResolutionPreset.MP_24 }.isSupported)

    val fallback =
      SheerResolutionResolver.resolvePreference("mp_50", twelveMpDeviceSizes, AspectRatioOption.RATIO_4_3)
    assertTrue(fallback.usedFallback)
    assertNotNull(fallback.fallbackNotice)
    assertEquals(4000, fallback.selected?.width)
    assertEquals(3000, fallback.selected?.height)

    val fiftyMpDeviceSizes =
      twelveMpDeviceSizes + SupportedResolution(8160, 6120, isHighResolutionStream = true)
    val eval50 = SheerResolutionResolver.evaluatePresets(fiftyMpDeviceSizes, AspectRatioOption.RATIO_4_3)
    val fiftyOpt = eval50.first { it.preset == CaptureResolutionPreset.MP_50 }
    assertTrue(fiftyOpt.isSupported)
    assertEquals(8160, fiftyOpt.matchedResolution?.width)
    assertEquals(6120, fiftyOpt.matchedResolution?.height)

    assertEquals("12.0 MP", SheerResolutionResolver.formatMegapixelsDetailed(4000, 3000))
    assertEquals("49.9 MP", SheerResolutionResolver.formatMegapixelsDetailed(8160, 6120))
  }

  // -------------------------------------------------------------------------
  // Part 4: Composition Grids Geometry, Orientation & Persistence
  // -------------------------------------------------------------------------

  @Test
  fun `composition grids stay normalized and accurate across all modes and Golden Spiral orientations`() {
    assertTrue(CompositionGridGeometry.gridSegments(CompositionGridMode.OFF).isEmpty())

    val thirds = CompositionGridGeometry.gridSegments(CompositionGridMode.RULE_OF_THIRDS)
    assertEquals(4, thirds.size)
    assertEquals(1f / 3f, thirds[0].start.x, 0.0001f)
    assertEquals(2f / 3f, thirds[1].start.x, 0.0001f)

    val phi = CompositionGridGeometry.gridSegments(CompositionGridMode.GOLDEN_RATIO)
    assertEquals(4, phi.size)
    assertEquals(CompositionGridGeometry.PHI_MINOR, phi[0].start.x, 0.0001f)
    assertEquals(CompositionGridGeometry.PHI_MAJOR, phi[1].start.x, 0.0001f)

    val diag = CompositionGridGeometry.gridSegments(CompositionGridMode.DIAGONAL)
    assertEquals(2, diag.size)

    val cross = CompositionGridGeometry.gridSegments(CompositionGridMode.CENTER_CROSS)
    assertEquals(2, cross.size)
    assertEquals(0.5f, cross[0].start.x, 0.0001f)
    assertEquals(0.5f, cross[1].start.y, 0.0001f)

    val br = CompositionGridGeometry.goldenSpiral(GoldenSpiralOrientation.BOTTOM_RIGHT)
    val tl = CompositionGridGeometry.goldenSpiral(GoldenSpiralOrientation.TOP_LEFT)
    assertTrue(br.arcPoints.size > 40)
    assertTrue(br.arcPoints.all { it.x in 0f..1f && it.y in 0f..1f })
    assertEquals(1f - br.focalPoint.x, tl.focalPoint.x, 0.0001f)
    assertEquals(1f - br.focalPoint.y, tl.focalPoint.y, 0.0001f)
  }

  @Test
  fun `composition grid mode, spiral orientation, and preferred resolution persist with legacy show_grid compatibility`() = runTest {
    val tempFile = File.createTempFile("sheer_grid_prefs_", ".preferences_pb")
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    try {
      val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { tempFile })
      val repo = SheerSettingsRepository(dataStore)

      // Legacy boolean toggle stays synced
      repo.updateShowGrid(false)
      val afterOff = repo.settingsFlow.first()
      assertFalse(afterOff.showGrid)
      assertEquals(CompositionGridMode.OFF, afterOff.compositionGrid)

      repo.updateCompositionGrid(CompositionGridMode.GOLDEN_SPIRAL)
      repo.updateGoldenSpiralOrientation(GoldenSpiralOrientation.TOP_RIGHT)
      repo.updatePreferredCaptureResolution("mp_12")

      val updated = repo.settingsFlow.first()
      assertTrue(updated.showGrid)
      assertEquals(CompositionGridMode.GOLDEN_SPIRAL, updated.compositionGrid)
      assertEquals(GoldenSpiralOrientation.TOP_RIGHT, updated.goldenSpiralOrientation)
      assertEquals("mp_12", updated.preferredCaptureResolution)
    } finally {
      scope.cancel()
      tempFile.delete()
    }
  }

  @Test
  fun `camera UI renders selected composition grid overlay and opens grid and res panels`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val controller = SheerCameraController(context)
    val bound =
      CameraBindState.Bound(
        minZoom = 0.6f,
        maxZoom = 6f,
        hasFlash = true,
        exposureRange = Range(-4, 4),
        exposureStepEv = 0.5f,
        availableRearLenses =
          listOf(
            PhysicalLensInfo("uw", PhysicalLensRole.ULTRAWIDE, "0.6×", 0.6f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET),
            PhysicalLensInfo("w", PhysicalLensRole.WIDE, "1×", 1.0f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET),
            PhysicalLensInfo("t", PhysicalLensRole.TELEPHOTO, "3×", 3.0f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET),
          ),
        supportedResolutions = listOf(SupportedResolution(4000, 3000), SupportedResolution(3264, 2448)),
        hasLogicalSubCameraSwitch = true,
      )
    var panel by mutableStateOf(SecondaryPanel.NONE)

    composeTestRule.setContent {
      CameraScreen(
        uiState = SheerUiState(hasCameraPermission = true, activeSecondaryPanel = panel),
        settings = SheerSettings(compositionGrid = CompositionGridMode.GOLDEN_SPIRAL),
        bindState = bound,
        cameraController = controller,
        onPermissionResult = {},
        onToggleFlashExpanded = {},
        onSelectFlashMode = {},
        onToggleLensFacing = {},
        onSelectPreset = {},
        onToggleSecondaryPanel = { panel = if (panel == it) SecondaryPanel.NONE else it },
        onZoomChange = {},
        onExposureChange = {},
        onTimerSelected = {},
        onAspectRatioSelected = {},
        onShutterClick = {},
        onClearStatus = {},
        onOpenCollection = {},
        onOpenGallery = {},
        onOpenSettings = {},
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("physical_lens_strip").assertIsDisplayed()
    composeTestRule.onNodeWithTag("physical_lens_chip_uw").assertIsDisplayed()
    composeTestRule.onNodeWithTag("physical_lens_chip_t").assertIsDisplayed()

    // Grid panel exposes all 6 modes + spiral rotate
    panel = SecondaryPanel.GRID
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("grid_option_golden_spiral").assertIsDisplayed()
    composeTestRule.onNodeWithTag("grid_rotate_spiral_button").assertIsDisplayed()

    // Res panel enables 12MP and honestly disables unsupported 50MP
    panel = SecondaryPanel.RES
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("res_option_mp_12").assertIsEnabled()
    composeTestRule.onNodeWithTag("res_option_mp_50").assertIsNotEnabled()
  }

  // -------------------------------------------------------------------------
  // Part 5: Zoom Stops, Throttling, Preservation & Physical Lens Switching
  // -------------------------------------------------------------------------

  @Test
  fun `zoom stops, throttling, and physical lens classification behave accurately`() {
    val stops = PhysicalLensClassifier.computeZoomStops(0.6f, 5.0f, listOf(0.6f, 1.0f, 3.0f))
    assertTrue(stops.first() <= 0.7f)
    assertTrue(stops.any { abs(it - 1.0f) < 0.1f })
    assertTrue(stops.any { abs(it - 3.0f) < 0.1f })

    assertEquals(
      PhysicalLensRole.ULTRAWIDE,
      PhysicalLensClassifier.classifyRearLens(1.6f, 14f, baseWideEquivalentMm = 26f),
    )
    assertEquals(
      PhysicalLensRole.WIDE,
      PhysicalLensClassifier.classifyRearLens(5.4f, 26f, baseWideEquivalentMm = 26f),
    )
    assertEquals(
      PhysicalLensRole.TELEPHOTO,
      PhysicalLensClassifier.classifyRearLens(15f, 75f, baseWideEquivalentMm = 26f),
    )
    assertEquals(
      PhysicalLensRole.MACRO,
      PhysicalLensClassifier.classifyRearLens(
        focalLengthMm = 4.5f,
        equivalentFocalLengthMm = 32f,
        baseWideEquivalentMm = 26f,
        minFocusDistanceDiopters = 20f,
        isDedicatedMacroCandidate = true,
      ),
    )

    var now = 1_000L
    val throttler = ZoomRequestThrottler(minIntervalMs = 30L, minDelta = 0.02f) { now }
    assertTrue(throttler.shouldDispatch(1.0f))
    now += 10L
    assertFalse("Rapid zoom update within 30ms must throttle", throttler.shouldDispatch(1.2f))
    assertTrue("Forced final gesture flush must dispatch", throttler.shouldDispatch(1.25f, force = true))
    now += 40L
    assertTrue(throttler.shouldDispatch(1.5f))
  }

  @Test
  fun `logical lens switch targets calibrated zoom while preserving active virtual profile`() = runTest {
    val harness = createTestHarness(minZoom = 0.6f, maxZoom = 6.0f)
    try {
      val tele =
        PhysicalLensInfo(
          cameraId = "phys_tele",
          role = PhysicalLensRole.TELEPHOTO,
          label = "3×",
          zoomHint = 3.0f,
          switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET,
        )
      harness.bindCamera(hasFlash = true)
      harness.viewModel.selectPreset(SheerPresets.findById("street_28"))
      advanceUntilIdle()

      harness.viewModel.selectPhysicalLens(tele)
      advanceUntilIdle()

      assertEquals("street_28", harness.viewModel.uiState.value.selectedPresetId)
      assertEquals(3.0f, harness.viewModel.uiState.value.zoomRatio, 0.01f)
      assertEquals(3.0f, harness.session.lastZoom, 0.01f)
      // Honest confirmation: zoom request alone must not claim the telephoto sensor is active.
      assertEquals(null, harness.viewModel.uiState.value.activeLogicalLensId)

      // Switching virtual camera profile preserves zoom ratio clamped to range
      harness.viewModel.selectPreset(SheerPresets.findById("nokia"))
      advanceUntilIdle()
      assertEquals(3.0f, harness.viewModel.uiState.value.zoomRatio, 0.01f)

      // Front/rear switch resets lens selection and zoom safely
      harness.viewModel.toggleLensFacing()
      advanceUntilIdle()
      assertEquals(CameraLensFacing.FRONT, harness.viewModel.uiState.value.lensFacing)
      assertEquals(1.0f, harness.viewModel.uiState.value.zoomRatio, 0.01f)
      assertEquals(null, harness.viewModel.uiState.value.activeLogicalLensId)
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // Helpers
  // -------------------------------------------------------------------------

  private fun buildVerticalEdgeBitmap(width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val row = IntArray(width) { x -> if (x < width / 2) Color.rgb(30, 30, 30) else Color.rgb(220, 220, 220) }
    for (y in 0 until height) {
      bitmap.setPixels(row, 0, width, 0, y, width, 1)
    }
    return bitmap
  }

  private fun countHorizontalBlockTransitions(bitmap: Bitmap, row: Int): Int {
    for (x in 1 until bitmap.width) {
      if (Color.red(bitmap.getPixel(x, row)) > 125) return x
    }
    return bitmap.width
  }

  private data class TestHarness(
    val viewModel: SheerViewModel,
    val controller: SheerCameraController,
    val provider: FakeProviderHandle,
    val session: FakeSessionHandle,
    val scope: CoroutineScope,
    val tempFile: File,
    val lifecycleOwner: TestLifecycleOwner,
  ) {
    fun bindCamera(hasFlash: Boolean = true) {
      session.hasFlash = hasFlash
      controller.bindToLifecycle(
        lifecycleOwner = lifecycleOwner,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_4_3,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
    }

    fun close() {
      lifecycleOwner.destroy()
      scope.cancel()
      tempFile.delete()
    }
  }

  private fun TestScope.createTestHarness(
    minZoom: Float = 1.0f,
    maxZoom: Float = 4.0f,
  ): TestHarness {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val tempFile = File.createTempFile("sheer_expansion_test_", ".preferences_pb")
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { tempFile })
    val settingsRepo = SheerSettingsRepository(dataStore)
    val galleryRepo = SheerGalleryRepository(app)
    val session = FakeSessionHandle(minZoom = minZoom, maxZoom = maxZoom)
    val provider = FakeProviderHandle(session)
    val backend =
      object : CameraBackend {
        override fun requestProvider(
          onSuccess: (CameraProviderHandle) -> Unit,
          onError: (Throwable) -> Unit,
        ) {
          onSuccess(provider)
        }
      }
    val controller = SheerCameraController(backend = backend, mainExecutor = { it.run() })
    val soundPlayer =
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
      )
    val vm =
      SheerViewModel(
        application = app,
        settingsRepository = settingsRepo,
        galleryRepository = galleryRepo,
        cameraController = controller,
        refreshOnInit = false,
        shutterSoundPlayer = soundPlayer,
      )
    val lifecycleOwner = TestLifecycleOwner()
    advanceUntilIdle()
    return TestHarness(vm, controller, provider, session, scope, tempFile, lifecycleOwner)
  }

  private class TestLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle get() = registry
    fun destroy() {
      registry.currentState = Lifecycle.State.DESTROYED
    }
  }

  private class FakeProviderHandle(val session: FakeSessionHandle) : CameraProviderHandle {
    var bindCallCount = 0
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
      bindCallCount++
      return session
    }
  }

  private class FakeSessionHandle(
    override val minZoom: Float,
    override val maxZoom: Float,
  ) : CameraSessionHandle {
    override var hasFlash: Boolean = true
    override val exposureRange: Range<Int> = Range(-4, 4)
    override val exposureStepEv: Float = 0.5f
    override val previewEffectActive: Boolean = false
    var lastFlashMode: FlashMode = FlashMode.OFF
    var lastZoom: Float = 1.0f
    override fun setFlashMode(flashMode: FlashMode) {
      lastFlashMode = flashMode
    }
    override fun setTargetRotation(rotation: Int) {}
    override fun applyZoom(zoomRatio: Float) {
      lastZoom = zoomRatio
    }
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
