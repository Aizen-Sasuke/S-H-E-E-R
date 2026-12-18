package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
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
import com.example.camera.ImageProcessingException
import com.example.camera.JpegImageDecoder
import com.example.camera.SheerCameraController
import com.example.camera.SheerImageProcessor
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.MonochromeResponse
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerGlPreviewProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerToneMath
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.SheerPresets
import com.example.viewmodel.SheerViewModel
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SheerImagingEngineTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private class TestLifecycleOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle
      get() = registry
  }

  private class FakeImagingSession(
    override val minZoom: Float = 1.0f,
    override val maxZoom: Float = 4.0f,
    override val hasFlash: Boolean = true,
    override val exposureRange: Range<Int> = Range(-4, 4),
    override val exposureStepEv: Float = 0.5f,
    override val previewEffectActive: Boolean = true,
    private val captureWriter: ((ImageCapture.OutputFileOptions) -> Unit)? = null,
  ) : CameraSessionHandle {
    val profileHistory = mutableListOf<ImagingProfileSpec>()
    var released = false
    var takePictureCount = 0

    override fun setFlashMode(flashMode: FlashMode) {}

    override fun setTargetRotation(rotation: Int) {}

    override fun applyZoom(zoomRatio: Float) {}

    override fun applyExposureEv(targetEv: Float) {}

    override fun setImagingProfile(profile: ImagingProfileSpec) {
      profileHistory.add(profile)
    }

    override fun release() {
      released = true
    }

    override fun takePicture(
      outputOptions: ImageCapture.OutputFileOptions,
      onSuccess: (Uri?) -> Unit,
      onError: (String) -> Unit,
    ) {
      takePictureCount++
      captureWriter?.invoke(outputOptions)
      onSuccess(Uri.parse("file:///tmp/fake_capture.jpg"))
    }
  }

  private class FakeImagingBackend(
    private val simulateSyncEffectFallback: Boolean = false,
    private val captureWriter: ((ImageCapture.OutputFileOptions) -> Unit)? = null,
  ) : CameraBackend {
    var bindCount = 0
    val sessions = mutableListOf<FakeImagingSession>()
    val usePreviewEffectHistory = mutableListOf<Boolean>()
    val effectErrorCallbacks = mutableListOf<(Throwable) -> Unit>()

    val currentSession: FakeImagingSession?
      get() = sessions.lastOrNull()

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
            usePreviewEffectHistory.add(usePreviewEffect)
            effectErrorCallbacks.add(onPreviewEffectError)

            if (simulateSyncEffectFallback && usePreviewEffect) {
              onPreviewEffectError(IllegalStateException("Sync CameraEffect bind unsupported"))
            }

            val effectActive = usePreviewEffect && !simulateSyncEffectFallback
            return FakeImagingSession(
              previewEffectActive = effectActive,
              captureWriter = captureWriter,
            ).also {
              it.setImagingProfile(imagingProfile)
              sessions.add(it)
            }
          }
        }
      onSuccess(provider)
    }
  }

  @Test(expected = IllegalArgumentException::class)
  fun `profile validation rejects invalid monochrome weights`() {
    MonochromeResponse(redWeight = -0.1f, greenWeight = 0.6f, blueWeight = 0.5f)
  }

  @Test(expected = IllegalArgumentException::class)
  fun `profile validation rejects out-of-range contrast`() {
    ImagingProfileSpec(id = "invalid", displayName = "Invalid", contrast = 3.5f)
  }

  @Test
  fun `isIdentity considers every image-changing parameter accurately`() {
    val neutralEnabled =
      ImagingProfileSpec(
        id = "neutral_enabled",
        displayName = "Neutral Enabled",
        isProcessingEnabled = true,
      )
    assertTrue(neutralEnabled.isIdentity)

    // When processing is disabled, any parameter values stay neutral/identity
    val disabledWithParams =
      ImagingProfileSpec(
        id = "disabled",
        displayName = "Disabled",
        isProcessingEnabled = false,
        monochrome = MonochromeResponse(0.3f, 0.5f, 0.2f),
        contrast = 1.4f,
        saturation = 0.4f,
        temperature = 0.3f,
        tint = -0.2f,
        shadowLift = 0.1f,
        highlightRollOff = 0.5f,
        sensorNoiseAmount = 0.03f,
        sharpening = 0.4f,
        vignette = 0.3f,
        bloom = 0.2f,
      )
    assertTrue(disabledWithParams.isIdentity)

    // Every individual image-changing parameter must mark the profile non-identity
    val singleParameterProfiles =
      listOf(
        "monochrome" to neutralEnabled.copy(monochrome = MonochromeResponse(0.3f, 0.59f, 0.11f)),
        "contrast_up" to neutralEnabled.copy(contrast = 1.05f),
        "contrast_down" to neutralEnabled.copy(contrast = 0.95f),
        "saturation_down" to neutralEnabled.copy(saturation = 0.8f),
        "saturation_up" to neutralEnabled.copy(saturation = 1.2f),
        "temperature_warm" to neutralEnabled.copy(temperature = 0.15f),
        "temperature_cool" to neutralEnabled.copy(temperature = -0.15f),
        "tint_magenta" to neutralEnabled.copy(tint = 0.15f),
        "tint_green" to neutralEnabled.copy(tint = -0.15f),
        "shadowLift_pos" to neutralEnabled.copy(shadowLift = 0.02f),
        "shadowLift_neg" to neutralEnabled.copy(shadowLift = -0.02f),
        "highlightRollOff" to neutralEnabled.copy(highlightRollOff = 0.25f),
        "sensorNoiseAmount" to neutralEnabled.copy(sensorNoiseAmount = 0.01f),
        "sharpening" to neutralEnabled.copy(sharpening = 0.15f),
        "vignette" to neutralEnabled.copy(vignette = 0.2f),
        "bloom" to neutralEnabled.copy(bloom = 0.15f),
      )

    singleParameterProfiles.forEach { (paramName, profile) ->
      assertFalse("Expected $paramName to make profile non-identity", profile.isIdentity)
    }
  }

  @Test
  fun `june, mabel, frankie, and sh_02 are active imaging profiles while neutral stays identity`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val lutRepo = com.example.imaging.SheerLutRepository(context)

    val mono = SheerImagingProfiles.forPresetId("sh_02", lutRepo)
    assertFalse(mono.isIdentity)
    assertTrue(mono.isProcessingEnabled)
    assertEquals("sh_02", mono.id)

    listOf("june", "mabel", "frankie").forEach { id ->
      val spec = SheerImagingProfiles.forPresetId(id, lutRepo)
      assertFalse("Expected $id to be an active imaging profile", spec.isIdentity)
      assertTrue(spec.isProcessingEnabled)
      assertEquals(id, spec.id)
    }

    listOf("neutral", "unmapped_id").forEach { id ->
      val spec = SheerImagingProfiles.forPresetId(id, lutRepo)
      assertTrue("Expected $id to remain unprocessed identity", spec.isIdentity)
    }
  }

  @Test
  fun `monochrome tone math renders true grayscale with highlight retention and shadow protection`() {
    val mono = SheerImagingProfiles.Mono400

    val (sr, sg, sb) = SheerToneMath.processRgbNormalized(0.76f, 0.56f, 0.44f, 12, 18, mono)
    val (br, bg, bb) = SheerToneMath.processRgbNormalized(0.20f, 0.30f, 0.85f, 12, 18, mono)
    assertEquals(sr, sg, 0.0001f)
    assertEquals(sg, sb, 0.0001f)
    assertEquals(br, bg, 0.0001f)
    assertEquals(bg, bb, 0.0001f)
    assertTrue(sr > br)

    val highMid = SheerToneMath.applyToneCurve(0.84f, mono.contrast, mono.shadowLift, mono.highlightRollOff)
    val nearWhite = SheerToneMath.applyToneCurve(0.98f, mono.contrast, mono.shadowLift, mono.highlightRollOff)
    assertTrue(nearWhite > highMid)
    assertTrue(highMid < 0.96f)

    val deepShadow = SheerToneMath.applyToneCurve(0.08f, mono.contrast, mono.shadowLift, mono.highlightRollOff)
    assertTrue(deepShadow in 0.02f..0.15f)
  }

  @Test
  fun `captured color bitmap and jpeg receive SH-02 monochrome look and retain profile identity`() {
    val colorBitmap = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
    for (y in 0 until 90) {
      for (x in 0 until 120) {
        val r = (x * 2).coerceIn(20, 240)
        val g = (y * 2 + 20).coerceIn(20, 220)
        val b = ((120 - x) * 2).coerceIn(10, 210)
        colorBitmap.setPixel(x, y, Color.rgb(r, g, b))
      }
    }

    val sourceFile = tempFolder.newFile("color_src.jpg")
    FileOutputStream(sourceFile).use { out ->
      colorBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
    }
    colorBitmap.recycle()

    val processedOut = tempFolder.newFile("mono_out.jpg")
    val result =
      SheerImageProcessor.processCapturedJpeg(
        sourceFile = sourceFile,
        outputFile = processedOut,
        aspectRatioOption = AspectRatioOption.RATIO_1_1,
        imagingProfile = SheerImagingProfiles.Mono400,
        profileLabel = "SHEER SH-02 Mono 400",
      )

    assertTrue(result.wasCropped)
    assertTrue(result.wasProfileProcessed)
    assertEquals(90, result.orientedWidth)
    assertEquals(90, result.orientedHeight)

    val decoded = BitmapFactory.decodeFile(result.outputFile.absolutePath)
    for (sampleY in listOf(10, 45, 80)) {
      for (sampleX in listOf(10, 45, 80)) {
        val pixel = decoded.getPixel(sampleX, sampleY)
        assertEquals(Color.red(pixel), Color.green(pixel))
        assertEquals(Color.green(pixel), Color.blue(pixel))
      }
    }
    decoded.recycle()

    val exif = ExifInterface(result.outputFile.absolutePath)
    assertEquals("SHEER SH-02 Mono 400", exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION))
    assertEquals("SHEER", exif.getAttribute(ExifInterface.TAG_SOFTWARE))
    assertEquals("SH-02", SheerGalleryRepository.parseProfileCode("SHEER_SH02_20261218_120000"))

    // Neutral profile at matching 4:3 leaves source JPEG untouched
    val neutralOut = tempFolder.newFile("neutral_out.jpg")
    val neutralResult =
      SheerImageProcessor.processCapturedJpeg(
        sourceFile = sourceFile,
        outputFile = neutralOut,
        aspectRatioOption = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Neutral,
      )
    assertFalse(neutralResult.wasCropped)
    assertFalse(neutralResult.wasProfileProcessed)
    assertEquals(sourceFile, neutralResult.outputFile)
  }

  @Test
  fun `failed SH-02 image decoding throws error and never returns unprocessed original`() {
    val workDir = tempFolder.newFolder("decode_fail_dir")

    // Case 1: Empty / undecodable 0-byte capture using SystemJpegImageDecoder
    val emptySource = File(workDir, "empty_sh02.jpg").apply { writeBytes(ByteArray(0)) }
    val emptyOutput = File(workDir, "sh02_empty_out.jpg").apply { writeText("stale_partial") }

    val emptyFailure =
      runCatching {
        SheerImageProcessor.processCapturedJpeg(
          sourceFile = emptySource,
          outputFile = emptyOutput,
          aspectRatioOption = AspectRatioOption.RATIO_4_3,
          imagingProfile = SheerImagingProfiles.Mono400,
          profileLabel = "SHEER SH-02 Mono 400",
        )
      }.exceptionOrNull()
    assertTrue(emptyFailure is ImageProcessingException)
    assertFalse("Partial output file must be removed on failure", emptyOutput.exists())

    // Case 2: Valid header bounds, but pixel payload fails to decode -> MUST throw (not return sourceFile)
    val corruptPayloadSource = File(workDir, "corrupt_payload.jpg").apply { writeText("CORRUPT") }
    val payloadOutput = File(workDir, "sh02_payload_out.jpg").apply { writeText("stale_partial") }
    val nullPixelDecoder =
      object : JpegImageDecoder {
        override fun decodeBounds(file: File): Pair<Int, Int> = 120 to 90
        override fun decodeFull(file: File): Bitmap? = null
        override fun decodeRegion(file: File, rect: Rect): Bitmap? = null
      }

    val payloadFailure =
      runCatching {
        SheerImageProcessor.processCapturedJpeg(
          sourceFile = corruptPayloadSource,
          outputFile = payloadOutput,
          aspectRatioOption = AspectRatioOption.RATIO_4_3,
          imagingProfile = SheerImagingProfiles.Mono400,
          profileLabel = "SHEER SH-02 Mono 400",
          imageDecoder = nullPixelDecoder,
        )
      }.exceptionOrNull()

    assertTrue(payloadFailure is ImageProcessingException)
    assertFalse("Partial output file must be removed when decode returns null", payloadOutput.exists())
    val remainingTempFiles =
      workDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
    assertTrue("Staging temp files must be cleaned up", remainingTempFiles.isEmpty())

    // Neutral passthrough remains unchanged when input cannot be decoded
    val neutralOut = File(workDir, "neutral_out.jpg")
    val neutralResult =
      SheerImageProcessor.processCapturedJpeg(
        sourceFile = corruptPayloadSource,
        outputFile = neutralOut,
        aspectRatioOption = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Neutral,
        imageDecoder = nullPixelDecoder,
      )
    assertFalse(neutralResult.wasProfileProcessed)
    assertEquals(corruptPayloadSource, neutralResult.outputFile)
  }

  @Test
  fun `gallery repository cleans temps and preserves backup on SH-02 processing failure`() =
    runBlocking {
      val context = ApplicationProvider.getApplicationContext<Context>()
      val originalsDir = File(context.filesDir, "sheer_originals")
      val photosDir = File(context.filesDir, "sheer_photos")
      originalsDir.deleteRecursively()
      photosDir.deleteRecursively()
      context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }

      val failingDecoder =
        object : JpegImageDecoder {
          override fun decodeBounds(file: File): Pair<Int, Int> = 400 to 300
          override fun decodeFull(file: File): Bitmap? = null
          override fun decodeRegion(file: File, rect: Rect): Bitmap? = null
        }

      val repository = SheerGalleryRepository(context, failingDecoder)
      val tempCapture = repository.createTempCaptureFile().apply {
        writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05))
      }

      val failure =
        runCatching {
          repository.finalizeCapturedPhoto(
            tempCaptureFile = tempCapture,
            presetCode = "SH-02",
            presetName = "Mono 400",
            targetAspectRatio = AspectRatioOption.RATIO_4_3,
            imagingProfile = SheerImagingProfiles.Mono400,
          )
        }.exceptionOrNull()

      assertTrue(failure is ImageProcessingException)
      assertFalse("Temp capture file must be deleted on failure", tempCapture.exists())
      val leftoverCacheFiles =
        context.cacheDir.listFiles()?.filter { it.name.startsWith("sheer_") }.orEmpty()
      assertTrue("All temporary cache files must be cleaned up", leftoverCacheFiles.isEmpty())
      val savedOutputs = photosDir.listFiles().orEmpty()
      assertTrue("Failed SH-02 must never save an output photo", savedOutputs.isEmpty())
      val backups = originalsDir.listFiles()?.filter { it.extension == "jpg" }.orEmpty()
      assertEquals("Valid non-empty pre-effect backup should be preserved", 1, backups.size)
    }

  @Test
  fun `viewModel surfaces capture error instead of saving false SH-02 frame`() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    application.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    File(application.filesDir, "sheer_photos").deleteRecursively()

    val backend =
      FakeImagingBackend(
        captureWriter = { options ->
          val targetField = ImageCapture.OutputFileOptions::class.java.getDeclaredField("mFile")
          targetField.isAccessible = true
          val targetFile = targetField.get(options) as? File
          targetFile?.writeBytes(byteArrayOf(0x10, 0x20, 0x30))
        },
      )
    val failingDecoder =
      object : JpegImageDecoder {
        override fun decodeBounds(file: File): Pair<Int, Int> = 400 to 300
        override fun decodeFull(file: File): Bitmap? = null
        override fun decodeRegion(file: File, rect: Rect): Bitmap? = null
      }
    val controller = SheerCameraController(backend, Executor { it.run() })
    val repository = SheerGalleryRepository(application, failingDecoder)
    val settingsRepository = SheerSettingsRepository(application)
    val viewModel =
      SheerViewModel(
        application = application,
        settingsRepository = settingsRepository,
        galleryRepository = repository,
        cameraController = controller,
        refreshOnInit = false,
      )
    val lifecycle = TestLifecycleOwner()
    val sh02Preset = SheerPresets.all.first { it.id == "sh_02" }

    viewModel.selectPreset(sh02Preset)
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )

    viewModel.onShutterPressed()
    // Let Dispatchers.IO / main coroutine drain cleanly
    for (attempt in 0 until 40) {
      shadowOf(Looper.getMainLooper()).idle()
      if (!viewModel.uiState.value.isCapturing && viewModel.uiState.value.statusMessage != null) {
        break
      }
      Thread.sleep(25L)
    }

    val state = viewModel.uiState.value
    assertFalse(state.isCapturing)
    assertTrue("No photo should be added to gallery on SH-02 failure", state.photos.isEmpty())
    assertFalse("Must never show Frame saved on SH-02 decode failure", state.statusMessage == "Frame saved")
    assertTrue(
      "Expected clear processing failure banner (was: ${state.statusMessage})",
      state.statusMessage?.contains("Mono 400", ignoreCase = true) == true ||
        state.statusMessage?.contains("Unable", ignoreCase = true) == true,
    )
    val leftoverCache =
      application.cacheDir.listFiles()?.filter { it.name.startsWith("sheer_") }.orEmpty()
    assertTrue(leftoverCache.isEmpty())
  }

  @Test
  fun `switching profiles updates live session without restarting camera and releases on unbind`() {
    val backend = FakeImagingBackend()
    val controller = SheerCameraController(backend, Executor { it.run() })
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
    val initialState = controller.bindState.value as CameraBindState.Bound
    assertTrue(initialState.previewEffectActive)
    assertEquals(1, backend.bindCount)

    // Switch Neutral -> Mono 400 -> Neutral: must NOT restart camera
    controller.setImagingProfile(SheerImagingProfiles.Mono400)
    controller.setImagingProfile(SheerImagingProfiles.Neutral)

    assertEquals(1, backend.bindCount)
    val session = backend.currentSession!!
    assertTrue(session.profileHistory.first().isIdentity)
    assertTrue(session.profileHistory.any { it.id == "sh_02" })
    assertTrue(session.profileHistory.last().isIdentity)

    // Unbind releases rendering session
    controller.unbind()
    assertTrue(session.released)
    assertEquals(CameraBindState.Idle, controller.bindState.value)
  }

  @Test
  fun `async GPU initialization failure falls back to normal preview once without retry loops and keeps capture`() {
    val backend = FakeImagingBackend()
    val controller = SheerCameraController(backend, Executor { it.run() })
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
    assertEquals(listOf(true), backend.usePreviewEffectHistory)
    val initialSession = backend.sessions.first()

    // Async EGL / shader error occurs after binding succeeded
    val firstSessionErrorCb = backend.effectErrorCallbacks.first()
    firstSessionErrorCb.invoke(IllegalStateException("Shader compile failed on GPU"))

    // Controller releases failed session, disables preview effect, and rebinds cleanly without effect
    assertTrue(initialSession.released)
    assertEquals(2, backend.bindCount)
    assertEquals(listOf(true, false), backend.usePreviewEffectHistory)
    assertEquals("Shader compile failed on GPU", controller.previewEffectNotice.value)

    val recoveredState = controller.bindState.value as CameraBindState.Bound
    assertFalse(
      "Recovered session must accurately report previewEffectActive=false",
      recoveredState.previewEffectActive,
    )

    // Duplicate error callback from the failed first session must NOT re-trigger rebinds
    firstSessionErrorCb.invoke(IllegalStateException("Duplicate GPU error"))
    assertEquals(2, backend.bindCount)

    // Subsequent lens switch keeps previewEffectDisabled=true instead of looping on broken GPU
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.FRONT,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    assertEquals(3, backend.bindCount)
    assertEquals(listOf(true, false, false), backend.usePreviewEffectHistory)

    // Capture still works on recovered session
    val captureFile = tempFolder.newFile("fallback_capture.jpg")
    var captureSucceeded = false
    controller.capturePhoto(
      outputOptions = ImageCapture.OutputFileOptions.Builder(captureFile).build(),
      onSuccess = { captureSucceeded = true },
      onError = {},
    )
    assertTrue(captureSucceeded)
    assertEquals(1, backend.currentSession?.takePictureCount)
  }

  @Test
  fun `stale GPU callback from older camera session does not disrupt newer session`() {
    val backend = FakeImagingBackend()
    val controller = SheerCameraController(backend, Executor { it.run() })
    val lifecycle = TestLifecycleOwner()

    // Session 1 (REAR)
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    val staleErrorCallback = backend.effectErrorCallbacks[0]

    // Switch to Session 2 (FRONT)
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.FRONT,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    val newerSession = backend.sessions[1]
    assertEquals(2, backend.bindCount)

    // Stale async error arrives late from Session 1
    staleErrorCallback.invoke(IllegalStateException("Stale session 1 GPU error"))

    assertFalse("Newer session must NOT be released by stale callback", newerSession.released)
    assertEquals("No fallback rebind should run for stale error", 2, backend.bindCount)
    assertNull("Stale callback must not overwrite notice", controller.previewEffectNotice.value)
    val activeBound = controller.bindState.value as CameraBindState.Bound
    assertTrue("Newer session previewEffectActive must stay true", activeBound.previewEffectActive)
  }

  @Test
  fun `synchronous CameraEffect bind failure recovers once without duplicate rebind`() {
    val backend = FakeImagingBackend(simulateSyncEffectFallback = true)
    val controller = SheerCameraController(backend, Executor { it.run() })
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
    assertEquals("Sync CameraEffect bind unsupported", controller.previewEffectNotice.value)
    val bound = controller.bindState.value as CameraBindState.Bound
    assertFalse(bound.previewEffectActive)
  }

  @Test
  fun `gl preview processor releases cleanly, deduplicates errors, and marks health false on failure`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val errors = mutableListOf<Throwable>()
    val processor =
      SheerGlPreviewProcessor(
        initialProfile = SheerImagingProfiles.Neutral,
        onProcessingError = { errors.add(it) },
      )
    assertTrue(processor.isActiveAndHealthy())
    processor.updateProfile(SheerImagingProfiles.Mono400)
    assertEquals("sh_02", processor.activeProfile().id)

    processor.updateProfile(SheerImagingProfiles.Neutral)
    assertTrue(processor.activeProfile().isIdentity)

    // External/async error marks processor unhealthy, releases resources, and reports only once
    processor.notifyExternalError(IllegalStateException("EGL context init failed"))
    assertFalse(processor.isActiveAndHealthy())
    assertTrue(processor.isProcessorReleased())
    assertTrue(processor.hasProcessorFailed())
    assertEquals(1, errors.size)

    processor.notifyExternalError(IllegalStateException("Duplicate failure"))
    assertEquals(1, errors.size)

    // Calling release afterward is idempotent and safe
    processor.release()
    assertTrue(context.packageName.isNotBlank())
  }

  @Test
  fun `bitmap effect processor preserves identity profile without modifying pixels`() {
    val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    bitmap.setPixel(3, 3, Color.rgb(210, 90, 40))

    val same = SheerBitmapEffectProcessor.applyInPlace(bitmap, SheerImagingProfiles.Neutral)
    assertEquals(Color.rgb(210, 90, 40), same.getPixel(3, 3))

    val processed = SheerBitmapEffectProcessor.applyInPlace(bitmap, SheerImagingProfiles.Mono400)
    val pixel = processed.getPixel(3, 3)
    assertEquals(Color.red(pixel), Color.green(pixel))
    assertEquals(Color.green(pixel), Color.blue(pixel))
    bitmap.recycle()
  }
}
