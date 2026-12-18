package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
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
import com.example.camera.SheerImageProcessor
import com.example.data.SheerGalleryRepository
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.MonochromeResponse
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerGlPreviewProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerToneMath
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
  ) : CameraSessionHandle {
    val profileHistory = mutableListOf<ImagingProfileSpec>()
    var released = false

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
    ) {}
  }

  private class FakeImagingBackend : CameraBackend {
    var bindCount = 0
    var currentSession: FakeImagingSession? = null
    var lastEffectErrorCallback: ((Throwable) -> Unit)? = null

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
            onPreviewEffectError: (Throwable) -> Unit,
          ): CameraSessionHandle {
            bindCount++
            lastEffectErrorCallback = onPreviewEffectError
            return FakeImagingSession().also {
              it.setImagingProfile(imagingProfile)
              currentSession = it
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
  fun `only sh_02 is active imaging profile while others stay identity`() {
    val mono = SheerImagingProfiles.forPresetId("sh_02")
    assertFalse(mono.isIdentity)
    assertTrue(mono.isProcessingEnabled)
    assertEquals("sh_02", mono.id)

    listOf("sh_01", "sh_03", "sh_04", "sh_05").forEach { id ->
      val spec = SheerImagingProfiles.forPresetId(id)
      assertTrue("Expected $id to remain unprocessed identity", spec.isIdentity)
    }
  }

  @Test
  fun `monochrome tone math renders true grayscale with highlight retention and shadow protection`() {
    val mono = SheerImagingProfiles.Mono400

    // Skin-like warm tone vs cool blue produces true monochrome (R == G == B) and skin renders lighter
    val (sr, sg, sb) = SheerToneMath.processRgbNormalized(0.76f, 0.56f, 0.44f, 12, 18, mono)
    val (br, bg, bb) = SheerToneMath.processRgbNormalized(0.20f, 0.30f, 0.85f, 12, 18, mono)
    assertEquals(sr, sg, 0.0001f)
    assertEquals(sg, sb, 0.0001f)
    assertEquals(br, bg, 0.0001f)
    assertEquals(bg, bb, 0.0001f)
    assertTrue(sr > br)

    // Highlight shoulder preserves separation between high luminance inputs without early hard-clipping
    val highMid = SheerToneMath.applyToneCurve(0.84f, mono.contrast, mono.shadowLift, mono.highlightRollOff)
    val nearWhite = SheerToneMath.applyToneCurve(0.98f, mono.contrast, mono.shadowLift, mono.highlightRollOff)
    assertTrue(nearWhite > highMid)
    assertTrue(highMid < 0.96f)

    // Deep shadow remains rich dark without crushing 0.08 into pure 0.0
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

    // Processed with SH-02 Mono 400 + 1:1 crop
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
  fun `switching profiles updates live session without restarting camera and releases on unbind`() {
    val backend = FakeImagingBackend()
    val controller = SheerCameraController(backend)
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
    assertTrue(controller.bindState.value is CameraBindState.Bound)
    assertEquals(1, backend.bindCount)

    // Switch Neutral -> Mono 400 -> Neutral: must NOT restart camera
    controller.setImagingProfile(SheerImagingProfiles.Mono400)
    controller.setImagingProfile(SheerImagingProfiles.Neutral)

    assertEquals(1, backend.bindCount)
    val session = backend.currentSession!!
    assertTrue(session.profileHistory.first().isIdentity)
    assertTrue(session.profileHistory.any { it.id == "sh_02" })
    assertTrue(session.profileHistory.last().isIdentity)

    // Effect error surfaces gracefully without unbinding or crashing camera
    backend.lastEffectErrorCallback?.invoke(IllegalStateException("Mock GPU effect error"))
    assertEquals("Mock GPU effect error", controller.previewEffectNotice.value)
    assertTrue(controller.bindState.value is CameraBindState.Bound)

    // Unbind releases rendering session
    controller.unbind()
    assertTrue(session.released)
    assertEquals(CameraBindState.Idle, controller.bindState.value)
  }

  @Test
  fun `gl preview processor releases cleanly and preserves profile updates safely`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val errors = mutableListOf<Throwable>()
    val processor =
      SheerGlPreviewProcessor(
        initialProfile = SheerImagingProfiles.Neutral,
        onProcessingError = { errors.add(it) },
      )
    processor.updateProfile(SheerImagingProfiles.Mono400)
    assertEquals("sh_02", processor.activeProfile().id)

    processor.updateProfile(SheerImagingProfiles.Neutral)
    assertTrue(processor.activeProfile().isIdentity)

    processor.release()
    // Calling release twice is idempotent and safe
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
