package com.example

import android.content.Context
import android.graphics.BitmapFactory
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.SheerSettingsRepository
import com.example.imaging.SheerImagingProfiles
import com.example.model.CameraAvailability
import com.example.model.CameraCategory
import com.example.model.SheerCameraCatalog
import com.example.model.SheerPresets
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerCameraCatalogTest {

  @Test
  fun `active catalog maps one-to-one with real presets and imaging profiles`() {
    assertEquals(4, SheerCameraCatalog.cameras.size)
    assertEquals(SheerPresets.all.map { it.id }.toSet(), SheerCameraCatalog.cameras.map { it.presetId }.toSet())

    SheerCameraCatalog.cameras.forEach { camera ->
      assertTrue("${camera.displayName} must be shootable", camera.isShootable)
      assertEquals(CameraAvailability.AVAILABLE, camera.availability)
      assertEquals(camera.id, camera.presetId)
      assertEquals(camera.presetId, camera.imagingProfileId)
      assertTrue(camera.displayName.isNotBlank())
      assertTrue(camera.shortSubtitle.isNotBlank())
      assertTrue(camera.personalityNote.isNotBlank())
      assertTrue(camera.capabilities.supportedAspectRatios.isNotEmpty())
      assertTrue(camera.capabilities.sensorSummary.isNotBlank())
      assertNotEquals(0, camera.cameraBodyRes)
      assertNotEquals(0, camera.samplePhotoRes)
    }

    assertEquals(SheerImagingProfiles.ID_JUNE, SheerCameraCatalog.findByPresetId("sh_01").id)
    assertEquals(SheerImagingProfiles.ID_FRANKIE, SheerCameraCatalog.findByPresetId("sh_03").id)
    assertEquals(SheerImagingProfiles.ID_MONO_400, SheerCameraCatalog.findByPresetId("sh_02").id)
    assertEquals("Mono 400", SheerCameraCatalog.findByPresetId("sh_02").displayName)
  }

  @Test
  fun `every active camera body and processed sample drawable decodes cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val res = context.resources

    val originalBounds =
      BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
        BitmapFactory.decodeResource(res, SheerCameraCatalog.sampleOriginalRes, it)
      }
    assertTrue("Original reference sample should exist", originalBounds.outWidth > 0 && originalBounds.outHeight > 0)

    SheerCameraCatalog.cameras.forEach { camera ->
      val bodyBounds =
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
          BitmapFactory.decodeResource(res, camera.cameraBodyRes, it)
        }
      val sampleBounds =
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
          BitmapFactory.decodeResource(res, camera.samplePhotoRes, it)
        }
      assertTrue("${camera.displayName} body drawable missing", bodyBounds.outWidth > 0 && bodyBounds.outHeight > 0)
      assertTrue("${camera.displayName} sample drawable missing", sampleBounds.outWidth > 0 && sampleBounds.outHeight > 0)
    }
  }

  @Test
  fun `category filtering separates active cameras, favorites, and future categories`() {
    assertEquals(4, SheerCameraCatalog.camerasForCategory(CameraCategory.ALL).size)
    assertEquals(
      setOf("june", "mabel"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.DIGITAL_CCD).map { it.id }.toSet(),
    )
    assertEquals(
      setOf("frankie", "sh_02"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.FILM_DISPOSABLE).map { it.id }.toSet(),
    )
    assertTrue(SheerCameraCatalog.camerasForCategory(CameraCategory.INSTANT_EXPERIMENTAL).isEmpty())
    assertTrue(SheerCameraCatalog.camerasForCategory(CameraCategory.VIDEO).isEmpty())
    assertTrue(SheerCameraCatalog.roadmapForCategory(CameraCategory.INSTANT_EXPERIMENTAL).isNotEmpty())
    assertTrue(SheerCameraCatalog.roadmapForCategory(CameraCategory.VIDEO).isNotEmpty())
    assertTrue(SheerCameraCatalog.roadmapForCategory(CameraCategory.ALL).isEmpty())

    val favorites = setOf("mabel", "sh_02")
    assertEquals(
      favorites,
      SheerCameraCatalog.camerasForCategory(CameraCategory.FAVORITES, favorites).map { it.id }.toSet(),
    )
  }

  @Test
  fun `favorite camera IDs persist and normalize legacy identifiers in DataStore`() = runTest {
    val tempFile = File.createTempFile("sheer_cam_favs_", ".preferences_pb")
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    try {
      val dataStore =
        PreferenceDataStoreFactory.create(
          scope = scope,
          produceFile = { tempFile },
        )
      val repo = SheerSettingsRepository(dataStore)

      assertTrue(repo.favoriteCameraIdsFlow.first().isEmpty())

      assertTrue(repo.toggleFavoriteCamera("sh_01"))
      assertEquals(setOf("june"), repo.favoriteCameraIdsFlow.first())

      assertTrue(repo.toggleFavoriteCamera("mabel"))
      assertEquals(setOf("june", "mabel"), repo.favoriteCameraIdsFlow.first())

      assertFalse(repo.toggleFavoriteCamera("june"))
      assertEquals(setOf("mabel"), repo.favoriteCameraIdsFlow.first())

      assertNotNull(SheerCameraCatalog.findById("mabel"))
    } finally {
      scope.cancel()
      tempFile.delete()
    }
  }
}
