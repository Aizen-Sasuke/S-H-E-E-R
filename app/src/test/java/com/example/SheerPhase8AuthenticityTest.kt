package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.imaging.CubeLutParser
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerLutRepository
import com.example.imaging.SheerToneMath
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 8 validation suite verifying photographic character differentiation across all 13 active
 * virtual cameras, 5-tap unsharp mask behavior, shadow-biased digital sensor noise vs midtone
 * film grain, chroma noise separation, real-photo & multi-scene metrics, and CPU parity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SheerPhase8AuthenticityTest {

  private fun openLutAsset(path: String) =
    runCatching {
        ApplicationProvider.getApplicationContext<Application>().assets.open(path)
      }
      .getOrElse {
        File("src/main/assets/$path").inputStream()
      }

  private val digitalCcdIds =
    listOf(
      SheerImagingProfiles.ID_NOKIA,
      SheerImagingProfiles.ID_JUNE,
      SheerImagingProfiles.ID_MABEL,
      SheerImagingProfiles.ID_FRANKIE,
      SheerImagingProfiles.ID_PICO_04,
      SheerImagingProfiles.ID_POCKET_C,
      SheerImagingProfiles.ID_STREET_28,
    )

  private val filmAndInstantIds =
    listOf(
      SheerImagingProfiles.ID_MONO_400,
      SheerImagingProfiles.ID_QUICK_400,
      SheerImagingProfiles.ID_AMBER_30,
      SheerImagingProfiles.ID_MOODY_X,
      SheerImagingProfiles.ID_SQUARE_600,
      SheerImagingProfiles.ID_TOY_120,
    )

  private val allActiveIds = digitalCcdIds + filmAndInstantIds

  private fun lumaOf(argb: Int): Double {
    val r = ((argb ushr 16) and 0xFF) / 255.0
    val g = ((argb ushr 8) and 0xFF) / 255.0
    val b = (argb and 0xFF) / 255.0
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
  }

  /**
   * Builds a deterministic 160x120 multi-scene test plate containing 8 photographic patches:
   * - Top row: blue sky gradient, foliage greens, daylight skin tones, bright highlight / clouds
   * - Bottom row: deep night shadow, warm tungsten interior, flash portrait contrast, fine edges
   */
  private fun buildMultiSceneReferencePlate(): Bitmap {
    val w = 160
    val h = 120
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    for (y in 0 until h) {
      val topHalf = y < h / 2
      for (x in 0 until w) {
        val quadrant = x / 40
        val lx = (x % 40) / 39f
        val ly = ((y % 60) / 59f)
        val (r, g, b) =
          if (topHalf) {
            when (quadrant) {
              0 -> Triple(0.32f + 0.22f * ly, 0.56f + 0.20f * ly, 0.86f + 0.10f * ly) // Blue sky
              1 -> Triple(0.20f + 0.16f * lx, 0.42f + 0.22f * ly, 0.16f + 0.08f * lx) // Foliage
              2 -> Triple(0.76f + 0.08f * lx, 0.55f + 0.07f * ly, 0.44f + 0.05f * lx) // Skin tone
              else -> Triple(0.82f + 0.17f * lx, 0.80f + 0.18f * ly, 0.76f + 0.20f * ly) // Highlights
            }
          } else {
            when (quadrant) {
              0 -> Triple(0.08f + 0.10f * lx, 0.09f + 0.10f * ly, 0.12f + 0.11f * lx) // Night shadows
              1 -> Triple(0.68f + 0.14f * lx, 0.46f + 0.10f * ly, 0.24f + 0.08f * lx) // Tungsten
              2 -> { // High-contrast flash portrait split
                if (lx < 0.5f) Triple(0.14f, 0.14f, 0.16f) else Triple(0.86f, 0.68f, 0.56f)
              }
              else -> { // Fine vertical/horizontal edge target
                val stripe = ((x + (y / 4)) and 3) < 2
                if (stripe) Triple(0.82f, 0.82f, 0.82f) else Triple(0.18f, 0.18f, 0.18f)
              }
            }
          }
        val ir = (r * 255f).toInt().coerceIn(0, 255)
        val ig = (g * 255f).toInt().coerceIn(0, 255)
        val ib = (b * 255f).toInt().coerceIn(0, 255)
        bmp.setPixel(x, y, (0xFF shl 24) or (ir shl 16) or (ig shl 8) or ib)
      }
    }
    return bmp
  }

  private fun meanAbsChannelDiff(a: Bitmap, b: Bitmap): Double {
    val w = a.width
    val h = a.height
    var sum = 0.0
    for (y in 0 until h) {
      for (x in 0 until w) {
        val pa = a.getPixel(x, y)
        val pb = b.getPixel(x, y)
        sum += abs(((pa ushr 16) and 0xFF) - ((pb ushr 16) and 0xFF))
        sum += abs(((pa ushr 8) and 0xFF) - ((pb ushr 8) and 0xFF))
        sum += abs((pa and 0xFF) - (pb and 0xFF))
      }
    }
    return sum / (w * h * 3.0 * 255.0)
  }

  private fun patchStdDevLuma(bmp: Bitmap, x0: Int, y0: Int, w: Int, h: Int): Double {
    var sum = 0.0
    var sumSq = 0.0
    val n = w * h
    for (y in y0 until y0 + h) {
      for (x in x0 until x0 + w) {
        val l = lumaOf(bmp.getPixel(x, y))
        sum += l
        sumSq += l * l
      }
    }
    val mean = sum / n
    return sqrt((sumSq / n - mean * mean).coerceAtLeast(0.0))
  }

  private fun patchChromaStdDev(bmp: Bitmap, x0: Int, y0: Int, w: Int, h: Int): Double {
    var sum = 0.0
    var sumSq = 0.0
    val n = w * h
    for (y in y0 until y0 + h) {
      for (x in x0 until x0 + w) {
        val p = bmp.getPixel(x, y)
        val r = ((p ushr 16) and 0xFF) / 255.0
        val b = (p and 0xFF) / 255.0
        val rb = r - b
        sum += rb
        sumSq += rb * rb
      }
    }
    val mean = sum / n
    return sqrt((sumSq / n - mean * mean).coerceAtLeast(0.0))
  }

  @Test
  fun `new noise and sharpening fields are validated and honored by isIdentity`() {
    val neutral = ImagingProfileSpec(id = "n", displayName = "N", isProcessingEnabled = true)
    assertTrue(neutral.isIdentity)
    assertTrue(neutral.copy(shadowNoiseBoost = 0.8f).isIdentity)
    assertFalse(neutral.copy(chromaNoiseAmount = 0.005f).isIdentity)
    assertFalse(neutral.copy(sharpening = 0.10f).isIdentity)

    val invalidCases = listOf(
      { neutral.copy(chromaNoiseAmount = -0.01f) },
      { neutral.copy(chromaNoiseAmount = 0.25f) },
      { neutral.copy(chromaNoiseAmount = Float.NaN) },
      { neutral.copy(shadowNoiseBoost = -0.1f) },
      { neutral.copy(shadowNoiseBoost = 1.2f) },
      { neutral.copy(shadowNoiseBoost = Float.POSITIVE_INFINITY) },
      { neutral.copy(sharpening = Float.NaN) },
    )
    invalidCases.forEach { factory ->
      var threw = false
      try {
        factory()
      } catch (_: IllegalArgumentException) {
        threw = true
      }
      assertTrue("Expected IllegalArgumentException for invalid profile field", threw)
    }
  }

  @Test
  fun `all 13 active cameras obey digital-vs-film separation and preserve core constraints`() {
    val repo = SheerLutRepository(::openLutAsset)
    assertEquals(13, allActiveIds.size)
    assertEquals(13, allActiveIds.toSet().size)

    // Verify all 12 bundled .cube LUT assets parse cleanly and are 33^3 finite non-identity tables.
    SheerImagingProfiles.ALL_LUT_ASSETS.forEach { asset ->
      val lut = openLutAsset(asset).use { CubeLutParser.parse(it) }
      assertEquals("Expected 33^3 LUT for $asset", 33, lut.size)
      val out = FloatArray(3)
      var maxDelta = 0f
      val pts = floatArrayOf(0.0f, 0.25f, 0.5f, 0.75f, 1.0f)
      for (r in pts) for (g in pts) for (b in pts) {
        lut.sampleInto(r, g, b, out)
        assertTrue("LUT sample must be finite for $asset", out[0].isFinite() && out[1].isFinite() && out[2].isFinite())
        maxDelta = maxOf(maxDelta, abs(out[0] - r), abs(out[1] - g), abs(out[2] - b))
      }
      assertTrue("Expected non-identity LUT for $asset (maxDelta=$maxDelta)", maxDelta > 0.03f)
    }

    digitalCcdIds.forEach { id ->
      val p = SheerImagingProfiles.forPresetId(id, repo)
      assertTrue("$id digital CCD should bias noise toward shadows", p.shadowNoiseBoost > 0f)
      assertTrue("$id digital CCD should have subtle chroma speckle", p.chromaNoiseAmount > 0f)
    }

    filmAndInstantIds.forEach { id ->
      val p = SheerImagingProfiles.forPresetId(id, repo)
      assertEquals("$id film/instant must use pure midtone luminance grain (no shadowNoiseBoost)", 0f, p.shadowNoiseBoost, 0f)
      assertEquals("$id film/instant must have zero digital chroma speckle", 0f, p.chromaNoiseAmount, 0f)
    }

    val nokia = SheerImagingProfiles.forPresetId(SheerImagingProfiles.ID_NOKIA, repo)
    assertEquals(1.0f, nokia.pixelScale, 0.0001f)
    assertTrue("Nokia should have modest crisp ISP sharpening", nokia.sharpening > 0f)

    val pico = SheerImagingProfiles.forPresetId(SheerImagingProfiles.ID_PICO_04, repo)
    assertEquals(3.5f, pico.pixelScale, 0.0001f)
    assertEquals("Pico 04 must not artificially oversharpen pixel blocks", 0f, pico.sharpening, 0f)
  }

  @Test
  fun `5-tap unsharp mask boosts step-edge contrast leaves flat patches exact and handles 1x1 borders`() {
    val flat = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    flat.eraseColor(0xFF808080.toInt())
    val sharpProfile =
      ImagingProfileSpec(id = "sharp", displayName = "Sharp", isProcessingEnabled = true, sharpening = 0.50f)
    val flatOut = SheerBitmapEffectProcessor.applyInPlace(flat.copy(Bitmap.Config.ARGB_8888, true), sharpProfile)
    for (y in 0 until 16) {
      for (x in 0 until 16) {
        assertEquals("Flat patch must stay bit-for-bit unchanged under sharpening", 0xFF808080.toInt(), flatOut.getPixel(x, y))
      }
    }
    flat.recycle()
    flatOut.recycle()

    // Vertical step edge from 64 -> 192
    val edge = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
    for (y in 0 until 20) {
      for (x in 0 until 20) {
        val v = if (x < 10) 64 else 192
        edge.setPixel(x, y, (0xFF shl 24) or (v shl 16) or (v shl 8) or v)
      }
    }
    val unsharpened = SheerBitmapEffectProcessor.applyInPlace(edge.copy(Bitmap.Config.ARGB_8888, true), sharpProfile.copy(sharpening = 0f))
    val sharpened = SheerBitmapEffectProcessor.applyInPlace(edge.copy(Bitmap.Config.ARGB_8888, true), sharpProfile)
    val leftEdgeRaw = unsharpened.getPixel(9, 10) and 0xFF
    val rightEdgeRaw = unsharpened.getPixel(10, 10) and 0xFF
    val leftEdgeSharp = sharpened.getPixel(9, 10) and 0xFF
    val rightEdgeSharp = sharpened.getPixel(10, 10) and 0xFF
    assertTrue("Sharpening must deepen dark side of edge ($leftEdgeSharp < $leftEdgeRaw)", leftEdgeSharp < leftEdgeRaw)
    assertTrue("Sharpening must brighten light side of edge ($rightEdgeSharp > $rightEdgeRaw)", rightEdgeSharp > rightEdgeRaw)
    assertTrue("Sharpening halo must stay clamped within 0.18*255 (~46 LSB)", (leftEdgeRaw - leftEdgeSharp) <= 46 && (rightEdgeSharp - rightEdgeRaw) <= 46)
    edge.recycle()
    unsharpened.recycle()
    sharpened.recycle()

    // Degenerate 1x1, 1x8, 8x1 border safety
    listOf(1 to 1, 1 to 8, 8 to 1).forEach { (w, h) ->
      val tiny = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      tiny.eraseColor(0xFF557799.toInt())
      val out = SheerBitmapEffectProcessor.applyInPlace(tiny, sharpProfile)
      assertEquals(0xFF557799.toInt(), out.getPixel(0, 0))
      out.recycle()
    }
  }

  @Test
  fun `digital CCD noise exhibits shadow weighting and chroma speckle distinct from film grain`() {
    val w = 64
    val h = 64
    val shadowPatch = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF333333.toInt()) }
    val midPatch = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF808080.toInt()) }

    val ccdNoiseProfile =
      ImagingProfileSpec(
        id = "ccd_n",
        displayName = "CCD Noise",
        isProcessingEnabled = true,
        sensorNoiseAmount = 0.04f,
        chromaNoiseAmount = 0.02f,
        shadowNoiseBoost = 0.85f,
      )
    val filmGrainProfile =
      ImagingProfileSpec(
        id = "film_g",
        displayName = "Film Grain",
        isProcessingEnabled = true,
        sensorNoiseAmount = 0.04f,
        chromaNoiseAmount = 0.0f,
        shadowNoiseBoost = 0.0f,
      )

    val ccdShadow = SheerBitmapEffectProcessor.applyInPlace(shadowPatch.copy(Bitmap.Config.ARGB_8888, true), ccdNoiseProfile)
    val ccdMid = SheerBitmapEffectProcessor.applyInPlace(midPatch.copy(Bitmap.Config.ARGB_8888, true), ccdNoiseProfile)
    val filmShadow = SheerBitmapEffectProcessor.applyInPlace(shadowPatch.copy(Bitmap.Config.ARGB_8888, true), filmGrainProfile)
    val filmMid = SheerBitmapEffectProcessor.applyInPlace(midPatch.copy(Bitmap.Config.ARGB_8888, true), filmGrainProfile)

    val ccdShadowRatio = patchStdDevLuma(ccdShadow, 0, 0, w, h) / patchStdDevLuma(ccdMid, 0, 0, w, h)
    val filmShadowRatio = patchStdDevLuma(filmShadow, 0, 0, w, h) / patchStdDevLuma(filmMid, 0, 0, w, h)
    val ccdChroma = patchChromaStdDev(ccdShadow, 0, 0, w, h)
    val filmChroma = patchChromaStdDev(filmShadow, 0, 0, w, h)

    assertTrue(
      "CCD sensor noise must weight shadows higher than midtones vs film grain (ccd=$ccdShadowRatio vs film=$filmShadowRatio)",
      ccdShadowRatio > filmShadowRatio + 0.35,
    )
    assertTrue("CCD sensor noise must produce measurable chroma speckle ($ccdChroma)", ccdChroma > 0.008)
    assertEquals("Film grain must have zero chroma variance", 0.0, filmChroma, 0.0001)

    shadowPatch.recycle(); midPatch.recycle()
    ccdShadow.recycle(); ccdMid.recycle(); filmShadow.recycle(); filmMid.recycle()
  }

  @Test
  fun `all 13 cameras produce distinct outputs on multi-scene plate and Mono 400 stays strictly monochrome`() {
    val repo = SheerLutRepository(::openLutAsset)
    val plate = buildMultiSceneReferencePlate()
    val outputs = LinkedHashMap<String, Bitmap>()
    try {
      println("PHASE8 MULTI-SCENE METRICS (160x120 deterministic reference plate):")
      for (id in allActiveIds) {
        val profile = SheerImagingProfiles.forPresetId(id, repo)
        val rendered = SheerBitmapEffectProcessor.applyInPlace(plate.copy(Bitmap.Config.ARGB_8888, true), profile)
        outputs[id] = rendered

        val sky = rendered.getPixel(20, 30)
        val skin = rendered.getPixel(100, 30)
        val night = rendered.getPixel(20, 90)
        val edgeDiff = abs(lumaOf(rendered.getPixel(130, 90)) - lumaOf(rendered.getPixel(132, 90)))
        val nightChroma = patchChromaStdDev(rendered, 4, 68, 32, 32)
        println(
          String.format(
            Locale.US,
            "  %-10s | sharp=%.2f n=%.3f sb=%.2f cn=%.3f | sky(B-R)=%+.3f skin(R-B)=%+.3f nightL=%.3f edgeD=%.3f nightChr=%.4f",
            id,
            profile.sharpening,
            profile.sensorNoiseAmount,
            profile.shadowNoiseBoost,
            profile.chromaNoiseAmount,
            (((sky and 0xFF) - ((sky ushr 16) and 0xFF)) / 255.0),
            ((((skin ushr 16) and 0xFF) - (skin and 0xFF)) / 255.0),
            lumaOf(night),
            edgeDiff,
            nightChroma,
          ),
        )
      }

      // Mono 400 must remain strictly R == G == B across every pixel even with sharpening + grain
      val monoBmp = outputs[SheerImagingProfiles.ID_MONO_400]!!
      for (y in 0 until monoBmp.height) {
        for (x in 0 until monoBmp.width) {
          val p = monoBmp.getPixel(x, y)
          val r = (p ushr 16) and 0xFF
          val g = (p ushr 8) and 0xFF
          val b = p and 0xFF
          assertTrue("Mono 400 leaked chroma at ($x,$y): ($r,$g,$b)", r == g && g == b)
        }
      }

      // Every single pair (13 * 12 / 2 = 78) must be genuinely distinct
      var minPairDiff = Double.MAX_VALUE
      var closestPair = ""
      for (i in allActiveIds.indices) {
        for (j in i + 1 until allActiveIds.size) {
          val aId = allActiveIds[i]
          val bId = allActiveIds[j]
          val d = meanAbsChannelDiff(outputs[aId]!!, outputs[bId]!!)
          if (d < minPairDiff) {
            minPairDiff = d
            closestPair = "$aId vs $bId"
          }
          assertTrue(
            "Cameras $aId and $bId are too similar (meanAbsDiff=$d)",
            d > 0.015,
          )
        }
      }
      println(String.format(Locale.US, "PHASE8 PAIRWISE | 78/78 distinct | closest=%s (meanAbsDiff=%.4f)", closestPair, minPairDiff))

      // Exact CPU reference-vs-optimized parity (<= 1 LSB) across ALL 13 active cameras
      val w = plate.width
      val h = plate.height
      val scratch = FloatArray(3)
      for (id in allActiveIds) {
        val profile = SheerImagingProfiles.forPresetId(id, repo)
        val actualBmp = outputs[id]!!
        val cells =
          if (profile.pixelScale > 1.01f) SheerToneMath.computePixelGrid(w, h, profile.pixelScale) else (w to h)
        val cellGrid =
          if (profile.pixelScale > 1.01f && (cells.first < w || cells.second < h)) {
            SheerBitmapEffectProcessor.sampleCellGridBilinear(plate, w, h, cells.first, cells.second)
          } else null
        var maxDiff = 0
        for (y in 0 until h) {
          val cyIdx = if (cellGrid != null) SheerToneMath.computeCellIndex(y, h, cells.second) else y
          for (x in 0 until w) {
            val expected =
              if (cellGrid != null) {
                val cxIdx = SheerToneMath.computeCellIndex(x, w, cells.first)
                SheerToneMath.processArgbPixel(cellGrid[cyIdx * cells.first + cxIdx], x, y, profile, scratch, w, h)
              } else if (profile.sharpening > 0.0001f) {
                val c = plate.getPixel(x, y)
                val l = plate.getPixel((x - 1).coerceAtLeast(0), y)
                val r = plate.getPixel((x + 1).coerceAtMost(w - 1), y)
                val u = plate.getPixel(x, (y - 1).coerceAtLeast(0))
                val d = plate.getPixel(x, (y + 1).coerceAtMost(h - 1))
                val sr = SheerToneMath.computeUnsharpChannel(((c ushr 16) and 0xFF) / 255f, ((l ushr 16) and 0xFF) / 255f, ((r ushr 16) and 0xFF) / 255f, ((u ushr 16) and 0xFF) / 255f, ((d ushr 16) and 0xFF) / 255f, profile.sharpening)
                val sg = SheerToneMath.computeUnsharpChannel(((c ushr 8) and 0xFF) / 255f, ((l ushr 8) and 0xFF) / 255f, ((r ushr 8) and 0xFF) / 255f, ((u ushr 8) and 0xFF) / 255f, ((d ushr 8) and 0xFF) / 255f, profile.sharpening)
                val sb = SheerToneMath.computeUnsharpChannel((c and 0xFF) / 255f, (l and 0xFF) / 255f, (r and 0xFF) / 255f, (u and 0xFF) / 255f, (d and 0xFF) / 255f, profile.sharpening)
                SheerToneMath.processRgbInto(sr, sg, sb, x, y, profile, scratch, w, h)
                (0xFF shl 24) or
                  ((scratch[0] * 255f + 0.5f).toInt().coerceIn(0, 255) shl 16) or
                  ((scratch[1] * 255f + 0.5f).toInt().coerceIn(0, 255) shl 8) or
                  (scratch[2] * 255f + 0.5f).toInt().coerceIn(0, 255)
              } else {
                SheerToneMath.processArgbPixel(plate.getPixel(x, y), x, y, profile, scratch, w, h)
              }
            val actual = actualBmp.getPixel(x, y)
            maxDiff = maxOf(
              maxDiff,
              abs(((actual ushr 16) and 0xFF) - ((expected ushr 16) and 0xFF)),
              abs(((actual ushr 8) and 0xFF) - ((expected ushr 8) and 0xFF)),
              abs((actual and 0xFF) - (expected and 0xFF)),
            )
          }
        }
        assertTrue("Reference vs optimized CPU parity failed for $id (maxDiff=$maxDiff)", maxDiff <= 1)
      }
      println("PHASE8 PARITY | 13/13 active cameras <= 1 LSB reference-vs-optimized CPU match")
    } finally {
      outputs.values.forEach { it.recycle() }
      plate.recycle()
    }
  }

  @Test
  fun `identity profile returns exact input pixels and real sample photo metrics print cleanly`() {
    val repo = SheerLutRepository(::openLutAsset)
    val sampleFile = File("src/main/res/drawable/img_sample_original.jpg")
    val decoded =
      if (sampleFile.exists()) {
        val opts = BitmapFactory.Options().apply { inMutable = true; inSampleSize = 4 }
        BitmapFactory.decodeFile(sampleFile.absolutePath, opts)
      } else {
        null
      }

    if (decoded != null) {
      val identityOut = SheerBitmapEffectProcessor.applyInPlace(decoded, SheerImagingProfiles.Neutral)
      assertTrue(identityOut === decoded)
      val origMeanLuma = run {
        var s = 0.0
        for (y in 0 until decoded.height step 2) for (x in 0 until decoded.width step 2) s += lumaOf(decoded.getPixel(x, y))
        s / (((decoded.height + 1) / 2) * ((decoded.width + 1) / 2))
      }
      println(String.format(Locale.US, "PHASE8 REAL PHOTO (%dx%d) | origMeanLuma=%.3f", decoded.width, decoded.height, origMeanLuma))
      for (id in listOf(
        SheerImagingProfiles.ID_NOKIA,
        SheerImagingProfiles.ID_JUNE,
        SheerImagingProfiles.ID_MABEL,
        SheerImagingProfiles.ID_FRANKIE,
        SheerImagingProfiles.ID_PICO_04,
        SheerImagingProfiles.ID_MONO_400,
        SheerImagingProfiles.ID_QUICK_400,
        SheerImagingProfiles.ID_SQUARE_600,
      )) {
        val p = SheerImagingProfiles.forPresetId(id, repo)
        val out = SheerBitmapEffectProcessor.applyInPlace(decoded.copy(Bitmap.Config.ARGB_8888, true), p)
        var s = 0.0
        var s2 = 0.0
        var n = 0
        var edge = 0.0
        for (y in 1 until out.height - 1 step 2) {
          for (x in 1 until out.width - 1 step 2) {
            val l = lumaOf(out.getPixel(x, y))
            s += l
            s2 += l * l
            edge += abs(l - lumaOf(out.getPixel(x + 1, y)))
            n++
          }
        }
        val m = s / n
        val sd = sqrt((s2 / n - m * m).coerceAtLeast(0.0))
        println(
          String.format(
            Locale.US,
            "  REAL %-10s | meanLuma=%.3f stdLuma=%.3f edgeGrad=%.4f deltaOrig=%.4f",
            id,
            m,
            sd,
            edge / n,
            meanAbsChannelDiff(decoded, out),
          ),
        )
        out.recycle()
      }
      decoded.recycle()
    } else {
      println("PHASE8 REAL PHOTO | img_sample_original.jpg not found from working directory; skipped")
    }
  }
}
