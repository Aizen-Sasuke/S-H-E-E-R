package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Range
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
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
import com.example.camera.SheerImageProcessor
import com.example.data.BackupStorageOps
import com.example.data.OriginalBackupException
import com.example.data.SavedPhotoRollbackOps
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.feedback.DeviceShutterPolicy
import com.example.feedback.SheerHapticCue
import com.example.feedback.SheerShutterSoundPlayer
import com.example.feedback.ShutterSoundBackend
import com.example.feedback.ShutterSoundProfile
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerImagingProfiles
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.PhotoSavingMode
import com.example.model.SheerPhoto
import com.example.model.SheerPresets
import com.example.viewmodel.SheerViewModel
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SheerSaveBothIntegrityTest {

  private val mainDispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(mainDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createValidJpeg(target: File, color: Int = Color.rgb(110, 140, 170)) {
    val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
    bmp.eraseColor(color)
    FileOutputStream(target).use { out ->
      assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 92, out))
    }
    bmp.recycle()
  }

  private fun cleanDirs(context: Application): Pair<File, File> {
    val originals = File(context.filesDir, "sheer_originals").apply { deleteRecursively(); mkdirs() }
    val photos = File(context.filesDir, "sheer_photos").apply { deleteRecursively(); mkdirs() }
    context.cacheDir.listFiles()?.filter { it.name.startsWith("sheer_") }?.forEach { it.deleteRecursively() }
    return originals to photos
  }

  private fun defaultBackupOps() =
    object : BackupStorageOps {
      override fun stageBackup(source: File, stagedDest: File) {
        source.copyTo(stagedDest, overwrite = true)
      }

      override fun promoteBackup(staged: File, destination: File, expectedDir: File) {
        val dest = destination.canonicalFile
        require(dest.parentFile == expectedDir.canonicalFile)
        if (!staged.renameTo(dest)) {
          staged.copyTo(dest, overwrite = false)
          staged.delete()
        }
      }
    }

  private class FakeCameraBackend(
    private val captureWriter: (ImageCapture.OutputFileOptions) -> Unit,
  ) : CameraBackend {
    private val session =
      object : CameraSessionHandle {
        override val minZoom: Float = 1f
        override val maxZoom: Float = 4f
        override val hasFlash: Boolean = true
        override val exposureRange: Range<Int> = Range(-2, 2)
        override val exposureStepEv: Float = 0.5f
        override val previewEffectActive: Boolean = false
        override fun setFlashMode(flashMode: FlashMode) {}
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
          captureWriter(outputOptions)
          onSuccess(null)
        }
      }

    override fun requestProvider(
      onSuccess: (CameraProviderHandle) -> Unit,
      onError: (Throwable) -> Unit,
    ) {
      onSuccess(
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
        },
      )
    }
  }

  private fun fakeLifecycleOwner(): LifecycleOwner =
    object : LifecycleOwner {
      override val lifecycle: Lifecycle =
        LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    }

  private fun noOpSoundPlayer(): SheerShutterSoundPlayer =
    SheerShutterSoundPlayer(
      backend =
        object : ShutterSoundBackend {
          override fun preload(profiles: Iterable<ShutterSoundProfile>) {}
          override fun playCustom(profile: ShutterSoundProfile): Boolean = true
          override fun playSystemMandatory(): Boolean = true
          override fun stopAll() {}
          override fun release() {}
        },
      policy =
        object : DeviceShutterPolicy {
          override val isSystemShutterSoundMandatory: Boolean = false
          override val isRingerNormal: Boolean = true
        },
    )

  // -------------------------------------------------------------------------
  // 1. Staging failure fails clearly, cleans temps, keeps existing data
  // -------------------------------------------------------------------------

  @Test
  fun saveBothStagingFailureCleansTempsThrowsAndPreservesPreviousCapture() = runTest {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val (originalsDir, photosDir) = cleanDirs(context)

    // Save one valid baseline capture first.
    val normalRepo = SheerGalleryRepository(context)
    val firstTemp = normalRepo.createTempCaptureFile()
    createValidJpeg(firstTemp, Color.rgb(200, 120, 60))
    val firstPhoto =
      normalRepo.finalizeCapturedPhoto(
        tempCaptureFile = firstTemp,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )
    val firstBackupFile = normalRepo.originalCaptureFileFor(firstPhoto.displayName)
    assertTrue(firstBackupFile.isFile)
    val firstBackupBytes = firstBackupFile.readBytes()

    val failingStageOps =
      object : BackupStorageOps {
        override fun stageBackup(source: File, stagedDest: File) {
          stagedDest.writeBytes(byteArrayOf(0x01, 0x02)) // partial staged file
          throw IOException("Simulated disk full during staging")
        }

        override fun promoteBackup(staged: File, destination: File, expectedDir: File) {
          throw AssertionError("promoteBackup must never run after staging failure")
        }
      }

    val failingRepo = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder, failingStageOps)
    val secondTemp = failingRepo.createTempCaptureFile()
    createValidJpeg(secondTemp, Color.rgb(50, 90, 210))

    val failure =
      runCatching {
        failingRepo.finalizeCapturedPhoto(
          tempCaptureFile = secondTemp,
          presetCode = "SH-02",
          presetName = "Mono 400",
          targetAspectRatio = AspectRatioOption.RATIO_4_3,
          imagingProfile = SheerImagingProfiles.Mono400,
          photoSavingMode = PhotoSavingMode.SAVE_BOTH,
        )
      }.exceptionOrNull()

    assertTrue("Expected OriginalBackupException, got $failure", failure is OriginalBackupException)
    assertFalse("Temp capture file must be deleted", secondTemp.exists())
    assertTrue(
      "No sheer_ cache files may remain",
      context.cacheDir.listFiles()?.filter { it.name.startsWith("sheer_") }.orEmpty().isEmpty(),
    )
    assertTrue(
      "No staged .tmp files may remain in originalsDir",
      originalsDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty().isEmpty(),
    )
    assertEquals("Only baseline photo should remain", 1, photosDir.listFiles()?.count { it.isFile })
    assertEquals("Only baseline backup should remain", 1, originalsDir.listFiles()?.count { it.isFile })
    assertTrue("Baseline backup must stay untouched", firstBackupFile.readBytes().contentEquals(firstBackupBytes))
  }

  // -------------------------------------------------------------------------
  // 2. Promotion failure rolls back ONLY the new photo & cleans partial dest
  // -------------------------------------------------------------------------

  @Test
  fun saveBothPromotionFailureRollsBackNewPhotoAndProtectsPreviousCapture() = runTest {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val (originalsDir, photosDir) = cleanDirs(context)

    val normalRepo = SheerGalleryRepository(context)
    val firstTemp = normalRepo.createTempCaptureFile()
    createValidJpeg(firstTemp, Color.rgb(190, 140, 80))
    val firstPhoto =
      normalRepo.finalizeCapturedPhoto(
        tempCaptureFile = firstTemp,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )
    val firstBackup = normalRepo.originalCaptureFileFor(firstPhoto.displayName)
    val firstBackupBytes = firstBackup.readBytes()

    val failingPromoteOps =
      object : BackupStorageOps {
        override fun stageBackup(source: File, stagedDest: File) {
          source.copyTo(stagedDest, overwrite = true)
        }

        override fun promoteBackup(staged: File, destination: File, expectedDir: File) {
          // Simulate a partial file written before failing.
          destination.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
          throw IOException("Simulated I/O error during backup promotion")
        }
      }

    val failingRepo = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder, failingPromoteOps)
    val secondTemp = failingRepo.createTempCaptureFile()
    createValidJpeg(secondTemp, Color.rgb(40, 180, 120))

    val failure =
      runCatching {
        failingRepo.finalizeCapturedPhoto(
          tempCaptureFile = secondTemp,
          presetCode = "SH-02",
          presetName = "Mono 400",
          targetAspectRatio = AspectRatioOption.RATIO_4_3,
          imagingProfile = SheerImagingProfiles.Mono400,
          photoSavingMode = PhotoSavingMode.SAVE_BOTH,
        )
      }.exceptionOrNull()

    assertTrue("Expected OriginalBackupException, got $failure", failure is OriginalBackupException)
    assertTrue("Message should indicate rollback", failure!!.message!!.contains("rolled back", ignoreCase = true))
    assertFalse(secondTemp.exists())
    assertEquals("New photo must be rolled back leaving only baseline", 1, photosDir.listFiles()?.count { it.isFile })
    assertEquals("Partial destination backup must be cleaned up leaving only baseline", 1, originalsDir.listFiles()?.count { it.isFile })
    assertTrue("No staged .tmp files may remain", originalsDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty().isEmpty())
    assertTrue("Baseline backup must stay intact", firstBackup.readBytes().contentEquals(firstBackupBytes))
  }

  // -------------------------------------------------------------------------
  // 3. Rollback failure surfaces clear error and never touches unrelated backups
  // -------------------------------------------------------------------------

  @Test
  fun saveBothRollbackFailureStillFailsClearlyAndProtectsExistingBackup() = runTest {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val (originalsDir, _) = cleanDirs(context)

    val normalRepo = SheerGalleryRepository(context)
    val existingTemp = normalRepo.createTempCaptureFile()
    createValidJpeg(existingTemp, Color.rgb(120, 80, 190))
    val existingPhoto =
      normalRepo.finalizeCapturedPhoto(
        tempCaptureFile = existingTemp,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )
    val existingBackup = normalRepo.originalCaptureFileFor(existingPhoto.displayName)
    val existingBackupBytes = existingBackup.readBytes()

    var rollbackAttempts = 0
    val repoWithFailingRollback =
      SheerGalleryRepository(
        context = context,
        imageDecoder = SheerImageProcessor.SystemJpegImageDecoder,
        backupOps =
          object : BackupStorageOps {
            override fun stageBackup(source: File, stagedDest: File) {
              source.copyTo(stagedDest, overwrite = true)
            }

            override fun promoteBackup(staged: File, destination: File, expectedDir: File) {
              throw IOException("Simulated promote failure")
            }
          },
        rollbackOps =
          object : SavedPhotoRollbackOps {
            override fun rollbackPhoto(photo: SheerPhoto): Boolean {
              rollbackAttempts++
              return false
            }
          },
      )

    val newTemp = repoWithFailingRollback.createTempCaptureFile()
    createValidJpeg(newTemp, Color.rgb(70, 200, 90))

    val failure =
      runCatching {
        repoWithFailingRollback.finalizeCapturedPhoto(
          tempCaptureFile = newTemp,
          presetCode = "SH-02",
          presetName = "Mono 400",
          targetAspectRatio = AspectRatioOption.RATIO_4_3,
          imagingProfile = SheerImagingProfiles.Mono400,
          photoSavingMode = PhotoSavingMode.SAVE_BOTH,
        )
      }.exceptionOrNull()

    assertEquals(1, rollbackAttempts)
    assertTrue("Expected OriginalBackupException, got $failure", failure is OriginalBackupException)
    assertTrue(
      "Message should honestly warn automatic removal failed",
      failure!!.message!!.contains("could not be removed automatically", ignoreCase = true),
    )
    assertTrue("No staged .tmp files may remain", originalsDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty().isEmpty())
    assertTrue("Existing backup must remain intact", existingBackup.readBytes().contentEquals(existingBackupBytes))
  }

  // -------------------------------------------------------------------------
  // 4. Cancellation during promotion rolls back ONCE and rethrows cancellation
  // -------------------------------------------------------------------------

  @Test
  fun saveBothCancellationDuringPromotionRollsBackOnceAndRethrows() = runTest {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val (originalsDir, photosDir) = cleanDirs(context)

    var rollbackCount = 0
    val repo =
      SheerGalleryRepository(
        context = context,
        imageDecoder = SheerImageProcessor.SystemJpegImageDecoder,
        backupOps =
          object : BackupStorageOps {
            override fun stageBackup(source: File, stagedDest: File) {
              source.copyTo(stagedDest, overwrite = true)
            }

            override fun promoteBackup(staged: File, destination: File, expectedDir: File) {
              throw CancellationException("Simulated coroutine cancel during promotion")
            }
          },
        rollbackOps =
          object : SavedPhotoRollbackOps {
            override fun rollbackPhoto(photo: SheerPhoto): Boolean {
              rollbackCount++
              return File(photo.uri.path!!).delete()
            }
          },
      )

    val temp = repo.createTempCaptureFile()
    createValidJpeg(temp)
    var caughtCancel = false
    try {
      repo.finalizeCapturedPhoto(
        tempCaptureFile = temp,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )
    } catch (_: CancellationException) {
      caughtCancel = true
    }

    assertTrue("CancellationException must be rethrown", caughtCancel)
    assertEquals("Rollback must run exactly once", 1, rollbackCount)
    assertEquals("Cancelled photo must be rolled back", 0, photosDir.listFiles()?.count { it.isFile })
    assertEquals("No backup or .tmp file may remain", 0, originalsDir.listFiles().orEmpty().size)
    assertFalse(temp.exists())
  }

  // -------------------------------------------------------------------------
  // 5. FILTERED_ONLY never invokes backup ops and succeeds even when they throw
  // -------------------------------------------------------------------------

  @Test
  fun filteredOnlyIgnoresBackupStorageFailuresAndSucceeds() = runTest {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val (originalsDir, photosDir) = cleanDirs(context)

    var backupOpsCalled = false
    val repo =
      SheerGalleryRepository(
        context = context,
        imageDecoder = SheerImageProcessor.SystemJpegImageDecoder,
        backupOps =
          object : BackupStorageOps {
            override fun stageBackup(source: File, stagedDest: File) {
              backupOpsCalled = true
              throw IOException("Backup storage unavailable")
            }

            override fun promoteBackup(staged: File, destination: File, expectedDir: File) {
              backupOpsCalled = true
              throw IOException("Backup storage unavailable")
            }
          },
      )

    val temp = repo.createTempCaptureFile()
    createValidJpeg(temp)
    val saved =
      repo.finalizeCapturedPhoto(
        tempCaptureFile = temp,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.FILTERED_ONLY,
      )

    assertFalse("FILTERED_ONLY must never invoke backup operations", backupOpsCalled)
    assertTrue(File(saved.uri.path!!).isFile)
    assertEquals(1, photosDir.listFiles()?.count { it.isFile })
    assertEquals(0, originalsDir.listFiles().orEmpty().size)
    assertFalse(repo.loadPhotoCaptureInfo(saved).hasOriginalBackup)
  }

  // -------------------------------------------------------------------------
  // 6. Successful SAVE_BOTH keeps both unique captures & matching backups
  // -------------------------------------------------------------------------

  @Test
  fun successfulSaveBothPreservesUniqueBackupsAcrossRapidCaptures() = runTest {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val (originalsDir, photosDir) = cleanDirs(context)
    val repo = SheerGalleryRepository(context, SheerImageProcessor.SystemJpegImageDecoder, defaultBackupOps())

    val t1 = repo.createTempCaptureFile()
    createValidJpeg(t1, Color.rgb(220, 60, 60))
    val p1 =
      repo.finalizeCapturedPhoto(
        tempCaptureFile = t1,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )

    val t2 = repo.createTempCaptureFile()
    createValidJpeg(t2, Color.rgb(60, 60, 220))
    val p2 =
      repo.finalizeCapturedPhoto(
        tempCaptureFile = t2,
        presetCode = "SH-02",
        presetName = "Mono 400",
        targetAspectRatio = AspectRatioOption.RATIO_4_3,
        imagingProfile = SheerImagingProfiles.Mono400,
        photoSavingMode = PhotoSavingMode.SAVE_BOTH,
      )

    assertNotEquals(p1.displayName, p2.displayName)
    assertEquals(2, photosDir.listFiles()?.count { it.isFile })
    assertEquals(2, originalsDir.listFiles()?.count { it.isFile })
    assertTrue(repo.loadPhotoCaptureInfo(p1).hasOriginalBackup)
    assertTrue(repo.loadPhotoCaptureInfo(p2).hasOriginalBackup)
  }

  // -------------------------------------------------------------------------
  // 7. ViewModel UI never reports success when SAVE_BOTH backup fails
  // -------------------------------------------------------------------------

  @Test
  fun viewModelReportsFailureAndDoesNotDowngradeModeWhenSaveBothBackupFails() = runTest {
    val application = ApplicationProvider.getApplicationContext<Application>()
    cleanDirs(application)
    val dsDir = File.createTempFile("sheer_vm_p71_", "").apply { delete(); mkdirs() }
    val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    try {
      val dataStore = PreferenceDataStoreFactory.create(scope = dsScope) { File(dsDir, "prefs.preferences_pb") }
      val settingsRepo = SheerSettingsRepository(dataStore)
      val failingGalleryRepo =
        SheerGalleryRepository(
          context = application,
          imageDecoder = SheerImageProcessor.SystemJpegImageDecoder,
          backupOps =
            object : BackupStorageOps {
              override fun stageBackup(source: File, stagedDest: File) {
                throw IOException("Simulated backup write failure")
              }

              override fun promoteBackup(staged: File, destination: File, expectedDir: File) {
                throw IOException("Should not run")
              }
            },
        )
      val cameraController =
        SheerCameraController(
          backend =
            FakeCameraBackend { options ->
              val field = ImageCapture.OutputFileOptions::class.java.getDeclaredField("mFile")
              field.isAccessible = true
              val outFile = field.get(options) as File
              createValidJpeg(outFile, Color.rgb(180, 120, 80))
            },
        )
      val vm =
        SheerViewModel(
          application = application,
          settingsRepository = settingsRepo,
          galleryRepository = failingGalleryRepo,
          cameraController = cameraController,
          shutterSoundPlayer = noOpSoundPlayer(),
        )

      val cues = mutableListOf<SheerHapticCue>()
      val hapticJob = launch { vm.hapticEvents.collect { cues.add(it) } }

      // Wait for initial settings load, explicitly set Mono 400 (no LUT needed) and SAVE_BOTH
      vm.selectPreset(SheerPresets.findById(SheerImagingProfiles.ID_MONO_400))
      vm.updatePhotoSavingMode(PhotoSavingMode.SAVE_BOTH)
      vm.onCameraPermissionResult(true)
      cameraController.bindToLifecycle(
        lifecycleOwner = fakeLifecycleOwner(),
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_4_3,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
      advanceUntilIdle()

      vm.onShutterPressed()
      advanceUntilIdle()
      // Wait briefly for Dispatchers.IO inside finalizeCapturedPhoto to complete
      val finalState =
        withContext(Dispatchers.IO) {
          withTimeout(5_000L) {
            vm.uiState.first { !it.isCapturing && it.statusMessage != null }
          }
        }
      advanceUntilIdle()
      hapticJob.cancel()

      assertTrue("UI must flag capture error on SAVE_BOTH backup failure", finalState.isStatusError)
      assertNotEquals("Frame saved", finalState.statusMessage)
      assertTrue(
        "Error message should mention original backup",
        finalState.statusMessage?.contains("original backup", ignoreCase = true) == true,
      )
      assertTrue("Failed capture must not be added to UI photos list", finalState.photos.isEmpty())
      assertTrue("Failure haptic cue should be emitted", SheerHapticCue.CAPTURE_FAILURE in cues)
      assertFalse("Success haptic cue must NOT be emitted", SheerHapticCue.CAPTURE_SUCCESS in cues)

      val persistedSettings =
        withContext(Dispatchers.IO) { withTimeout(3_000L) { settingsRepo.settingsFlow.first() } }
      assertEquals(
        "Saving mode must NOT be silently downgraded on failure",
        PhotoSavingMode.SAVE_BOTH,
        persistedSettings.photoSavingMode,
      )
    } finally {
      dsScope.cancel()
      dsDir.deleteRecursively()
    }
  }
}
