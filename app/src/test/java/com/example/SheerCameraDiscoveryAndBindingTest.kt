package com.example

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.net.Uri
import android.os.Build
import android.util.Range
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.example.camera.ActivePhysicalCameraTracker
import com.example.camera.CameraBackend
import com.example.camera.CameraBindConfig
import com.example.camera.CameraBindState
import com.example.camera.CameraCharacteristicsSnapshot
import com.example.camera.CameraProviderHandle
import com.example.camera.CameraSessionHandle
import com.example.camera.LENS_FALLBACK_NOTICE
import com.example.camera.RearLensDiscovery
import com.example.camera.SheerCameraController
import com.example.camera.executeSeparatedBind
import com.example.camera.resolveBoundCameraMetadata
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.feedback.DeviceShutterPolicy
import com.example.feedback.SheerShutterSoundPlayer
import com.example.feedback.ShutterSoundBackend
import com.example.feedback.ShutterSoundProfile
import com.example.imaging.ImagingProfileSpec
import com.example.model.ActivePhysicalCameraState
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.LensSwitchStrategy
import com.example.model.PhysicalLensInfo
import com.example.model.PhysicalLensRole
import com.example.model.PhysicalSensorConfirmation
import com.example.model.SheerResolutionResolver
import com.example.model.SupportedResolution
import com.example.ui.components.SheerPhysicalLensStrip
import com.example.viewmodel.SheerViewModel
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class SheerCameraDiscoveryAndBindingTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val mainDispatcher = StandardTestDispatcher()

  private val capBackward = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE
  private val capLogical = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA
  private val capDepth = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT
  private val capMono = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME
  private val cfaMono = CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_MONO
  private val cfaNir = CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_NIR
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
  // 1. Rear-camera capability filtering & logical multi-camera discovery
  // -------------------------------------------------------------------------

  @Test
  fun `standalone rear discovery filters out depth, IR, monochrome, front, and non-JPEG cameras`() {
    val usableMain =
      snapshot(
        id = "main",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward),
        hasJpeg = true,
        focalMm = 5.4f,
        sensorWidthMm = 7.4f,
        cfa = cfaRggb,
      )
    val depthOnly =
      snapshot(
        id = "depth",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capDepth),
        hasJpeg = false,
      )
    val monoCapability =
      snapshot(
        id = "mono_cap",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward, capMono),
        hasJpeg = true,
      )
    val monoCfa =
      snapshot(
        id = "mono_cfa",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward),
        hasJpeg = true,
        cfa = cfaMono,
      )
    val nirIr =
      snapshot(
        id = "ir_nir",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward),
        hasJpeg = true,
        cfa = cfaNir,
      )
    val noJpeg =
      snapshot(
        id = "raw_only",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward),
        hasJpeg = false,
      )
    val frontCamera =
      snapshot(
        id = "front",
        facing = CameraCharacteristics.LENS_FACING_FRONT,
        capabilities = intArrayOf(capBackward),
        hasJpeg = true,
      )
    val noCaps =
      snapshot(
        id = "broken",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = null,
        hasJpeg = true,
      )

    val discovered =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots =
          listOf(usableMain, depthOnly, monoCapability, monoCfa, nirIr, noJpeg, frontCamera, noCaps),
        sdkInt = Build.VERSION_CODES.Q,
      )

    assertEquals(listOf("main"), discovered.map { it.cameraId })
    assertEquals(LensSwitchStrategy.CAMERA_SELECTOR, discovered.single().switchStrategy)
  }

  @Test
  fun `logical multi-camera expands only when LOGICAL_MULTI_CAMERA capability exists on API 28+`() {
    val physUw = snapshot("2", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward), true, 1.6f, 4.1f)
    val physW = snapshot("3", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward), true, 5.4f, 7.4f)
    val physT = snapshot("4", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward), true, 15.0f, 7.4f)
    val lookup = mapOf("2" to physUw, "3" to physW, "4" to physT)

    val logicalWithoutCapability =
      snapshot(
        id = "0",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward),
        hasJpeg = true,
        physicalIds = setOf("2", "3", "4"),
        zoomRange = 0.6f to 8.0f,
      )
    val noCapResult =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(logicalWithoutCapability),
        lookupPhysicalCharacteristics = { lookup[it] },
        sdkInt = Build.VERSION_CODES.P,
      )
    assertEquals(listOf("0"), noCapResult.map { it.cameraId })
    assertEquals(LensSwitchStrategy.CAMERA_SELECTOR, noCapResult.single().switchStrategy)

    val logicalWithCapability = logicalWithoutCapability.copy(capabilities = intArrayOf(capBackward, capLogical))

    // API 27 must not expand physicalCameraIds
    val api27Result =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(logicalWithCapability),
        lookupPhysicalCharacteristics = { lookup[it] },
        sdkInt = Build.VERSION_CODES.O_MR1,
      )
    assertEquals(listOf("0"), api27Result.map { it.cameraId })
    assertEquals(LensSwitchStrategy.CAMERA_SELECTOR, api27Result.single().switchStrategy)

    // API 28+ with capability expands valid physical sub-cameras
    val api28Result =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(logicalWithCapability),
        lookupPhysicalCharacteristics = { lookup[it] },
        sdkInt = Build.VERSION_CODES.P,
      )
    assertEquals(listOf("2", "3", "4"), api28Result.map { it.cameraId })
    assertTrue(api28Result.all { it.switchStrategy == LensSwitchStrategy.LOGICAL_ZOOM_TARGET })
    assertTrue(api28Result.all { it.parentLogicalCameraId == "0" })

    // Inverted zoom range must skip expansion safely
    val invertedZoomLogical = logicalWithCapability.copy(zoomRange = 5.0f to 1.0f)
    val invertedResult =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(invertedZoomLogical),
        lookupPhysicalCharacteristics = { lookup[it] },
        sdkInt = Build.VERSION_CODES.P,
      )
    assertEquals(listOf("0"), invertedResult.map { it.cameraId })
    assertEquals(LensSwitchStrategy.CAMERA_SELECTOR, invertedResult.single().switchStrategy)
  }

  @Test
  fun `mixed device exposes both logical sub-cameras and usable standalone rear cameras without duplication`() {
    val logical =
      snapshot(
        id = "0",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward, capLogical),
        hasJpeg = true,
        focalMm = 5.4f,
        sensorWidthMm = 7.4f,
        physicalIds = setOf("2", "3", "4"),
        zoomRange = 0.6f to 8.0f,
      )
    val standaloneAux =
      snapshot(
        id = "5",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward),
        hasJpeg = true,
        focalMm = 4.5f,
        sensorWidthMm = 5.0f, // ~32mm eq macro aux
        minFocusDiopters = 20f,
      )
    // Independently exposed camera sharing ID "4" with logical tele sub-camera -> keep standalone once
    val standaloneTele =
      snapshot(
        id = "4",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward),
        hasJpeg = true,
        focalMm = 15.0f,
        sensorWidthMm = 7.4f,
      )
    val lookup =
      mapOf(
        "2" to snapshot("2", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward), true, 1.6f, 4.1f),
        "3" to snapshot("3", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward), true, 5.4f, 7.4f),
        "4" to standaloneTele,
      )

    val discovered =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(logical, standaloneAux, standaloneTele),
        lookupPhysicalCharacteristics = { lookup[it] },
        sdkInt = Build.VERSION_CODES.Q,
      )

    assertEquals(setOf("2", "3", "4", "5"), discovered.map { it.cameraId }.toSet())
    val tele = discovered.first { it.cameraId == "4" }
    assertEquals(LensSwitchStrategy.CAMERA_SELECTOR, tele.switchStrategy)
    val aux = discovered.first { it.cameraId == "5" }
    assertEquals(LensSwitchStrategy.CAMERA_SELECTOR, aux.switchStrategy)
    assertEquals(PhysicalLensRole.MACRO, aux.role)
    val uw = discovered.first { it.cameraId == "2" }
    assertEquals(LensSwitchStrategy.LOGICAL_ZOOM_TARGET, uw.switchStrategy)
    assertEquals("0", uw.parentLogicalCameraId)
  }

  @Test
  fun `invalid or non-rear physical sub-cameras and throwing characteristic lookups are skipped gracefully`() {
    val logical =
      snapshot(
        id = "0",
        facing = CameraCharacteristics.LENS_FACING_BACK,
        capabilities = intArrayOf(capBackward, capLogical),
        hasJpeg = true,
        focalMm = 5.4f,
        sensorWidthMm = 7.4f,
        physicalIds = setOf("good_uw", "good_w", "front_bad", "mono_bad", "throws_bad", "no_focal"),
        zoomRange = 0.5f to 5.0f,
      )

    val discovered =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(logical),
        lookupPhysicalCharacteristics = { id ->
          when (id) {
            "good_uw" -> snapshot("good_uw", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward), true, 1.6f, 4.1f)
            "good_w" -> snapshot("good_w", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward), true, 5.4f, 7.4f)
            "front_bad" -> snapshot("front_bad", CameraCharacteristics.LENS_FACING_FRONT, intArrayOf(capBackward), true, 3.0f, 4.0f)
            "mono_bad" -> snapshot("mono_bad", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward, capMono), true, 5.0f, 6.0f)
            "throws_bad" -> throw IllegalArgumentException("Vendor Camera2 access error")
            "no_focal" -> snapshot("no_focal", CameraCharacteristics.LENS_FACING_BACK, intArrayOf(capBackward), true, null, null)
            else -> null
          }
        },
        sdkInt = Build.VERSION_CODES.Q,
      )

    assertEquals(listOf("good_uw", "good_w"), discovered.map { it.cameraId })

    // If fewer than 2 valid physical sub-cameras survive, keep the parent logical camera usable.
    val degraded =
      RearLensDiscovery.discoverFromSnapshots(
        standaloneSnapshots = listOf(logical),
        lookupPhysicalCharacteristics = { throw RuntimeException("Characteristics unavailable") },
        sdkInt = Build.VERSION_CODES.Q,
      )
    assertEquals(listOf("0"), degraded.map { it.cameraId })
    assertEquals(LensSwitchStrategy.CAMERA_SELECTOR, degraded.single().switchStrategy)
  }

  // -------------------------------------------------------------------------
  // 2. Separated selector binding failures vs GPU effect failures
  // -------------------------------------------------------------------------

  @Test
  fun `selector failure falls back to default camera with GPU effect still enabled`() {
    val defaultSession = FakeSessionHandle(previewEffectActive = true)
    var effectFailureCalls = 0
    var cleanupCalls = 0

    val result =
      executeSeparatedBind(
        hasRequestedSelector = true,
        requestedSelectorMatchesHardware = true,
        usePreviewEffect = true,
        bindRequestedWithEffect = { throw IllegalArgumentException("Selected camera unavailable") },
        bindDefaultWithEffect = { defaultSession },
        bindRequestedWithoutEffect = { error("Should not be called when default succeeds with effect") },
        bindDefaultWithoutEffect = { error("Should not disable effect for selector failure") },
        cleanupAfterFailedAttempt = { cleanupCalls++ },
        onConfirmedEffectFailure = { effectFailureCalls++ },
      )

    assertTrue(result.usedSelectorFallback)
    assertFalse(result.usedEffectFallback)
    assertTrue(result.session.previewEffectActive)
    assertEquals(0, effectFailureCalls)
    assertEquals(1, cleanupCalls)
  }

  @Test
  fun `missing requested selector falls back directly to default camera preserving GPU effect`() {
    val defaultSession = FakeSessionHandle(previewEffectActive = true)
    var effectFailureCalls = 0

    val result =
      executeSeparatedBind(
        hasRequestedSelector = true,
        requestedSelectorMatchesHardware = false,
        usePreviewEffect = true,
        bindRequestedWithEffect = { error("Should not attempt missing selector") },
        bindDefaultWithEffect = { defaultSession },
        bindRequestedWithoutEffect = { error("Should not attempt missing selector") },
        bindDefaultWithoutEffect = { error("Should keep GPU effect enabled") },
        cleanupAfterFailedAttempt = {},
        onConfirmedEffectFailure = { effectFailureCalls++ },
      )

    assertTrue(result.usedSelectorFallback)
    assertFalse(result.usedEffectFallback)
    assertTrue(result.session.previewEffectActive)
    assertEquals(0, effectFailureCalls)
  }

  @Test
  fun `genuine GPU effect failure triggers fallback while keeping camera bindable`() {
    val noEffectSession = FakeSessionHandle(previewEffectActive = false)
    var reportedError: Throwable? = null

    val result =
      executeSeparatedBind(
        hasRequestedSelector = false,
        requestedSelectorMatchesHardware = false,
        usePreviewEffect = true,
        bindRequestedWithEffect = { error("unused") },
        bindDefaultWithEffect = { throw IllegalStateException("CameraEffect unsupported on GPU") },
        bindRequestedWithoutEffect = { error("unused") },
        bindDefaultWithoutEffect = { noEffectSession },
        cleanupAfterFailedAttempt = {},
        onConfirmedEffectFailure = { reportedError = it },
      )

    assertFalse(result.usedSelectorFallback)
    assertTrue(result.usedEffectFallback)
    assertFalse(result.session.previewEffectActive)
    assertNotNull(reportedError)
    assertEquals("CameraEffect unsupported on GPU", reportedError?.message)
  }

  @Test
  fun `total camera bind failure even without effect does not blame GPU preview effects`() {
    var effectFailureCalls = 0
    var threw = false

    try {
      executeSeparatedBind(
        hasRequestedSelector = false,
        requestedSelectorMatchesHardware = false,
        usePreviewEffect = true,
        bindRequestedWithEffect = { error("unused") },
        bindDefaultWithEffect = { throw IllegalStateException("Camera service disconnected") },
        bindRequestedWithoutEffect = { error("unused") },
        bindDefaultWithoutEffect = { throw IllegalStateException("Camera service disconnected") },
        cleanupAfterFailedAttempt = {},
        onConfirmedEffectFailure = { effectFailureCalls++ },
      )
    } catch (_: IllegalStateException) {
      threw = true
    }

    assertTrue(threw)
    assertEquals(0, effectFailureCalls)
  }

  @Test
  fun `fallback metadata recalculates activeLens, supported resolutions, and warning from actual bound camera`() {
    val failedLens = PhysicalLensInfo("aux_fail", PhysicalLensRole.MACRO, "M", 1.2f, switchStrategy = LensSwitchStrategy.CAMERA_SELECTOR)
    val defaultLens = PhysicalLensInfo("0", PhysicalLensRole.WIDE, "1×", 1.0f, switchStrategy = LensSwitchStrategy.CAMERA_SELECTOR)
    val defaultSizes = listOf(SupportedResolution(4000, 3000), SupportedResolution(1920, 1080))

    val metadata =
      resolveBoundCameraMetadata(
        lensFacing = CameraLensFacing.REAR,
        requestedRearCameraId = "aux_fail",
        requestedLensWasStandaloneSelector = true,
        actualBoundCameraId = "0",
        discoveredRearLenses = listOf(defaultLens, failedLens),
        usedSelectorFallback = true,
        actualSupportedResolutions = defaultSizes,
        preferredCaptureResolutionKey = "mp_50",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
      )

    assertEquals("0", metadata.activeLens?.cameraId)
    assertEquals(defaultSizes, metadata.supportedResolutions)
    assertTrue(metadata.resolvedCaptureResolution.usedFallback)
    assertEquals(4000, metadata.resolvedCaptureResolution.selected?.width)
    assertEquals(LENS_FALLBACK_NOTICE, metadata.lensFallbackNotice)
  }

  @Test
  fun `controller keeps preview effects enabled after selector fallback and disables only on genuine GPU failure`() {
    val lifecycle = TestLifecycleOwner()
    val usePreviewEffectHistory = mutableListOf<Boolean>()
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
          usePreviewEffectHistory.add(usePreviewEffect)
          return if (config.selectedRearCameraId == "bad_aux") {
            // Simulate selector fallback handled cleanly with GPU effect intact.
            FakeSessionHandle(
              previewEffectActive = usePreviewEffect,
              activeLens = PhysicalLensInfo("0", PhysicalLensRole.WIDE, "1×", 1.0f),
              lensFallbackNotice = LENS_FALLBACK_NOTICE,
            )
          } else {
            // Next bind fails with a genuine GPU error.
            onPreviewEffectError(IllegalStateException("GL failure"))
            FakeSessionHandle(previewEffectActive = false)
          }
        }
      }
    val backend =
      object : CameraBackend {
        override fun requestProvider(
          onSuccess: (CameraProviderHandle) -> Unit,
          onError: (Throwable) -> Unit,
        ) = onSuccess(provider)
      }
    val controller = SheerCameraController(backend = backend, mainExecutor = { it.run() })

    // 1. Selector fallback keeps effect active and emits notice.
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
      selectedRearCameraId = "bad_aux",
    )
    val boundAfterSelectorFallback = controller.bindState.value as CameraBindState.Bound
    assertEquals("0", boundAfterSelectorFallback.activeLens?.cameraId)
    assertTrue(boundAfterSelectorFallback.previewEffectActive)
    assertEquals(LENS_FALLBACK_NOTICE, boundAfterSelectorFallback.lensFallbackNotice)
    assertNull(controller.previewEffectNotice.value)

    // 2. Subsequent bind still requests previewEffect = true.
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
      selectedRearCameraId = null,
    )
    assertEquals(listOf(true, true), usePreviewEffectHistory)
    assertEquals("GL failure", controller.previewEffectNotice.value)

    // 3. After genuine GPU failure, subsequent binds request previewEffect = false.
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_16_9,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
      selectedRearCameraId = null,
    )
    assertEquals(listOf(true, true, false), usePreviewEffectHistory)
    lifecycle.destroy()
  }

  // -------------------------------------------------------------------------
  // 3. Active physical-camera observation (confirmed, unknown, unavailable)
  // -------------------------------------------------------------------------

  @Test
  fun `active physical camera tracker distinguishes unavailable, unknown, unmapped, confirmed, and released states`() {
    // Non-logical camera -> UNAVAILABLE
    val standaloneTracker =
      ActivePhysicalCameraTracker(
        isLogicalMultiCamera = false,
        knownPhysicalLensIds = emptySet(),
        sdkInt = Build.VERSION_CODES.Q,
      )
    assertEquals(PhysicalSensorConfirmation.UNAVAILABLE, standaloneTracker.currentState.confirmation)
    assertNull(standaloneTracker.captureCallback)

    // API 28 logical camera -> UNAVAILABLE (LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID requires API 29+)
    val api28Tracker =
      ActivePhysicalCameraTracker(
        isLogicalMultiCamera = true,
        knownPhysicalLensIds = setOf("2", "3"),
        sdkInt = Build.VERSION_CODES.P,
      )
    assertEquals(PhysicalSensorConfirmation.UNAVAILABLE, api28Tracker.currentState.confirmation)
    assertNull(api28Tracker.captureCallback)

    // API 29+ logical camera
    val tracker =
      ActivePhysicalCameraTracker(
        isLogicalMultiCamera = true,
        knownPhysicalLensIds = setOf("2", "3", "4"),
        sdkInt = Build.VERSION_CODES.Q,
      )
    val updates = mutableListOf<ActivePhysicalCameraState>()
    tracker.setListener { updates.add(it) }

    // Initial state is UNKNOWN (never inferred from zoom ratio)
    assertEquals(PhysicalSensorConfirmation.UNKNOWN, updates.last().confirmation)
    assertNotNull(tracker.captureCallback)

    // Blank / null reported ID stays UNKNOWN
    tracker.onPhysicalCameraIdReported("")
    tracker.onPhysicalCameraIdReported(null)
    assertEquals(PhysicalSensorConfirmation.UNKNOWN, updates.last().confirmation)

    // Unmapped vendor ID stays UNKNOWN with reportedPhysicalCameraId preserved
    tracker.onPhysicalCameraIdReported("vendor_fusion_99")
    assertEquals(PhysicalSensorConfirmation.UNKNOWN, updates.last().confirmation)
    assertEquals("vendor_fusion_99", updates.last().reportedPhysicalCameraId)
    assertNull(updates.last().matchedLensId)

    // Known ID confirms exact sensor & deduplicates repeated frames
    tracker.onPhysicalCameraIdReported("4")
    val countAfterConfirm = updates.size
    tracker.onPhysicalCameraIdReported("4")
    assertEquals(countAfterConfirm, updates.size)
    assertTrue(updates.last().isConfirmed)
    assertEquals("4", updates.last().matchedLensId)

    // Switching physical sensor updates state cleanly
    tracker.onPhysicalCameraIdReported("2")
    assertEquals("2", updates.last().matchedLensId)

    // After release(), late capture results are ignored
    tracker.release()
    val countAfterRelease = updates.size
    tracker.onPhysicalCameraIdReported("3")
    assertEquals(countAfterRelease, updates.size)
  }

  @Test
  fun `viewModel surfaces non-blocking lens fallback warning and tracks only confirmed physical lens`() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val tempFile = File.createTempFile("sheer_discovery_vm_", ".preferences_pb")
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { tempFile })
    val settingsRepo = SheerSettingsRepository(dataStore)
    val galleryRepo = SheerGalleryRepository(app)
    val session =
      FakeSessionHandle(
        previewEffectActive = true,
        availableRearLenses =
          listOf(
            PhysicalLensInfo("uw", PhysicalLensRole.ULTRAWIDE, "0.6×", 0.6f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET, parentLogicalCameraId = "0"),
            PhysicalLensInfo("w", PhysicalLensRole.WIDE, "1×", 1.0f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET, parentLogicalCameraId = "0"),
            PhysicalLensInfo("t", PhysicalLensRole.TELEPHOTO, "3×", 3.0f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET, parentLogicalCameraId = "0"),
          ),
        lensFallbackNotice = LENS_FALLBACK_NOTICE,
      )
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
        ): CameraSessionHandle = session
      }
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
    try {
      controller.bindToLifecycle(
        lifecycleOwner = lifecycle,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_4_3,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
        selectedRearCameraId = "missing_aux",
      )
      advanceUntilIdle()

      // Non-blocking fallback warning surfaced cleanly
      assertEquals(LENS_FALLBACK_NOTICE, vm.uiState.value.statusMessage)
      assertFalse(vm.uiState.value.isStatusError)
      assertNull(vm.uiState.value.activeLogicalLensId)

      // Zooming to 3x does NOT claim tele sensor is active before confirmation
      vm.setZoomRatio(3.0f, force = true)
      advanceUntilIdle()
      assertNull(vm.uiState.value.activeLogicalLensId)

      // Once HAL confirms physical camera "w" (even at 3x zoom!), UI reflects confirmed "w"
      session.emitPhysicalCamera(
        ActivePhysicalCameraState(
          confirmation = PhysicalSensorConfirmation.CONFIRMED,
          reportedPhysicalCameraId = "w",
          matchedLensId = "w",
        ),
      )
      advanceUntilIdle()
      assertEquals("w", vm.uiState.value.activeLogicalLensId)
    } finally {
      lifecycle.destroy()
      scope.cancel()
      tempFile.delete()
    }
  }

  @Test
  fun `lens strip labels unconfirmed logical chips as zoom targets and highlights confirmed sensor honestly`() {
    val lenses =
      listOf(
        PhysicalLensInfo("uw", PhysicalLensRole.ULTRAWIDE, "0.6×", 0.6f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET),
        PhysicalLensInfo("w", PhysicalLensRole.WIDE, "1×", 1.0f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET),
        PhysicalLensInfo("t", PhysicalLensRole.TELEPHOTO, "3×", 3.0f, switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET),
      )

    // Confirmed physical ID = "w" even though zoomRatio is 3.0x -> highlights "w" honestly, not "t"!
    composeTestRule.setContent {
      SheerPhysicalLensStrip(
        lenses = lenses,
        activeLensId = "w",
        currentZoomRatio = 3.0f,
        lensFacing = CameraLensFacing.REAR,
        enabled = true,
        onSelectLens = {},
        activePhysicalCamera =
          ActivePhysicalCameraState(
            confirmation = PhysicalSensorConfirmation.CONFIRMED,
            reportedPhysicalCameraId = "w",
            matchedLensId = "w",
          ),
      )
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("physical_lens_chip_w").assertIsSelected()
    composeTestRule.onNodeWithContentDescription("Active Wide sensor (1×)").assertIsSelected()
    composeTestRule.onNodeWithContentDescription("Zoom target 3×").assertExists()
  }

  // -------------------------------------------------------------------------
  // Helpers
  // -------------------------------------------------------------------------

  private fun snapshot(
    id: String,
    facing: Int?,
    capabilities: IntArray?,
    hasJpeg: Boolean,
    focalMm: Float? = 5.4f,
    sensorWidthMm: Float? = 7.4f,
    minFocusDiopters: Float? = null,
    hasFlash: Boolean = true,
    cfa: Int? = cfaRggb,
    physicalIds: Set<String> = emptySet(),
    zoomRange: Pair<Float, Float>? = null,
  ) =
    CameraCharacteristicsSnapshot(
      cameraId = id,
      lensFacing = facing,
      capabilities = capabilities,
      hasJpegOutput = hasJpeg,
      focalLengthMm = focalMm,
      sensorPhysicalWidthMm = sensorWidthMm,
      minFocusDistanceDiopters = minFocusDiopters,
      hasFlash = hasFlash,
      colorFilterArrangement = cfa,
      physicalCameraIds = physicalIds,
      zoomRange = zoomRange,
    )

  private class TestLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle get() = registry
    fun destroy() {
      registry.currentState = Lifecycle.State.DESTROYED
    }
  }

  private class FakeSessionHandle(
    override val minZoom: Float = 0.6f,
    override val maxZoom: Float = 6.0f,
    override val hasFlash: Boolean = true,
    override val exposureRange: Range<Int> = Range(-4, 4),
    override val exposureStepEv: Float = 0.5f,
    override val previewEffectActive: Boolean = false,
    override val availableRearLenses: List<PhysicalLensInfo> = emptyList(),
    override val activeLens: PhysicalLensInfo? = null,
    override val lensFallbackNotice: String? = null,
  ) : CameraSessionHandle {
    private var physicalListener: ((ActivePhysicalCameraState) -> Unit)? = null
    override var activePhysicalCameraState: ActivePhysicalCameraState = ActivePhysicalCameraState()
      private set

    override fun observeActivePhysicalCamera(onChanged: (ActivePhysicalCameraState) -> Unit) {
      physicalListener = onChanged
      onChanged(activePhysicalCameraState)
    }

    fun emitPhysicalCamera(state: ActivePhysicalCameraState) {
      activePhysicalCameraState = state
      physicalListener?.invoke(state)
    }

    override fun setFlashMode(flashMode: FlashMode) {}
    override fun setTargetRotation(rotation: Int) {}
    override fun applyZoom(zoomRatio: Float) {}
    override fun applyExposureEv(targetEv: Float) {}
    override fun setImagingProfile(profile: ImagingProfileSpec) {}
    override fun release() {
      physicalListener = null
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
