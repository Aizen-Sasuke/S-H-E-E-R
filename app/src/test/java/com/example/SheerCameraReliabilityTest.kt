package com.example

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.util.Range
import android.view.Surface
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.example.camera.CameraBackend
import com.example.camera.CameraBindConfig
import com.example.camera.CameraBindState
import com.example.camera.CameraProviderHandle
import com.example.camera.CameraSessionHandle
import com.example.camera.SheerCameraController
import com.example.camera.SheerImageProcessor
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerImagingProfiles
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
class SheerCameraReliabilityTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private class FakeLifecycleOwner(
    initialState: Lifecycle.State = Lifecycle.State.RESUMED,
  ) : LifecycleOwner {
    val registry = LifecycleRegistry(this).apply { currentState = initialState }
    override val lifecycle: Lifecycle
      get() = registry
  }

  private class FakeSessionHandle(
    override val minZoom: Float = 1.0f,
    override val maxZoom: Float = 5.0f,
    override val hasFlash: Boolean = true,
    override val exposureRange: Range<Int> = Range(-4, 4),
    override val exposureStepEv: Float = 0.5f,
    override val previewEffectActive: Boolean = true,
  ) : CameraSessionHandle {
    var lastFlashMode: FlashMode? = null
    var lastRotation: Int? = null
    var lastZoom: Float? = null
    var lastExposureEv: Float? = null
    var lastImagingProfile: ImagingProfileSpec? = null
    var releasedCount = 0
    var takePictureCount = 0

    override fun setFlashMode(flashMode: FlashMode) {
      lastFlashMode = flashMode
    }

    override fun setTargetRotation(rotation: Int) {
      lastRotation = rotation
    }

    override fun applyZoom(zoomRatio: Float) {
      lastZoom = zoomRatio
    }

    override fun applyExposureEv(targetEv: Float) {
      lastExposureEv = targetEv
    }

    override fun setImagingProfile(profile: ImagingProfileSpec) {
      lastImagingProfile = profile
    }

    override fun release() {
      releasedCount++
    }

    override fun takePicture(
      outputOptions: ImageCapture.OutputFileOptions,
      onSuccess: (Uri?) -> Unit,
      onError: (String) -> Unit,
    ) {
      takePictureCount++
      onSuccess(Uri.parse("file:///tmp/fake_capture.jpg"))
    }
  }

  private class FakeProviderHandle(
    var availableLenses: Set<CameraLensFacing> = setOf(CameraLensFacing.REAR, CameraLensFacing.FRONT),
  ) : CameraProviderHandle {
    val boundConfigs = mutableListOf<CameraBindConfig>()
    val sessions = mutableListOf<FakeSessionHandle>()
    var unbindAllCount = 0

    override fun hasCamera(lensFacing: CameraLensFacing): Boolean = lensFacing in availableLenses

    override fun unbindAll() {
      unbindAllCount++
    }

    override fun bind(
      lifecycleOwner: LifecycleOwner,
      surfaceProvider: Preview.SurfaceProvider?,
      config: CameraBindConfig,
      flashMode: FlashMode,
      imagingProfile: ImagingProfileSpec,
      usePreviewEffect: Boolean,
      onPreviewEffectError: (Throwable) -> Unit,
    ): CameraSessionHandle {
      boundConfigs.add(config)
      val session = FakeSessionHandle(previewEffectActive = usePreviewEffect)
      session.setFlashMode(flashMode)
      session.setImagingProfile(imagingProfile)
      sessions.add(session)
      return session
    }
  }

  private class FakeCameraBackend : CameraBackend {
    private data class PendingRequest(
      val onSuccess: (CameraProviderHandle) -> Unit,
      val onError: (Throwable) -> Unit,
    )

    private val pending = mutableListOf<PendingRequest>()

    val pendingCount: Int
      get() = pending.size

    override fun requestProvider(
      onSuccess: (CameraProviderHandle) -> Unit,
      onError: (Throwable) -> Unit,
    ) {
      pending.add(PendingRequest(onSuccess, onError))
    }

    fun completeRequestAt(index: Int, provider: CameraProviderHandle) {
      pending[index].onSuccess(provider)
    }

    fun failRequestAt(index: Int, error: Throwable) {
      pending[index].onError(error)
    }
  }

  private fun createSampleJpeg(
    name: String,
    rawWidth: Int,
    rawHeight: Int,
    exifOrientation: Int = ExifInterface.ORIENTATION_NORMAL,
  ): File {
    val file = tempFolder.newFile(name)
    val bitmap = Bitmap.createBitmap(rawWidth, rawHeight, Bitmap.Config.ARGB_8888)
    FileOutputStream(file).use { out ->
      bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
    }
    bitmap.recycle()
    if (exifOrientation != ExifInterface.ORIENTATION_NORMAL) {
      val exif = ExifInterface(file.absolutePath)
      exif.setAttribute(ExifInterface.TAG_ORIENTATION, exifOrientation.toString())
      exif.saveAttributes()
    }
    return file
  }

  @Test
  fun `aspect ratio crop math handles 4_3, 1_1, and 16_9 consistently`() {
    val rect43 = SheerImageProcessor.computeCenterCropRect(3000, 4000, AspectRatioOption.RATIO_4_3.targetRatioForOrientation(false))
    assertFalse(rect43.needsCrop)
    assertEquals(3000, rect43.width)
    assertEquals(4000, rect43.height)

    val rect11 = SheerImageProcessor.computeCenterCropRect(3000, 4000, AspectRatioOption.RATIO_1_1.targetRatioForOrientation(false))
    assertTrue(rect11.needsCrop)
    assertEquals(3000, rect11.width)
    assertEquals(3000, rect11.height)
    assertEquals(0, rect11.left)
    assertEquals(500, rect11.top)

    val rect169Portrait = SheerImageProcessor.computeCenterCropRect(3000, 4000, AspectRatioOption.RATIO_16_9.targetRatioForOrientation(false))
    assertTrue(rect169Portrait.needsCrop)
    assertEquals(2250, rect169Portrait.width)
    assertEquals(4000, rect169Portrait.height)
    assertEquals(375, rect169Portrait.left)
    assertEquals(0, rect169Portrait.top)

    val rect169Landscape = SheerImageProcessor.computeCenterCropRect(4000, 3000, AspectRatioOption.RATIO_16_9.targetRatioForOrientation(true))
    assertTrue(rect169Landscape.needsCrop)
    assertEquals(4000, rect169Landscape.width)
    assertEquals(2250, rect169Landscape.height)
    assertEquals(0, rect169Landscape.left)
    assertEquals(375, rect169Landscape.top)
  }

  @Test
  fun `processCapturedJpeg crops EXIF rotated 4_3 photo to 1_1 and 16_9 with upright dimensions`() {
    val source = createSampleJpeg("src_rot90.jpg", 800, 600, ExifInterface.ORIENTATION_ROTATE_90)

    val outSquare = tempFolder.newFile("out_square.jpg")
    val squareResult = SheerImageProcessor.processCapturedJpeg(source, outSquare, AspectRatioOption.RATIO_1_1)
    assertTrue(squareResult.wasCropped)
    assertEquals(600, squareResult.orientedWidth)
    assertEquals(600, squareResult.orientedHeight)
    val squareBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(squareResult.outputFile.absolutePath, squareBounds)
    assertEquals(600, squareBounds.outWidth)
    assertEquals(600, squareBounds.outHeight)
    assertEquals(
      ExifInterface.ORIENTATION_NORMAL,
      ExifInterface(squareResult.outputFile.absolutePath)
        .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED),
    )

    val outWide = tempFolder.newFile("out_169.jpg")
    val wideResult = SheerImageProcessor.processCapturedJpeg(source, outWide, AspectRatioOption.RATIO_16_9)
    assertTrue(wideResult.wasCropped)
    assertEquals(450, wideResult.orientedWidth)
    assertEquals(800, wideResult.orientedHeight)

    val outFourThree = tempFolder.newFile("out_43.jpg")
    val untouched = SheerImageProcessor.processCapturedJpeg(source, outFourThree, AspectRatioOption.RATIO_4_3)
    assertFalse(untouched.wasCropped)
    assertEquals(source, untouched.outputFile)
    assertEquals(600, untouched.orientedWidth)
    assertEquals(800, untouched.orientedHeight)
  }

  @Test
  fun `out-of-order async initialization discards stale request after rapid switch`() {
    val backend = FakeCameraBackend()
    val provider = FakeProviderHandle()
    val controller = SheerCameraController(backend)
    val lifecycle = FakeLifecycleOwner()

    // Request 0: REAR 4:3
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    // Request 1: FRONT 1:1 (rapid switch before request 0 completes)
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.FRONT,
      aspectRatio = AspectRatioOption.RATIO_1_1,
      flashMode = FlashMode.ON,
      zoomRatio = 1.5f,
      exposureEv = 0.5f,
    )
    // Request 2: REAR 16:9 (another rapid change)
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_16_9,
      flashMode = FlashMode.AUTO,
      zoomRatio = 2.0f,
      exposureEv = -0.5f,
    )

    assertEquals(3, backend.pendingCount)
    assertTrue(controller.bindState.value is CameraBindState.Binding)

    // Latest request (2) completes first
    backend.completeRequestAt(2, provider)
    assertEquals(1, provider.boundConfigs.size)
    assertEquals(CameraLensFacing.REAR, provider.boundConfigs.single().lensFacing)
    assertEquals(AspectRatioOption.RATIO_16_9, provider.boundConfigs.single().aspectRatio)
    assertTrue(controller.bindState.value is CameraBindState.Bound)

    // Stale requests (0 and 1) complete late -> MUST NOT rebind or overwrite state
    backend.completeRequestAt(0, provider)
    backend.failRequestAt(1, IllegalStateException("stale failure"))

    assertEquals(1, provider.boundConfigs.size)
    assertTrue(controller.bindState.value is CameraBindState.Bound)
    assertEquals(FlashMode.AUTO, provider.sessions.single().lastFlashMode)
    assertEquals(2.0f, provider.sessions.single().lastZoom)
    assertEquals(-0.5f, provider.sessions.single().lastExposureEv)
  }

  @Test
  fun `unbind and lifecycle destruction during pending initialization prevent late binding`() {
    val backend = FakeCameraBackend()
    val provider = FakeProviderHandle()
    val controller = SheerCameraController(backend)
    val lifecycle = FakeLifecycleOwner()

    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    assertTrue(controller.bindState.value is CameraBindState.Binding)

    // User navigates away before provider resolves
    controller.unbind()
    assertEquals(CameraBindState.Idle, controller.bindState.value)

    // Provider future completes afterward -> must be ignored
    backend.completeRequestAt(0, provider)
    assertEquals(0, provider.boundConfigs.size)
    assertEquals(CameraBindState.Idle, controller.bindState.value)

    // Bind again, complete, then destroy lifecycle -> resources released
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    backend.completeRequestAt(1, provider)
    assertTrue(controller.bindState.value is CameraBindState.Bound)

    lifecycle.registry.currentState = Lifecycle.State.DESTROYED
    assertEquals(CameraBindState.Idle, controller.bindState.value)
    assertTrue(provider.unbindAllCount >= 2)
  }

  @Test
  fun `direct control updates do not restart camera and duplicate bind config is skipped`() {
    val backend = FakeCameraBackend()
    val provider = FakeProviderHandle()
    val controller = SheerCameraController(backend)
    val lifecycle = FakeLifecycleOwner()

    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    backend.completeRequestAt(0, provider)
    assertEquals(1, provider.boundConfigs.size)

    // Re-calling with identical camera/aspect/rotation config should not rebind
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.ON,
      zoomRatio = 2.0f,
      exposureEv = 0.0f,
    )
    assertEquals(1, backend.pendingCount)
    assertEquals(1, provider.boundConfigs.size)

    // Direct updates mutate session directly
    controller.setFlashMode(FlashMode.ON)
    controller.applyZoom(2.5f)
    controller.applyExposureEv(1.0f)
    controller.updateTargetRotation(Surface.ROTATION_90)

    val session = provider.sessions.single()
    assertEquals(FlashMode.ON, session.lastFlashMode)
    assertEquals(2.5f, session.lastZoom)
    assertEquals(1.0f, session.lastExposureEv)
    assertEquals(Surface.ROTATION_90, session.lastRotation)
    assertEquals(1, provider.boundConfigs.size)
  }

  @Test
  fun `capture is rejected safely when camera is idle, binding, unavailable, or unbound`() {
    val backend = FakeCameraBackend()
    val provider = FakeProviderHandle(availableLenses = emptySet())
    val controller = SheerCameraController(backend)
    val lifecycle = FakeLifecycleOwner()
    val outputFile = tempFolder.newFile("capture_attempt.jpg")
    val options = ImageCapture.OutputFileOptions.Builder(outputFile).build()

    val errors = mutableListOf<String>()

    // 1. Idle
    controller.capturePhoto(options, onSuccess = {}, onError = { errors.add(it) })
    assertEquals(1, errors.size)

    // 2. Binding
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    controller.capturePhoto(options, onSuccess = {}, onError = { errors.add(it) })
    assertEquals(2, errors.size)

    // 3. Unavailable (no camera hardware)
    backend.completeRequestAt(0, provider)
    assertTrue(controller.bindState.value is CameraBindState.Unavailable)
    controller.capturePhoto(options, onSuccess = {}, onError = { errors.add(it) })
    assertEquals(3, errors.size)

    // 4. Bound -> capture succeeds -> unbind -> capture rejected
    provider.availableLenses = setOf(CameraLensFacing.REAR)
    controller.bindToLifecycle(
      lifecycleOwner = lifecycle,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1.0f,
      exposureEv = 0.0f,
    )
    backend.completeRequestAt(1, provider)
    var successCount = 0
    controller.capturePhoto(options, onSuccess = { successCount++ }, onError = { errors.add(it) })
    assertEquals(1, successCount)
    assertEquals(1, provider.sessions.single().takePictureCount)

    controller.unbind()
    controller.capturePhoto(options, onSuccess = { successCount++ }, onError = { errors.add(it) })
    assertEquals(1, successCount)
    assertEquals(4, errors.size)
  }
}
