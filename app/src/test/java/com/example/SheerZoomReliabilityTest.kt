package com.example

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.net.Uri
import android.os.Build
import android.util.Range
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraBackend
import com.example.camera.CameraBindConfig
import com.example.camera.CameraBindState
import com.example.camera.CameraCharacteristicsSnapshot
import com.example.camera.CameraProviderHandle
import com.example.camera.CameraSessionHandle
import com.example.camera.RearLensDiscovery
import com.example.camera.SheerCameraController
import com.example.camera.ZoomStateSnapshot
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.feedback.DeviceShutterPolicy
import com.example.feedback.SheerShutterSoundPlayer
import com.example.feedback.ShutterSoundBackend
import com.example.feedback.ShutterSoundProfile
import com.example.imaging.ImagingProfileSpec
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.LensSwitchStrategy
import com.example.model.PhysicalLensClassifier
import com.example.model.PhysicalLensInfo
import com.example.model.PhysicalLensRole
import com.example.model.SecondaryPanel
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.model.ZoomLimits
import com.example.ui.components.SheerSecondaryControlsBar
import com.example.viewmodel.SheerUiState
import com.example.viewmodel.SheerViewModel
import java.io.File
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SheerZoomReliabilityTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val mainDispatcher = StandardTestDispatcher()

  private val capBackward = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE
  private val capLogical = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA
  private val cfaRggb = CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB

  @Before
  fun setUp() {
    Dispatchers.setMain(mainDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // -------------------------------------------------------------------------
  // 1. Dynamic Zoom Bounds & Preservation Across Profile Switches
  // -------------------------------------------------------------------------

  @Test
  fun `delayed ZoomState emission updates Bound minZoom and maxZoom and preserves zoom across profile switch`() = runTest {
    // Initially simulate zoomState.value == null (controller falls back to default 1f..4f).
    val harness = createHarness(minZoom = ZoomLimits.DEFAULT_MIN_ZOOM, maxZoom = ZoomLimits.DEFAULT_MAX_ZOOM)
    try {
      harness.bindCamera()
      advanceUntilIdle()

      val initialBound = harness.controller.bindState.value as CameraBindState.Bound
      assertEquals(1.0f, initialBound.minZoom, 0.001f)
      assertEquals(4.0f, initialBound.maxZoom, 0.001f)

      // Delayed hardware ZoomState arrives with ultrawide 0.6x and tele 8.0x bounds.
      harness.session.emitZoomSnapshot(ZoomStateSnapshot(zoomRatio = 1.0f, minZoomRatio = 0.6f, maxZoomRatio = 8.0f))
      advanceUntilIdle()

      val updatedBound = harness.controller.bindState.value as CameraBindState.Bound
      assertEquals(0.6f, updatedBound.minZoom, 0.001f)
      assertEquals(8.0f, updatedBound.maxZoom, 0.001f)

      // Now 0.6x and 6.5x are genuinely reachable and preserved when switching virtual cameras.
      harness.viewModel.setZoomRatio(6.5f, force = true)
      harness.session.completeLastZoom(Result.success(Unit))
      advanceUntilIdle()
      assertEquals(6.5f, harness.viewModel.uiState.value.zoomRatio, 0.01f)
      assertEquals(6.5f, harness.controller.liveZoomRatio.value, 0.01f)

      val bindsBeforePresetSwitch = harness.provider.bindCallCount
      harness.viewModel.selectPreset(SheerPresets.findById("nokia"))
      advanceUntilIdle()
      assertEquals(bindsBeforePresetSwitch, harness.provider.bindCallCount)
      assertEquals(6.5f, harness.viewModel.uiState.value.zoomRatio, 0.01f)

      // If hardware later narrows bounds (e.g., 1.0f..3.0f), zoom re-clamps to 3.0f cleanly.
      harness.session.emitZoomSnapshot(ZoomStateSnapshot(zoomRatio = 3.0f, minZoomRatio = 1.0f, maxZoomRatio = 3.0f))
      advanceUntilIdle()
      val narrowedBound = harness.controller.bindState.value as CameraBindState.Bound
      assertEquals(1.0f, narrowedBound.minZoom, 0.001f)
      assertEquals(3.0f, narrowedBound.maxZoom, 0.001f)
      assertEquals(3.0f, harness.viewModel.uiState.value.zoomRatio, 0.01f)
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // 2. Unified Zoom Limits Across Controller, ViewModel, Pinch, Slider & Stops
  // -------------------------------------------------------------------------

  @Test
  fun `unified ZoomLimits enforces identical maxZoom cap across controller, ViewModel, and quick stops`() = runTest {
    val harness = createHarness(minZoom = 0.5f, maxZoom = 20.0f)
    try {
      harness.bindCamera()
      advanceUntilIdle()

      val bound = harness.controller.bindState.value as CameraBindState.Bound
      assertEquals(0.5f, bound.minZoom, 0.001f)
      assertEquals(ZoomLimits.MAX_USER_ZOOM, bound.maxZoom, 0.001f)

      // ViewModel clamps > 10x to the exact same shared cap.
      harness.viewModel.setZoomRatio(18.0f, force = true)
      harness.session.completeLastZoom(Result.success(Unit))
      advanceUntilIdle()
      assertEquals(ZoomLimits.MAX_USER_ZOOM, harness.viewModel.uiState.value.zoomRatio, 0.001f)
      assertEquals(ZoomLimits.MAX_USER_ZOOM, harness.session.lastRequestedZoom ?: 0f, 0.001f)

      // Controller directly clamps to the exact same cap.
      harness.controller.applyZoom(25.0f)
      harness.session.completeLastZoom(Result.success(Unit))
      assertEquals(ZoomLimits.MAX_USER_ZOOM, harness.controller.liveZoomRatio.value, 0.001f)

      // Quick stops respect the same unified cap and include 10x.
      val stops = PhysicalLensClassifier.computeZoomStops(0.5f, 20.0f)
      assertTrue(stops.all { it <= ZoomLimits.MAX_USER_ZOOM })
      assertTrue(stops.any { it == ZoomLimits.MAX_USER_ZOOM })

      // Non-finite inputs clamp safely without NaN leakage.
      assertEquals(0.5f, ZoomLimits.clamp(Float.NaN, 0.5f, 20.0f), 0.001f)
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // 3. Zoom Request Failures, Cancellation & Stale Callback Discard
  // -------------------------------------------------------------------------

  @Test
  fun `rejected and cancelled zoom requests revert liveZoomRatio and ViewModel state, and ignore stale callbacks`() = runTest {
    val harness = createHarness(minZoom = 1.0f, maxZoom = 6.0f, deferZoomCompletion = true)
    try {
      harness.bindCamera()
      // Complete initial bind zoom (1.0f)
      harness.session.completeZoomAt(0, Result.success(Unit))
      advanceUntilIdle()
      assertEquals(1.0f, harness.controller.liveZoomRatio.value, 0.001f)

      // Request A: 3.0f (pending)
      harness.viewModel.setZoomRatio(3.0f, force = true)
      // Must NOT optimistically mutate liveZoomRatio before camera confirms!
      assertEquals(1.0f, harness.controller.liveZoomRatio.value, 0.001f)

      // Fail Request A with CancellationException -> rolls back ViewModel & liveZoomRatio to 1.0f.
      harness.session.completeZoomAt(1, Result.failure(CancellationException("Cancelled by newer request")))
      advanceUntilIdle()
      assertEquals(1.0f, harness.controller.liveZoomRatio.value, 0.001f)
      assertEquals(1.0f, harness.viewModel.uiState.value.zoomRatio, 0.001f)

      // Request B (2.0f) and Request C (4.0f) issued back-to-back.
      harness.viewModel.setZoomRatio(2.0f, force = true) // index 2
      harness.viewModel.setZoomRatio(4.0f, force = true) // index 3

      // Request C succeeds first -> confirmed zoom becomes 4.0f.
      harness.session.completeZoomAt(3, Result.success(Unit))
      advanceUntilIdle()
      assertEquals(4.0f, harness.controller.liveZoomRatio.value, 0.001f)
      assertEquals(4.0f, harness.viewModel.uiState.value.zoomRatio, 0.001f)

      // Stale Request B completes late with failure -> MUST be ignored!
      harness.session.completeZoomAt(2, Result.failure(IllegalStateException("Stale error")))
      advanceUntilIdle()
      assertEquals(4.0f, harness.controller.liveZoomRatio.value, 0.001f)
      assertEquals(4.0f, harness.viewModel.uiState.value.zoomRatio, 0.001f)

      // Request D issued right before unbind -> completion after unbind MUST be ignored!
      harness.controller.applyZoom(5.0f) // index 4
      harness.controller.unbind()
      harness.session.completeZoomAt(4, Result.success(Unit))
      assertEquals(4.0f, harness.controller.liveZoomRatio.value, 0.001f)
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // 4. Fixed-Zoom Cameras Disable Slider & Hide Quick Stops
  // -------------------------------------------------------------------------

  @Test
  fun `fixed-zoom camera disables zoom slider and hides quick zoom stops`() {
    val fixedBound =
      CameraBindState.Bound(
        minZoom = 1.0f,
        maxZoom = 1.0f,
        hasFlash = false,
        exposureRange = Range(0, 0),
        exposureStepEv = 0.0f,
      )
    assertFalse(ZoomLimits.resolveBounds(1.0f, 1.0f).isAdjustable)
    assertEquals(listOf(1.0f), PhysicalLensClassifier.computeZoomStops(1.0f, 1.0f))

    composeTestRule.setContent {
      SheerSecondaryControlsBar(
        uiState = SheerUiState(hasCameraPermission = true, activeSecondaryPanel = SecondaryPanel.ZOOM, zoomRatio = 1.0f),
        settings = SheerSettings(),
        bindState = fixedBound,
        onToggleSecondaryPanel = {},
        onZoomChange = {},
        onExposureChange = {},
        onTimerSelected = {},
        onAspectRatioSelected = {},
        onSelectCompositionGrid = {},
        onCycleGoldenSpiralOrientation = {},
        onSelectCaptureResolution = {},
      )
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("zoom_slider").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("zoom_stop_1x").assertDoesNotExist()
    composeTestRule.onNodeWithTag("zoom_stop_2x").assertDoesNotExist()
  }

  // -------------------------------------------------------------------------
  // 5. Standalone Lens Switch Resets Exposure EV
  // -------------------------------------------------------------------------

  @Test
  fun `switching standalone CAMERA_SELECTOR lens resets exposureEv to 0 while LOGICAL_ZOOM_TARGET preserves it`() = runTest {
    val harness = createHarness(minZoom = 0.6f, maxZoom = 6.0f)
    try {
      harness.bindCamera()
      advanceUntilIdle()

      harness.viewModel.setExposureEv(1.5f)
      advanceUntilIdle()
      assertEquals(1.5f, harness.viewModel.uiState.value.exposureEv, 0.001f)
      assertEquals(1.5f, harness.session.lastExposureEv ?: 0f, 0.001f)

      // Logical zoom target keeps same bound camera session -> preserves EV.
      val teleLogical =
        PhysicalLensInfo(
          cameraId = "phys_tele",
          role = PhysicalLensRole.TELEPHOTO,
          label = "3×",
          zoomHint = 3.0f,
          switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET,
        )
      harness.viewModel.selectPhysicalLens(teleLogical)
      advanceUntilIdle()
      assertEquals(1.5f, harness.viewModel.uiState.value.exposureEv, 0.001f)

      // Standalone CAMERA_SELECTOR lens switch resets exposureEv = 0.0f consistently.
      val auxStandalone =
        PhysicalLensInfo(
          cameraId = "aux_uw",
          role = PhysicalLensRole.ULTRAWIDE,
          label = "0.6×",
          zoomHint = 0.6f,
          switchStrategy = LensSwitchStrategy.CAMERA_SELECTOR,
        )
      harness.viewModel.selectPhysicalLens(auxStandalone)
      advanceUntilIdle()
      assertEquals(0.0f, harness.viewModel.uiState.value.exposureEv, 0.001f)
      assertEquals(0.0f, harness.session.lastExposureEv ?: 99f, 0.001f)
      assertEquals("aux_uw", harness.viewModel.uiState.value.selectedRearCameraId)
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // 6. Macro Lens Classification Guard on Close-Focusing Primary Wide Sensor
  // -------------------------------------------------------------------------

  @Test
  fun `close-focusing 24 to 28mm primary main sensor stays classified as WIDE instead of MACRO`() {
    // Direct classifier guard
    assertEquals(
      PhysicalLensRole.WIDE,
      PhysicalLensClassifier.classifyRearLens(
        focalLengthMm = 5.4f,
        equivalentFocalLengthMm = 26f,
        baseWideEquivalentMm = 26f,
        minFocusDistanceDiopters = 12f,
        isDedicatedMacroCandidate = true,
        isPrimaryWideLens = true,
      ),
    )

    // Triple rear flagship: 14mm UW + 24mm main (focuses ~8.3cm / 12 diopters!) + 72mm Tele
    val logical =
      snapshot(
        id = "0",
        capabilities = intArrayOf(capBackward, capLogical),
        physicalIds = setOf("uw", "main", "tele"),
        zoomRange = 0.6f to 8.0f,
      )
    val lookupFlagship =
      mapOf(
        "uw" to snapshot("uw", focalMm = 1.6f, sensorWidthMm = 4.1f), // ~14mm eq
        "main" to snapshot("main", focalMm = 5.4f, sensorWidthMm = 8.1f, minFocusDiopters = 12f), // ~24mm eq, <=10cm
        "tele" to snapshot("tele", focalMm = 15.0f, sensorWidthMm = 7.4f), // ~73mm eq
      )

    val flagshipLenses =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(logical),
        lookupPhysicalCharacteristics = { lookupFlagship[it] },
        sdkInt = Build.VERSION_CODES.Q,
      )
    val main = flagshipLenses.first { it.cameraId == "main" }
    assertEquals(PhysicalLensRole.WIDE, main.role)
    assertEquals("1×", main.label)
    assertEquals(PhysicalLensRole.ULTRAWIDE, flagshipLenses.first { it.cameraId == "uw" }.role)
    assertEquals(PhysicalLensRole.TELEPHOTO, flagshipLenses.first { it.cameraId == "tele" }.role)

    // Mixed device with 24mm close-focus main (flash, 12d) + 32mm dedicated macro (no flash, 20d) + 14mm UW
    val macro = snapshot("macro", focalMm = 4.5f, sensorWidthMm = 5.0f, minFocusDiopters = 20f, hasFlash = false)
    val lookupWithMacro = lookupFlagship + ("macro" to macro)
    val mixedLenses =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(logical.copy(physicalCameraIds = setOf("uw", "main", "tele", "macro"))),
        lookupPhysicalCharacteristics = { lookupWithMacro[it] },
        sdkInt = Build.VERSION_CODES.Q,
      )
    assertEquals(PhysicalLensRole.WIDE, mixedLenses.first { it.cameraId == "main" }.role)
    assertEquals(PhysicalLensRole.MACRO, mixedLenses.first { it.cameraId == "macro" }.role)
  }

  // -------------------------------------------------------------------------
  // Helpers
  // -------------------------------------------------------------------------

  private fun snapshot(
    id: String,
    capabilities: IntArray = intArrayOf(capBackward),
    focalMm: Float = 5.4f,
    sensorWidthMm: Float = 7.4f,
    minFocusDiopters: Float? = null,
    hasFlash: Boolean = true,
    physicalIds: Set<String> = emptySet(),
    zoomRange: Pair<Float, Float>? = null,
  ) =
    CameraCharacteristicsSnapshot(
      cameraId = id,
      lensFacing = CameraCharacteristics.LENS_FACING_BACK,
      capabilities = capabilities,
      hasJpegOutput = true,
      focalLengthMm = focalMm,
      sensorPhysicalWidthMm = sensorWidthMm,
      minFocusDistanceDiopters = minFocusDiopters,
      hasFlash = hasFlash,
      colorFilterArrangement = cfaRggb,
      physicalCameraIds = physicalIds,
      zoomRange = zoomRange,
    )

  private data class Harness(
    val viewModel: SheerViewModel,
    val controller: SheerCameraController,
    val provider: FakeProviderHandle,
    val session: FakeZoomSessionHandle,
    val scope: CoroutineScope,
    val tempFile: File,
    val lifecycle: TestLifecycleOwner,
  ) {
    fun bindCamera() {
      controller.bindToLifecycle(
        lifecycleOwner = lifecycle,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_4_3,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
    }

    fun close() {
      lifecycle.destroy()
      scope.cancel()
      tempFile.delete()
    }
  }

  private fun TestScope.createHarness(
    minZoom: Float,
    maxZoom: Float,
    deferZoomCompletion: Boolean = false,
  ): Harness {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val tempFile = File.createTempFile("sheer_zoom_test_", ".preferences_pb")
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { tempFile })
    val settingsRepo = SheerSettingsRepository(dataStore)
    val galleryRepo = SheerGalleryRepository(app)
    val session =
      FakeZoomSessionHandle(
        minZoom = minZoom,
        maxZoom = maxZoom,
        deferZoomCompletion = deferZoomCompletion,
      )
    val provider = FakeProviderHandle(session)
    val backend =
      object : CameraBackend {
        override fun requestProvider(
          onSuccess: (CameraProviderHandle) -> Unit,
          onError: (Throwable) -> Unit,
        ) = onSuccess(provider)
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
    val lifecycle = TestLifecycleOwner()
    advanceUntilIdle()
    return Harness(vm, controller, provider, session, scope, tempFile, lifecycle)
  }

  private class TestLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle get() = registry
    fun destroy() {
      registry.currentState = Lifecycle.State.DESTROYED
    }
  }

  private class FakeProviderHandle(val session: FakeZoomSessionHandle) : CameraProviderHandle {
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

  private class FakeZoomSessionHandle(
    override var minZoom: Float,
    override var maxZoom: Float,
    private val deferZoomCompletion: Boolean,
  ) : CameraSessionHandle {
    override val hasFlash: Boolean = true
    override val exposureRange: Range<Int> = Range(-4, 4)
    override val exposureStepEv: Float = 0.5f
    override val previewEffectActive: Boolean = false

    private var zoomListener: ((ZoomStateSnapshot) -> Unit)? = null
    private val pendingZoomCallbacks = mutableListOf<(Result<Unit>) -> Unit>()
    var lastRequestedZoom: Float? = null
    var lastExposureEv: Float? = null

    override fun observeZoomStateDetails(onZoomChanged: (ZoomStateSnapshot) -> Unit) {
      zoomListener = onZoomChanged
    }

    fun emitZoomSnapshot(snapshot: ZoomStateSnapshot) {
      minZoom = snapshot.minZoomRatio
      maxZoom = snapshot.maxZoomRatio
      zoomListener?.invoke(snapshot)
    }

    override fun applyZoom(zoomRatio: Float) {
      lastRequestedZoom = zoomRatio
    }

    override fun applyZoomWithResult(
      zoomRatio: Float,
      onResult: (Result<Unit>) -> Unit,
    ) {
      lastRequestedZoom = zoomRatio
      pendingZoomCallbacks.add(onResult)
      if (!deferZoomCompletion) {
        onResult(Result.success(Unit))
      }
    }

    fun completeLastZoom(result: Result<Unit>) {
      pendingZoomCallbacks.lastOrNull()?.invoke(result)
    }

    fun completeZoomAt(index: Int, result: Result<Unit>) {
      pendingZoomCallbacks[index].invoke(result)
    }

    override fun setFlashMode(flashMode: FlashMode) {}
    override fun setTargetRotation(rotation: Int) {}
    override fun applyExposureEv(targetEv: Float) {
      lastExposureEv = targetEv
    }
    override fun setImagingProfile(profile: ImagingProfileSpec) {}
    override fun release() {
      zoomListener = null
    }
    override fun takePicture(
      outputOptions: ImageCapture.OutputFileOptions,
      onSuccess: (Uri?) -> Unit,
      onError: (String) -> Unit,
    ) {
      onSuccess(null)
    }
  }
}
