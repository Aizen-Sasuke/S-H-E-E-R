package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.SheerSettingsRepository
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerLutRepository
import com.example.imaging.SheerToneMath
import com.example.model.CameraAvailability
import com.example.model.CameraCategory
import com.example.model.SheerCameraCatalog
import com.example.model.SheerPresets
import java.io.File
import kotlin.math.abs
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
  fun `expanded catalog accounts for all 40 reference entries without duplicates`() {
    assertEquals(13, SheerCameraCatalog.cameras.size)
    assertEquals(27, SheerCameraCatalog.plannedEntries.size)
    assertEquals(40, SheerCameraCatalog.totalCatalogCount)
    assertEquals("nokia", SheerCameraCatalog.cameras.first().id)
    assertTrue(SheerCameraCatalog.cameras.first().isFlagship)
    assertEquals("nokia", SheerPresets.all.first().id)
    assertEquals(
      SheerPresets.all.map { it.id }.toSet(),
      SheerCameraCatalog.cameras.map { it.presetId }.toSet(),
    )

    val allIds =
      SheerCameraCatalog.cameras.map { it.id } + SheerCameraCatalog.plannedEntries.map { it.id }
    assertEquals("Catalog IDs must be unique", allIds.size, allIds.toSet().size)

    val allRefs =
      SheerCameraCatalog.cameras.map { it.referenceLabel.lowercase() } +
        SheerCameraCatalog.plannedEntries.map { it.referenceLabel.lowercase() }
    assertEquals("Reference entries must not be duplicated or merged", 40, allRefs.toSet().size)

    SheerCameraCatalog.cameras.forEach { camera ->
      assertTrue("${camera.displayName} must be shootable", camera.isShootable)
      assertEquals(CameraAvailability.AVAILABLE, camera.availability)
      assertEquals(camera.id, camera.presetId)
      assertEquals(camera.presetId, camera.imagingProfileId)
      assertTrue(camera.displayName.isNotBlank())
      assertTrue(camera.referenceLabel.isNotBlank())
      assertTrue(camera.shortSubtitle.isNotBlank())
      assertTrue(camera.personalityNote.isNotBlank())
      assertTrue(camera.capabilities.supportedAspectRatios.isNotEmpty())
      assertTrue(camera.capabilities.sensorSummary.isNotBlank())
      assertNotEquals(0, camera.cameraBodyRes)
      assertNotEquals(0, camera.samplePhotoRes)
    }

    SheerCameraCatalog.plannedEntries.forEach { entry ->
      assertTrue(entry.workingTitle.isNotBlank())
      assertTrue(entry.referenceLabel.isNotBlank())
      assertTrue(entry.plannedReason.isNotBlank())
      assertTrue(entry.statusLabel.isNotBlank())
    }

    // Legacy IDs normalize cleanly while Mono 400 and unknown/null fallback stay intact
    assertEquals(SheerImagingProfiles.ID_JUNE, SheerCameraCatalog.findByPresetId("sh_01").id)
    assertEquals(SheerImagingProfiles.ID_FRANKIE, SheerCameraCatalog.findByPresetId("sh_03").id)
    assertEquals(SheerImagingProfiles.ID_MONO_400, SheerCameraCatalog.findByPresetId("sh_02").id)
    assertEquals("Mono 400", SheerCameraCatalog.findByPresetId("sh_02").displayName)
    assertEquals(SheerImagingProfiles.ID_JUNE, SheerPresets.normalizePresetId(null))
    assertEquals(SheerImagingProfiles.ID_JUNE, SheerPresets.normalizePresetId("unknown_legacy"))
  }

  @Test
  fun `every active camera body and processed sample drawable decodes cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val res = context.resources

    val originalBounds =
      BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
        BitmapFactory.decodeResource(res, SheerCameraCatalog.sampleOriginalRes, it)
      }
    assertTrue(
      "Original reference sample should exist",
      originalBounds.outWidth > 0 && originalBounds.outHeight > 0,
    )

    SheerCameraCatalog.cameras.forEach { camera ->
      val bodyBounds =
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
          BitmapFactory.decodeResource(res, camera.cameraBodyRes, it)
        }
      val sampleBounds =
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
          BitmapFactory.decodeResource(res, camera.samplePhotoRes, it)
        }
      assertTrue(
        "${camera.displayName} body drawable missing",
        bodyBounds.outWidth > 0 && bodyBounds.outHeight > 0,
      )
      assertTrue(
        "${camera.displayName} sample drawable missing",
        sampleBounds.outWidth > 0 && sampleBounds.outHeight > 0,
      )
    }
  }

  @Test
  fun `category filtering and counts match digital, film, instant, video, and favorites`() {
    assertEquals(13, SheerCameraCatalog.camerasForCategory(CameraCategory.ALL).size)
    assertEquals(27, SheerCameraCatalog.plannedForCategory(CameraCategory.ALL).size)

    assertEquals(
      setOf("nokia", "june", "mabel", "frankie", "pico_04", "pocket_c", "street_28"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.DIGITAL_CCD).map { it.id }.toSet(),
    )
    assertEquals(7, SheerCameraCatalog.plannedForCategory(CameraCategory.DIGITAL_CCD).size)

    assertEquals(
      setOf("sh_02", "quick_400", "amber_30", "moody_x", "toy_120"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.FILM_DISPOSABLE).map { it.id }.toSet(),
    )
    assertEquals(13, SheerCameraCatalog.plannedForCategory(CameraCategory.FILM_DISPOSABLE).size)

    assertEquals(
      setOf("square_600"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.INSTANT_CREATIVE).map { it.id }.toSet(),
    )
    assertEquals(1, SheerCameraCatalog.plannedForCategory(CameraCategory.INSTANT_CREATIVE).size)

    assertTrue(SheerCameraCatalog.camerasForCategory(CameraCategory.VIDEO).isEmpty())
    assertEquals(6, SheerCameraCatalog.plannedForCategory(CameraCategory.VIDEO).size)

    val favorites = setOf("mabel", "sh_02", "toy_120")
    assertEquals(
      favorites,
      SheerCameraCatalog.camerasForCategory(CameraCategory.FAVORITES, favorites).map { it.id }.toSet(),
    )
    assertTrue(SheerCameraCatalog.plannedForCategory(CameraCategory.FAVORITES).isEmpty())
  }

  @Test
  fun `search matches active and planned entries by name, code, style, and reference`() {
    // Active search by original name, code, style, and internal reference
    assertEquals(
      listOf("pico_04"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.ALL, query = "Pico 04").map { it.id },
    )
    assertEquals(
      listOf("street_28"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.ALL, query = "STR-28").map { it.id },
    )
    assertEquals(
      setOf("sh_02", "quick_400", "amber_30", "moody_x", "toy_120"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.ALL, query = "Disposable").map { it.id }.toSet(),
    )
    assertEquals(
      listOf("quick_400"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.ALL, query = "Disposable 35mm").map { it.id },
    )
    assertEquals(
      listOf("nokia"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.ALL, query = "Nokia").map { it.id },
    )
    assertEquals(
      listOf("pico_04"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.ALL, query = "Early Mobile VGA").map { it.id },
    )
    assertEquals(
      listOf("street_28"),
      SheerCameraCatalog.camerasForCategory(CameraCategory.ALL, query = "GR2").map { it.id },
    )

    // Planned search by reference label
    assertEquals(
      listOf("planned_vhs"),
      SheerCameraCatalog.plannedForCategory(CameraCategory.ALL, query = "VHS").map { it.id },
    )
    assertEquals(
      listOf("planned_kv88"),
      SheerCameraCatalog.plannedForCategory(CameraCategory.ALL, query = "KV88").map { it.id },
    )

    // Non-matching query returns empty for both
    assertTrue(SheerCameraCatalog.camerasForCategory(CameraCategory.ALL, query = "zzzz_nope").isEmpty())
    assertTrue(SheerCameraCatalog.plannedForCategory(CameraCategory.ALL, query = "zzzz_nope").isEmpty())
  }

  @Test
  fun `all 12 LUT assets load cleanly and produce 13 distinct imaging outputs`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val lutRepo = SheerLutRepository(context)

    assertEquals(12, SheerImagingProfiles.ALL_LUT_ASSETS.size)
    SheerImagingProfiles.ALL_LUT_ASSETS.forEach { asset ->
      val lut = lutRepo.loadLut(asset)
      assertEquals("$asset must be a 33^3 cube", 33, lut.size)
    }

    val samples =
      listOf(
        Triple(0.18f, 0.22f, 0.28f),
        Triple(0.72f, 0.56f, 0.44f),
        Triple(0.24f, 0.58f, 0.36f),
        Triple(0.84f, 0.80f, 0.72f),
      )

    val signatures = mutableMapOf<String, String>()
    SheerCameraCatalog.cameras.forEach { camera ->
      val spec = SheerImagingProfiles.forPresetId(camera.presetId, lutRepo)
      assertFalse("${camera.displayName} must not be identity", spec.isIdentity)

      val signature =
        samples.joinToString("|") { (r, g, b) ->
          val (or, og, ob) =
            SheerToneMath.processRgbNormalized(
              r = r,
              g = g,
              b = b,
              x = 32,
              y = 24,
              spec = spec,
              imageWidth = 100,
              imageHeight = 100,
            )
          "%.3f,%.3f,%.3f".format(or, og, ob)
        }
      assertFalse(
        "Duplicate output signature for ${camera.displayName} matching ${signatures[signature]}",
        signature in signatures,
      )
      signatures[signature] = camera.displayName
    }
    assertEquals(13, signatures.size)
    assertEquals(1.0f, SheerImagingProfiles.forPresetId("nokia", lutRepo).pixelScale, 0.001f)
    assertEquals(3.5f, SheerImagingProfiles.forPresetId("pico_04", lutRepo).pixelScale, 0.001f)
  }

  @Test
  fun `new white balance, bloom, vignette, and pixelScale effects operate predictably`() {
    // Temperature warms red and cools blue
    val warmSpec = ImagingProfileSpec(id = "warm", displayName = "Warm", isProcessingEnabled = true, temperature = 0.25f)
    val (wr, wg, wb) = SheerToneMath.processRgbNormalized(0.5f, 0.5f, 0.5f, 10, 10, warmSpec)
    assertTrue("Warm temp should raise R above B ($wr vs $wb)", wr > wb)
    assertEquals(0.5f, wg, 0.001f)

    // Tint shifts green channel
    val greenTintSpec = ImagingProfileSpec(id = "tint", displayName = "Tint", isProcessingEnabled = true, tint = 0.30f)
    val (_, tg, _) = SheerToneMath.processRgbNormalized(0.5f, 0.5f, 0.5f, 10, 10, greenTintSpec)
    assertTrue("Positive tint should lift G ($tg)", tg > 0.52f)

    // Bloom lifts bright highlights strongly while leaving shadows untouched
    val bloomSpec = ImagingProfileSpec(id = "bloom", displayName = "Bloom", isProcessingEnabled = true, bloom = 0.5f)
    val (hiR, _, hiB) = SheerToneMath.processRgbNormalized(0.90f, 0.90f, 0.90f, 10, 10, bloomSpec)
    val (loR, _, _) = SheerToneMath.processRgbNormalized(0.20f, 0.20f, 0.20f, 10, 10, bloomSpec)
    assertTrue("Bloom should lift highlights warmly ($hiR vs $hiB)", hiR > 0.91f && hiR > hiB)
    assertEquals("Bloom should not lift shadows", 0.20f, loR, 0.001f)

    // Vignette darkens corners relative to center
    val centerVig = SheerToneMath.computeVignetteFactor(50, 50, 100, 100, 0.6f)
    val cornerVig = SheerToneMath.computeVignetteFactor(0, 0, 100, 100, 0.6f)
    assertEquals(1.0f, centerVig, 0.001f)
    assertTrue("Corner vignette ($cornerVig) must darken relative to center", cornerVig < 0.65f)

    // PixelScale downsamples high-frequency stripes and handles small bitmaps safely
    val small = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
    for (y in 0 until 48) {
      for (x in 0 until 48) {
        val c = if (x % 2 == 0) Color.WHITE else Color.BLACK
        small.setPixel(x, y, c)
      }
    }
    val pixelSpec = ImagingProfileSpec(id = "pix", displayName = "Pix", isProcessingEnabled = true, pixelScale = 4.0f)
    val result = SheerBitmapEffectProcessor.applyInPlace(small, pixelSpec)
    val p0 = Color.red(result.getPixel(10, 10))
    val p1 = Color.red(result.getPixel(11, 10))
    assertTrue("Pixelation should blend alternating 1px stripes ($p0, $p1)", abs(p0 - p1) < 200)
    result.recycle()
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
