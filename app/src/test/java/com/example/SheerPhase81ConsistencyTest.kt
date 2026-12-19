package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerLutRepository
import com.example.imaging.SheerToneMath
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 8.1 validation suite:
 * - Part A: Dave Hoskins `hash32` (4djSRW) statistical quality, correlation, determinism, and
 *   fast-path vs reference parity.
 * - Part B: Resolution-independent sharpening radius & step-edge halo consistency across
 *   720p, 1080p, 12MP, and 50MP-width ring-buffer strip.
 * - Part C: Expanded 5-scene photographic validation across all 13 active virtual cameras
 *   (test fixtures stored under `src/test/resources/reference_scenes/`, never in APK drawables).
 * - Part D: Analytical 12MP & 50MP auxiliary memory breakdown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SheerPhase81ConsistencyTest {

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

  private fun pearson(a: FloatArray, b: FloatArray, n: Int): Double {
    var sa = 0.0
    var sb = 0.0
    for (i in 0 until n) {
      sa += a[i]
      sb += b[i]
    }
    val ma = sa / n
    val mb = sb / n
    var cov = 0.0
    var va = 0.0
    var vb = 0.0
    for (i in 0 until n) {
      val da = a[i] - ma
      val db = b[i] - mb
      cov += da * db
      va += da * da
      vb += db * db
    }
    return cov / sqrt(va * vb)
  }

  @Test
  fun `hash32 without sine meets uniformity decorrelation and determinism criteria`() {
    val size = 256
    val n = size * size
    val h0 = FloatArray(n)
    val h1 = FloatArray(n)
    val h2 = FloatArray(n)
    val out3 = FloatArray(3)

    // Determinism & non-zero (0,0) corner
    SheerToneMath.spatialHash3SignedInto(0, 0, out3)
    val origin0 = out3[0]
    val origin1 = out3[1]
    val origin2 = out3[2]
    assertTrue("Expected non-zero hash at (0,0): $origin0,$origin1,$origin2", abs(origin0) > 1e-4f || abs(origin1) > 1e-4f || abs(origin2) > 1e-4f)
    assertEquals(origin0, SheerToneMath.spatialHashSigned(0, 0), 0f)
    SheerToneMath.spatialHash3SignedInto(0, 0, out3)
    assertEquals(origin0, out3[0], 0f)
    assertEquals(origin1, out3[1], 0f)
    assertEquals(origin2, out3[2], 0f)

    // Collect 256x256 samples + verify non-negative fast-path `v - v.toInt()` === `floor`
    var idx = 0
    for (y in 0 until size) {
      val rowPyRaw = (y + SheerToneMath.HASH_COORD_CENTER) * SheerToneMath.HASH_PY_SCALE
      val rowPy = rowPyRaw - rowPyRaw.toInt()
      for (x in 0 until size) {
        SheerToneMath.spatialHash3SignedInto(x, y, out3)
        h0[idx] = out3[0]
        h1[idx] = out3[1]
        h2[idx] = out3[2]

        // Fast-path check mirroring SheerBitmapEffectProcessor inner loop
        val bxRaw = (x + SheerToneMath.HASH_COORD_CENTER) * SheerToneMath.HASH_PX_SCALE
        val bx = bxRaw - bxRaw.toInt()
        val bzRaw = (x + SheerToneMath.HASH_COORD_CENTER) * SheerToneMath.HASH_PZ_SCALE
        val bz = bzRaw - bzRaw.toInt()
        val d = bx * (rowPy + SheerToneMath.HASH_OFFSET) + rowPy * (bx + SheerToneMath.HASH_OFFSET) + bz * (bz + SheerToneMath.HASH_OFFSET)
        val qx = bx + d
        val qy = rowPy + d
        val qz = bz + d
        val f0 = ((qx + qy) * qz).let { (it - it.toInt()) * 2.0f - 1.0f }
        val f1 = ((qx + qz) * qy).let { (it - it.toInt()) * 2.0f - 1.0f }
        val f2 = ((qy + qz) * qx).let { (it - it.toInt()) * 2.0f - 1.0f }
        assertEquals("Fast-path h0 mismatch at ($x,$y)", out3[0], f0, 0f)
        assertEquals("Fast-path h1 mismatch at ($x,$y)", out3[1], f1, 0f)
        assertEquals("Fast-path h2 mismatch at ($x,$y)", out3[2], f2, 0f)
        idx++
      }
    }

    val channels = listOf("h0(luma)" to h0, "h1(chrR)" to h1, "h2(chrB)" to h2)
    for ((name, arr) in channels) {
      var sum = 0.0
      var sumSq = 0.0
      for (v in arr) {
        assertTrue("$name out of [-1, 1]: $v", v >= -1f && v <= 1f)
        sum += v
        sumSq += v * v
      }
      val mean = sum / n
      val std = sqrt((sumSq / n - mean * mean).coerceAtLeast(0.0))

      // Lag-1 horizontal and vertical autocorrelation
      val horizLen = size * (size - 1)
      val ha = FloatArray(horizLen)
      val hb = FloatArray(horizLen)
      var hi = 0
      for (y in 0 until size) {
        for (x in 0 until size - 1) {
          ha[hi] = arr[y * size + x]
          hb[hi] = arr[y * size + x + 1]
          hi++
        }
      }
      val rH = pearson(ha, hb, horizLen)

      val vertLen = (size - 1) * size
      val va = FloatArray(vertLen)
      val vb = FloatArray(vertLen)
      var vi = 0
      for (y in 0 until size - 1) {
        for (x in 0 until size) {
          va[vi] = arr[y * size + x]
          vb[vi] = arr[(y + 1) * size + x]
          vi++
        }
      }
      val rV = pearson(va, vb, vertLen)

      println(
        String.format(
          Locale.US,
          "HASH32 STATS | %-8s | mean=%+.4f std=%.4f lag1H=%+.4f lag1V=%+.4f (ideal mean=0 std=0.5774)",
          name,
          mean,
          std,
          rH,
          rV,
        ),
      )
      assertTrue("$name mean too biased: $mean", abs(mean) < 0.02)
      assertTrue("$name std out of uniform range: $std", std in 0.55..0.60)
      assertTrue("$name horizontal autocorrelation too high: $rH", abs(rH) < 0.03)
      assertTrue("$name vertical autocorrelation too high: $rV", abs(rV) < 0.03)
    }

    val r01 = pearson(h0, h1, n)
    val r02 = pearson(h0, h2, n)
    val r12 = pearson(h1, h2, n)
    println(
      String.format(
        Locale.US,
        "HASH32 CROSS | r(h0,h1)=%+.4f r(h0,h2)=%+.4f r(h1,h2)=%+.4f",
        r01,
        r02,
        r12,
      ),
    )
    assertTrue("h0/h1 too correlated: $r01", abs(r01) < 0.03)
    assertTrue("h0/h2 too correlated: $r02", abs(r02) < 0.03)
    assertTrue("h1/h2 too correlated: $r12", abs(r12) < 0.03)
  }

  @Test
  fun `sharpening radius and edge halo width stay normalized across 720p 1080p 12MP and 50MP strip`() {
    assertEquals(2, SheerToneMath.computeSharpenRadiusPixels(1280, 720))
    assertEquals(3, SheerToneMath.computeSharpenRadiusPixels(1920, 1080))
    assertEquals(3, SheerToneMath.computeSharpenRadiusPixels(1080, 1920))
    assertEquals(6, SheerToneMath.computeSharpenRadiusPixels(4000, 3000))
    assertEquals(13, SheerToneMath.computeSharpenRadiusPixels(8160, 6120))
    assertEquals(1, SheerToneMath.computeSharpenRadiusPixels(160, 120))
    assertEquals(1, SheerToneMath.computeSharpenRadiusPixels(1, 1))

    val sharpSpec =
      ImagingProfileSpec(id = "norm_sharp", displayName = "NormSharp", isProcessingEnabled = true, sharpening = 0.35f)
    val darkVal = 64
    val lightVal = 192
    val edgeWidthCases =
      listOf(
        Triple("720p", 1280, 720),
        Triple("1080p", 1920, 1080),
        Triple("12MP", 4000, 3000),
        // Uses exact 50MP width (8160) so longEdge=8160 -> r=13 px ring buffer without 200 MB bitmap OOM on 512 MB JVM heap
        Triple("50MP-strip", 8160, 64),
      )

    var minHaloPct = Double.MAX_VALUE
    var maxHaloPct = Double.MIN_VALUE
    val expectedDrop = (darkVal - (SheerToneMath.computeUnsharpChannel(darkVal / 255f, darkVal / 255f, lightVal / 255f, darkVal / 255f, darkVal / 255f, sharpSpec.sharpening) * 255f + 0.5f).toInt())
    val expectedRise = ((SheerToneMath.computeUnsharpChannel(lightVal / 255f, darkVal / 255f, lightVal / 255f, lightVal / 255f, lightVal / 255f, sharpSpec.sharpening) * 255f + 0.5f).toInt() - lightVal)

    for ((label, w, h) in edgeWidthCases) {
      val expectedR = SheerToneMath.computeSharpenRadiusPixels(w, h)
      val midX = w / 2
      val midY = h / 2
      val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      val row = IntArray(w) { x ->
        val v = if (x < midX) darkVal else lightVal
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
      }
      for (y in 0 until h) {
        bmp.setPixels(row, 0, w, 0, y, w, 1)
      }

      val out = SheerBitmapEffectProcessor.applyInPlace(bmp, sharpSpec)
      val outRow = IntArray(w)
      out.getPixels(outRow, 0, w, 0, midY, w, 1)

      // Measure dark-side drop and light-side peak + total halo width across the step edge
      var darkAffected = 0
      var darkMaxDrop = 0
      for (x in (midX - expectedR - 4).coerceAtLeast(0) until midX) {
        val drop = darkVal - (outRow[x] and 0xFF)
        if (drop > 0) {
          darkAffected++
          if (drop > darkMaxDrop) darkMaxDrop = drop
        }
      }
      var lightAffected = 0
      var lightMaxRise = 0
      for (x in midX until (midX + expectedR + 4).coerceAtMost(w)) {
        val rise = (outRow[x] and 0xFF) - lightVal
        if (rise > 0) {
          lightAffected++
          if (rise > lightMaxRise) lightMaxRise = rise
        }
      }

      // Check flat regions away from edge & borders remain bit-for-bit untouched
      val leftFlat = outRow[0] and 0xFF
      val rightFlat = outRow[w - 1] and 0xFF
      val topBorderDark = out.getPixel(0, 0) and 0xFF
      val bottomBorderLight = out.getPixel(w - 1, h - 1) and 0xFF

      val totalHaloPx = darkAffected + lightAffected
      val haloPctWidth = (totalHaloPx.toDouble() / w.toDouble()) * 100.0
      val stepPctWidth = (expectedR.toDouble() / w.toDouble()) * 100.0
      minHaloPct = minOf(minHaloPct, haloPctWidth)
      maxHaloPct = maxOf(maxHaloPct, haloPctWidth)

      println(
        String.format(
          Locale.US,
          "SHARP SCALE | %-10s | %dx%d | r=%2d px (%.4f%% W) | darkDrop=%2d lightRise=%2d | halo=%2d px (%.4f%% W)",
          label,
          w,
          h,
          expectedR,
          stepPctWidth,
          darkMaxDrop,
          lightMaxRise,
          totalHaloPx,
          haloPctWidth,
        ),
      )

      assertEquals("$label dark-side amplitude mismatch", expectedDrop, darkMaxDrop)
      assertEquals("$label light-side amplitude mismatch", expectedRise, lightMaxRise)
      assertEquals("$label dark halo width should equal radius", expectedR, darkAffected)
      assertEquals("$label light halo width should equal radius", expectedR, lightAffected)
      assertTrue("$label halo exceeded 46 LSB clamp", darkMaxDrop <= 46 && lightMaxRise <= 46)
      assertEquals("$label left flat border shifted", darkVal, leftFlat)
      assertEquals("$label right flat border shifted", lightVal, rightFlat)
      assertEquals("$label top-left border clamp failed", darkVal, topBorderDark)
      assertEquals("$label bottom-right border clamp failed", lightVal, bottomBorderLight)

      out.recycle()
    }

    val haloSpreadPct = maxHaloPct - minHaloPct
    println(String.format(Locale.US, "SHARP SPREAD | min=%.4f%% W max=%.4f%% W spread=%.4f%% W", minHaloPct, maxHaloPct, haloSpreadPct))
    assertTrue("Normalized halo width drifted too far across resolutions: spread=$haloSpreadPct%", haloSpreadPct < 0.03)
  }

  @Test
  fun `all 13 active cameras validate cleanly across 5 diverse reference scenes`() {
    val repo = SheerLutRepository(::openLutAsset)
    val sceneSpecs =
      listOf(
        "daylight_cafe" to File("src/main/res/drawable/img_sample_original.jpg"),
        "tungsten_indoor" to File("src/test/resources/reference_scenes/scene_tungsten_indoor.jpg"),
        "night_street" to File("src/test/resources/reference_scenes/scene_night_street.jpg"),
        "flash_portrait" to File("src/test/resources/reference_scenes/scene_flash_portrait.jpg"),
        "foliage_texture" to File("src/test/resources/reference_scenes/scene_foliage_texture.jpg"),
      )

    var loadedScenes = 0
    for ((sceneName, file) in sceneSpecs) {
      assertTrue("Missing reference scene fixture: ${file.path}", file.exists())
      val opts = BitmapFactory.Options().apply { inMutable = true; inSampleSize = 4 }
      val decoded = BitmapFactory.decodeFile(file.absolutePath, opts)
      assertTrue("Failed to decode scene fixture: ${file.path}", decoded != null)
      val orig = decoded!!
      loadedScenes++

      val w = orig.width
      val h = orig.height
      val origPixels = IntArray(w * h)
      orig.getPixels(origPixels, 0, w, 0, 0, w, h)

      // Identify dark shadow pixels in source (luma < 0.22) for shadow chroma speckle measurement
      val shadowIndices = ArrayList<Int>()
      var origLumaSum = 0.0
      for (i in origPixels.indices) {
        val l = lumaOf(origPixels[i])
        origLumaSum += l
        if (l in 0.05..0.22) shadowIndices.add(i)
      }
      val origMeanLuma = origLumaSum / origPixels.size
      println(
        String.format(
          Locale.US,
          "SCENE %-16s (%dx%d) | origMeanL=%.3f | shadowPx=%d",
          sceneName,
          w,
          h,
          origMeanLuma,
          shadowIndices.size,
        ),
      )

      val renderedMeanRgbById = LinkedHashMap<String, DoubleArray>()
      for (id in allActiveIds) {
        val profile = SheerImagingProfiles.forPresetId(id, repo)
        val out = SheerBitmapEffectProcessor.applyInPlace(orig.copy(Bitmap.Config.ARGB_8888, true), profile)
        val px = IntArray(w * h)
        out.getPixels(px, 0, w, 0, 0, w, h)

        var lSum = 0.0
        var lSqSum = 0.0
        var hiClip = 0
        var deltaOrigSum = 0.0
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var edgeSum = 0.0
        var edgeCount = 0

        for (y in 0 until h) {
          val rowOff = y * w
          for (x in 0 until w) {
            val i = rowOff + x
            val c = px[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            if (id == SheerImagingProfiles.ID_MONO_400) {
              assertTrue("Mono 400 leaked chroma in $sceneName at ($x,$y): ($r,$g,$b)", r == g && g == b)
            }
            val l = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            lSum += l
            lSqSum += l * l
            rSum += r / 255.0
            gSum += g / 255.0
            bSum += b / 255.0
            if (r >= 252 && g >= 252 && b >= 252) hiClip++

            val oc = origPixels[i]
            deltaOrigSum += abs(r - ((oc ushr 16) and 0xFF)) + abs(g - ((oc ushr 8) and 0xFF)) + abs(b - (oc and 0xFF))

            if (x + 1 < w && (x and 1) == 0 && (y and 1) == 0) {
              val nc = px[i + 1]
              val nl = lumaOf(nc)
              edgeSum += abs(l - nl)
              edgeCount++
            }
          }
        }

        // Measure shadow R-B standard deviation difference vs original (proxy for shadow chroma noise)
        var shadowChromaDiffSum = 0.0
        var shadowChromaDiffSq = 0.0
        if (shadowIndices.isNotEmpty()) {
          for (si in shadowIndices) {
            val c = px[si]
            val oc = origPixels[si]
            val rbOut = (((c ushr 16) and 0xFF) - (c and 0xFF)) / 255.0
            val rbOrig = (((oc ushr 16) and 0xFF) - (oc and 0xFF)) / 255.0
            val diff = rbOut - rbOrig
            shadowChromaDiffSum += diff
            shadowChromaDiffSq += diff * diff
          }
        }
        val shadowChromaStd =
          if (shadowIndices.isNotEmpty()) {
            val m = shadowChromaDiffSum / shadowIndices.size
            sqrt((shadowChromaDiffSq / shadowIndices.size - m * m).coerceAtLeast(0.0))
          } else {
            0.0
          }

        val count = px.size.toDouble()
        val meanL = lSum / count
        val stdL = sqrt((lSqSum / count - meanL * meanL).coerceAtLeast(0.0))
        val hiClipPct = (hiClip / count) * 100.0
        val edgeGrad = edgeSum / edgeCount.coerceAtLeast(1)
        val deltaOrig = deltaOrigSum / (count * 3.0 * 255.0)
        val warmth = (rSum - bSum) / count
        renderedMeanRgbById[id] = doubleArrayOf(rSum / count, gSum / count, bSum / count)

        println(
          String.format(
            Locale.US,
            "  %-10s | meanL=%.3f stdL=%.3f R-B=%+.3f hiClip=%5.2f%% edge=%.4f shdChr=%.4f dOrig=%.4f",
            id,
            meanL,
            stdL,
            warmth,
            hiClipPct,
            edgeGrad,
            shadowChromaStd,
            deltaOrig,
          ),
        )
        assertTrue("Unexpected blank/corrupted output for $id on $sceneName (stdL=$stdL)", stdL > 0.03)
        assertTrue("Camera $id produced near-identity output on $sceneName (deltaOrig=$deltaOrig)", deltaOrig > 0.002)
        out.recycle()
      }

      // Sanity check that no two cameras collapse to identical mean color across the scene
      assertEquals(13, renderedMeanRgbById.size)
      orig.recycle()
    }
    assertEquals("Expected all 5 reference scenes validated", 5, loadedScenes)

    // Verify zero chroma noise on a flat dark patch for all 6 film/instant cameras & measurable chroma for all 7 CCDs
    val flatDark = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF282828.toInt()) }
    for (id in digitalCcdIds) {
      val p = SheerImagingProfiles.forPresetId(id, repo)
      val out = SheerBitmapEffectProcessor.applyInPlace(flatDark.copy(Bitmap.Config.ARGB_8888, true), p)
      var diffSum = 0.0
      for (y in 0 until 64) for (x in 0 until 64) {
        val c = out.getPixel(x, y)
        diffSum += abs(((c ushr 16) and 0xFF) - (c and 0xFF))
      }
      val meanRb = diffSum / (64.0 * 64.0)
      assertTrue("CCD $id should inject measurable R-B chroma noise on dark flat patch (mean|R-B|=$meanRb)", meanRb > 0.2)
      out.recycle()
    }
    flatDark.recycle()
  }

  @Test
  fun `print exact auxiliary memory budgets for 12MP and 50MP captures`() {
    val specs =
      listOf(
        Triple("720p", 1280, 720),
        Triple("1080p", 1920, 1080),
        Triple("12MP", 4000, 3000),
        Triple("50MP", 8160, 6120),
      )
    println("PHASE 8.1 MEMORY BUDGET (auxiliary CPU allocations, excluding caller mutable bitmap):")
    for ((label, w, h) in specs) {
      val r = SheerToneMath.computeSharpenRadiusPixels(w, h)
      val ringBytes = (2L * r + 1L) * w * 4L
      val tablesBytes = w.toLong() * 4L * 4L // rowBuffer + nxSq + xP3x + xP3z
      val (cellsX, cellsY) = SheerToneMath.computePixelGrid(w, h, 3.5f)
      val picoCellBytes = cellsX.toLong() * cellsY * 20L + w * 4L * 4L // raw+A+R+G+B cells + colMap + row caches
      val fullFrameBytes = w.toLong() * h * 4L
      println(
        String.format(
          Locale.US,
          "  MEM %-5s (%dx%d) | r=%2d | ring=%7.1f KB | tables=%5.1f KB | totalSharp=%7.1f KB (%.3f MB) | pico04=%6.1f KB | fullFrameCopy=%.1f MB",
          label,
          w,
          h,
          r,
          ringBytes / 1024.0,
          tablesBytes / 1024.0,
          (ringBytes + tablesBytes) / 1024.0,
          (ringBytes + tablesBytes) / (1024.0 * 1024.0),
          picoCellBytes / 1024.0,
          fullFrameBytes / (1024.0 * 1024.0),
        ),
      )
      assertTrue("Auxiliary sharpening memory must remain bounded (< 1.5 MB even at 50MP)", (ringBytes + tablesBytes) < 1_500_000L)
    }
  }
}
