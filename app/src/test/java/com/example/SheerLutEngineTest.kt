package com.example

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.example.camera.SheerImageProcessor
import com.example.imaging.CubeLut
import com.example.imaging.CubeLutParser
import com.example.imaging.CubeLutValidationException
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.LutGradeSpec
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerGlPreviewProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerToneMath
import com.example.model.AspectRatioOption
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerLutEngineTest {

  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun `cube parser loads valid 3D cube with title comments and custom domain`() {
    val cubeText =
      """
      # Header comment
      TITLE "Warm Film Test"
      DOMAIN_MIN 0.1 0.1 0.1
      DOMAIN_MAX 0.9 0.9 0.9
      LUT_3D_SIZE 2

      0.0 0.0 0.0
      1.0 0.1 0.0
      0.1 1.0 0.0
      1.0 1.0 0.1
      0.0 0.0 0.9
      1.0 0.1 0.9
      0.1 1.0 0.9
      1.0 1.0 1.0
      """.trimIndent()

    val lut = CubeLutParser.parse(cubeText)
    assertEquals("Warm Film Test", lut.title)
    assertEquals(2, lut.size)
    assertEquals(0.1f, lut.domainMin[0], 0.0001f)
    assertEquals(0.9f, lut.domainMax[2], 0.0001f)
    assertEquals(2, lut.gridCols)
    assertEquals(1, lut.gridRows)
    assertEquals(4, lut.atlasWidth)
    assertEquals(2, lut.atlasHeight)

    // Inputs below/at DOMAIN_MIN clamp to (0,0,0) corner
    val out = FloatArray(3)
    lut.sampleInto(0.05f, 0.1f, 0.1f, out)
    assertEquals(0.0f, out[0], 0.0001f)
    assertEquals(0.0f, out[1], 0.0001f)
    assertEquals(0.0f, out[2], 0.0001f)

    // Midpoint of [0.1, 0.9] is 0.5 -> normalized (0.5, 0.5, 0.5)
    lut.sampleInto(0.5f, 0.5f, 0.5f, out)
    assertEquals(0.525f, out[0], 0.001f)
    assertEquals(0.525f, out[1], 0.001f)
    assertEquals(0.475f, out[2], 0.001f)
  }

  @Test
  fun `cube parser rejects invalid dimensions malformed data and 1D luts gracefully`() {
    val invalidInputs =
      listOf(
        // Missing LUT_3D_SIZE
        "0.0 0.0 0.0",
        // Unsupported 1D LUT
        "LUT_1D_SIZE 4\n0.0 0.0 0.0",
        // Out of range small
        "LUT_3D_SIZE 1\n0.0 0.0 0.0",
        // Out of range huge
        "LUT_3D_SIZE 128",
        // Duplicate header
        "LUT_3D_SIZE 2\nLUT_3D_SIZE 2",
        // Wrong row count (too few)
        "LUT_3D_SIZE 2\n0.0 0.0 0.0\n1.0 1.0 1.0",
        // Wrong row count (too many)
        buildString {
          appendLine("LUT_3D_SIZE 2")
          repeat(9) { appendLine("0.0 0.0 0.0") }
        },
        // Non-finite entry
        buildString {
          appendLine("LUT_3D_SIZE 2")
          appendLine("NaN 0.0 0.0")
          repeat(7) { appendLine("0.0 0.0 0.0") }
        },
        // Invalid domain min >= max
        buildString {
          appendLine("LUT_3D_SIZE 2")
          appendLine("DOMAIN_MIN 1.0 0.0 0.0")
          appendLine("DOMAIN_MAX 0.5 1.0 1.0")
          repeat(8) { appendLine("0.0 0.0 0.0") }
        },
        // Bad triplet count
        "LUT_3D_SIZE 2\n0.0 0.0",
      )

    invalidInputs.forEach { bad ->
      assertNull("parseOrNull should return null for malformed LUT:\n$bad", CubeLutParser.parseOrNull(bad))
      val thrown = runCatching { CubeLutParser.parse(bad) }.exceptionOrNull()
      assertTrue(
        "Expected CubeLutValidationException for:\n$bad (was $thrown)",
        thrown is CubeLutValidationException,
      )
    }
  }

  @Test
  fun `trilinear interpolation matches exact analytical midpoint across RGB cube`() {
    // 2x2x2 cube with distinct non-symmetric corner outputs
    val cubeText =
      """
      LUT_3D_SIZE 2
      0.0 0.0 0.0
      0.8 0.0 0.0
      0.0 0.6 0.0
      0.8 0.6 0.2
      0.0 0.0 1.0
      0.8 0.2 1.0
      0.2 0.8 1.0
      1.0 1.0 1.0
      """.trimIndent()
    val lut = CubeLutParser.parse(cubeText)
    val out = FloatArray(3)

    // Edge midpoint along R (r=0.5, g=0, b=0): average of (0,0,0) and (0.8,0,0) -> (0.4, 0, 0)
    lut.sampleInto(0.5f, 0f, 0f, out)
    assertEquals(0.4f, out[0], 0.0001f)
    assertEquals(0.0f, out[1], 0.0001f)
    assertEquals(0.0f, out[2], 0.0001f)

    // Interior sample (r=0.25, g=0.5, b=0.75)
    // b=0 face at (0.25, 0.5):
    //   c00=(0,0,0)->(0.8,0,0)@0.25 = (0.2, 0, 0)
    //   c10=(0,0.6,0)->(0.8,0.6,0.2)@0.25 = (0.2, 0.6, 0.05)
    //   avg@0.5 = (0.2, 0.3, 0.025)
    // b=1 face at (0.25, 0.5):
    //   c01=(0,0,1)->(0.8,0.2,1)@0.25 = (0.2, 0.05, 1.0)
    //   c11=(0.2,0.8,1)->(1,1,1)@0.25 = (0.4, 0.85, 1.0)
    //   avg@0.5 = (0.3, 0.45, 1.0)
    // blend along b=0.75 -> 0.25*(0.2,0.3,0.025) + 0.75*(0.3,0.45,1.0) = (0.275, 0.4125, 0.75625)
    lut.sampleInto(0.25f, 0.5f, 0.75f, out)
    assertEquals(0.275f, out[0], 0.0001f)
    assertEquals(0.4125f, out[1], 0.0001f)
    assertEquals(0.75625f, out[2], 0.0001f)
  }

  @Test
  fun `fromCube3D matches Media3 SingleColorLut indexing convention`() {
    val cube =
      Array(2) { r ->
        Array(2) { g ->
          IntArray(2) { b ->
            Color.rgb(
              if (r == 1) 200 else 20,
              if (g == 1) 180 else 40,
              if (b == 1) 240 else 10,
            )
          }
        }
      }
    val lut = CubeLut.fromCube3D(cube, title = "FromMedia3Style")
    val out = FloatArray(3)
    lut.sampleInto(1f, 0f, 1f, out)
    assertEquals(200f / 255f, out[0], 0.001f)
    assertEquals(40f / 255f, out[1], 0.001f)
    assertEquals(240f / 255f, out[2], 0.001f)
  }

  @Test
  fun `identity cube LUT preserves colors across SheerToneMath and bitmap processing`() {
    val identityLut = CubeLut.identity(size = 17)
    val zeroIntensityProfile =
      ImagingProfileSpec(
        id = "lut_zero",
        displayName = "LUT Zero",
        isProcessingEnabled = true,
        lut = LutGradeSpec(identityLut, intensity = 0.0f),
      )
    assertTrue("0 intensity LUT should count as identity", zeroIntensityProfile.isIdentity)

    val activeIdentityProfile =
      ImagingProfileSpec(
        id = "lut_identity",
        displayName = "LUT Identity",
        isProcessingEnabled = true,
        lut = LutGradeSpec(identityLut, intensity = 1.0f),
      )
    assertFalse("Enabled active LUT profile marks isIdentity false", activeIdentityProfile.isIdentity)

    val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    val sampleColors =
      listOf(
        Color.rgb(255, 0, 0),
        Color.rgb(0, 255, 0),
        Color.rgb(0, 0, 255),
        Color.rgb(210, 145, 88),
        Color.rgb(32, 64, 192),
        Color.rgb(128, 128, 128),
      )
    sampleColors.forEachIndexed { idx, color -> bitmap.setPixel(idx, 0, color) }

    val processed = SheerBitmapEffectProcessor.applyInPlace(bitmap, activeIdentityProfile)
    sampleColors.forEachIndexed { idx, expected ->
      val actual = processed.getPixel(idx, 0)
      assertTrue(
        "Identity LUT should preserve color within 1 LSB ($expected vs $actual)",
        kotlin.math.abs(Color.red(expected) - Color.red(actual)) <= 1 &&
          kotlin.math.abs(Color.green(expected) - Color.green(actual)) <= 1 &&
          kotlin.math.abs(Color.blue(expected) - Color.blue(actual)) <= 1,
      )
    }
    bitmap.recycle()
  }

  @Test
  fun `monochrome cube LUT converts captured JPEG to monochrome while leaving SH-02 intact`() {
    val size = 9
    val monoLut =
      buildCustomLut(size = size, title = "Mono LUT") { r, g, b ->
        val luma = (0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 1f)
        Triple(luma, luma, luma)
      }
    val monoLutProfile =
      ImagingProfileSpec(
        id = "test_mono_lut",
        displayName = "Test Mono LUT",
        isProcessingEnabled = true,
        lut = LutGradeSpec(monoLut, intensity = 1.0f),
      )

    val srcBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
    for (y in 0 until 64) {
      for (x in 0 until 64) {
        srcBitmap.setPixel(x, y, Color.rgb((x * 3).coerceIn(20, 230), 60, (240 - y * 3).coerceIn(20, 230)))
      }
    }
    val sourceJpeg = tempFolder.newFile("src_mono_lut.jpg")
    FileOutputStream(sourceJpeg).use { srcBitmap.compress(Bitmap.CompressFormat.JPEG, 96, it) }
    srcBitmap.recycle()

    val outJpeg = tempFolder.newFile("out_mono_lut.jpg")
    val result =
      SheerImageProcessor.processCapturedJpeg(
        sourceFile = sourceJpeg,
        outputFile = outJpeg,
        aspectRatioOption = AspectRatioOption.RATIO_1_1,
        imagingProfile = monoLutProfile,
        profileLabel = "SHEER Mono LUT Test",
      )
    assertTrue(result.wasProfileProcessed)
    val decoded = BitmapFactory.decodeFile(outJpeg.absolutePath)
    assertNotNull(decoded)
    for (coord in listOf(12, 32, 50)) {
      val p = decoded.getPixel(coord, coord)
      assertTrue(kotlin.math.abs(Color.red(p) - Color.green(p)) <= 2)
      assertTrue(kotlin.math.abs(Color.green(p) - Color.blue(p)) <= 2)
    }
    decoded.recycle()

    // Verify SH-02 Mono 400 behavior remains unchanged
    val (mr, mg, mb) = SheerToneMath.processRgbNormalized(0.76f, 0.56f, 0.44f, 5, 7, SheerImagingProfiles.Mono400)
    assertEquals(mr, mg, 0.0001f)
    assertEquals(mg, mb, 0.0001f)
  }

  @Test
  fun `warm color LUT shifts captured JPEG tones and partial intensity blends linearly`() {
    val warmLut =
      buildCustomLut(size = 17, title = "Warm Shift") { r, g, b ->
        Triple(
          (r * 1.15f + 0.04f).coerceIn(0f, 1f),
          (g * 1.02f).coerceIn(0f, 1f),
          (b * 0.80f).coerceIn(0f, 1f),
        )
      }
    val halfProfile =
      ImagingProfileSpec(
        id = "warm_half",
        displayName = "Warm 50%",
        isProcessingEnabled = true,
        lut = LutGradeSpec(warmLut, intensity = 0.5f),
      )
    val fullProfile =
      ImagingProfileSpec(
        id = "warm_full",
        displayName = "Warm 100%",
        isProcessingEnabled = true,
        lut = LutGradeSpec(warmLut, intensity = 1.0f),
      )

    val (rFull, gFull, bFull) = SheerToneMath.processRgbNormalized(0.5f, 0.5f, 0.5f, 0, 0, fullProfile)
    val (rHalf, gHalf, bHalf) = SheerToneMath.processRgbNormalized(0.5f, 0.5f, 0.5f, 0, 0, halfProfile)
    assertTrue("Warm LUT should boost red above green and blue", rFull > gFull && gFull > bFull)
    assertEquals((0.5f + rFull) * 0.5f, rHalf, 0.001f)
    assertEquals((0.5f + gFull) * 0.5f, gHalf, 0.001f)
    assertEquals((0.5f + bFull) * 0.5f, bHalf, 0.001f)

    // Full JPEG export test
    val bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.rgb(128, 128, 128))
    val srcFile = tempFolder.newFile("neutral_gray.jpg")
    FileOutputStream(srcFile).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 98, it) }
    bitmap.recycle()

    val warmFile = tempFolder.newFile("warm_gray.jpg")
    SheerImageProcessor.processCapturedJpeg(
      sourceFile = srcFile,
      outputFile = warmFile,
      aspectRatioOption = AspectRatioOption.RATIO_4_3,
      imagingProfile = fullProfile,
    )
    val outBitmap = BitmapFactory.decodeFile(warmFile.absolutePath)
    val center = outBitmap.getPixel(20, 15)
    assertTrue(
      "Warm LUT JPEG pixel should be warmer (R=${Color.red(center)}, B=${Color.blue(center)})",
      Color.red(center) > Color.green(center) && Color.green(center) > Color.blue(center),
    )
    outBitmap.recycle()
  }

  @Test
  fun `packed 2D GPU atlas texture matches CPU trilinear sampling within RGBA8 quantization`() {
    val luts =
      listOf(
        CubeLut.identity(size = 17),
        buildCustomLut(size = 17, title = "Warm Filmic 17") { r, g, b ->
          Triple(
            (r * 1.12f + 0.03f * g).coerceIn(0f, 1f),
            (g * 0.98f + 0.02f * r).coerceIn(0f, 1f),
            (b * 0.85f + 0.04f * (1f - r)).coerceIn(0f, 1f),
          )
        },
        buildCustomLut(size = 33, title = "Cool Contrast 33") { r, g, b ->
          Triple(
            (r * 0.92f).coerceIn(0f, 1f),
            (g * 1.00f).coerceIn(0f, 1f),
            (b * 1.08f + 0.03f).coerceIn(0f, 1f),
          )
        },
      )

    val cpuOut = FloatArray(3)
    val gpuOut = FloatArray(3)
    val samples = listOf(0.0f, 0.13f, 0.25f, 0.48f, 0.67f, 0.85f, 1.0f)

    luts.forEach { lut ->
      val atlasBuffer = lut.toRgbaByteBuffer()
      for (r in samples) {
        for (g in samples) {
          for (b in samples) {
            lut.sampleInto(r, g, b, cpuOut)
            sampleAtlasLikeGlsl(lut, atlasBuffer, r, g, b, gpuOut)
            assertEquals("R mismatch for ${lut.title} ($r,$g,$b)", cpuOut[0], gpuOut[0], 0.008f)
            assertEquals("G mismatch for ${lut.title} ($r,$g,$b)", cpuOut[1], gpuOut[1], 0.008f)
            assertEquals("B mismatch for ${lut.title} ($r,$g,$b)", cpuOut[2], gpuOut[2], 0.008f)
          }
        }
      }
    }
  }

  @Test
  fun `preview processor accepts live LUT profile switching without error`() {
    val errors = mutableListOf<Throwable>()
    val processor =
      SheerGlPreviewProcessor(
        initialProfile = SheerImagingProfiles.Neutral,
        onProcessingError = { errors.add(it) },
      )
    val customLut =
      buildCustomLut(size = 9, title = "Preview LUT") { r, g, b ->
        Triple(r, (g * 0.9f).coerceIn(0f, 1f), (b * 0.8f).coerceIn(0f, 1f))
      }
    val lutProfile =
      ImagingProfileSpec(
        id = "preview_lut",
        displayName = "Preview LUT",
        isProcessingEnabled = true,
        lut = LutGradeSpec(customLut, intensity = 0.8f),
      )

    assertTrue(processor.isActiveAndHealthy())
    processor.updateProfile(lutProfile)
    assertEquals("preview_lut", processor.activeProfile().id)
    assertEquals(customLut, processor.activeProfile().lut?.lut)

    processor.updateProfile(SheerImagingProfiles.Mono400)
    assertEquals("sh_02", processor.activeProfile().id)

    processor.updateProfile(SheerImagingProfiles.Neutral)
    assertTrue(processor.activeProfile().isIdentity)

    assertTrue(errors.isEmpty())
    processor.release()
  }

  private fun buildCustomLut(
    size: Int,
    title: String,
    transform: (Float, Float, Float) -> Triple<Float, Float, Float>,
  ): CubeLut {
    val data = FloatArray(size * size * size * 3)
    val scale = 1.0f / (size - 1)
    var idx = 0
    for (b in 0 until size) {
      val fb = b * scale
      for (g in 0 until size) {
        val fg = g * scale
        for (r in 0 until size) {
          val (or, og, ob) = transform(r * scale, fg, fb)
          data[idx++] = or
          data[idx++] = og
          data[idx++] = ob
        }
      }
    }
    return CubeLut(title = title, size = size, rgbData = data)
  }

  /**
   * Mirrors `sampleLut3D` in SheerGlPreviewProcessor.FRAGMENT_SHADER, reading RGBA8 bytes
   * from `lut.toRgbaByteBuffer()` and performing OpenGL ES `GL_LINEAR` 2D bilinear fetches
   * on the two blue slice tiles followed by `mix(col0, col1, sliceFrac)`.
   */
  private fun sampleAtlasLikeGlsl(
    lut: CubeLut,
    atlas: ByteBuffer,
    r: Float,
    g: Float,
    b: Float,
    outRgb: FloatArray,
  ) {
    val nr = ((r - lut.domainMin[0]) * lut.domainInvRange[0]).coerceIn(0f, 1f)
    val ng = ((g - lut.domainMin[1]) * lut.domainInvRange[1]).coerceIn(0f, 1f)
    val nb = ((b - lut.domainMin[2]) * lut.domainInvRange[2]).coerceIn(0f, 1f)

    val maxIndex = (lut.size - 1).toFloat()
    val blueCoord = nb * maxIndex
    val slice0 = floor(blueCoord)
    val slice1 = min(slice0 + 1f, maxIndex)
    val sliceFrac = blueCoord - slice0

    val cols = lut.gridCols.toFloat()
    val q0x = slice0 % cols
    val q0y = floor(slice0 / cols)
    val q1x = slice1 % cols
    val q1y = floor(slice1 / cols)

    val u0 = (q0x * lut.size + 0.5f + nr * maxIndex) / lut.atlasWidth.toFloat()
    val v0 = (q0y * lut.size + 0.5f + ng * maxIndex) / lut.atlasHeight.toFloat()
    val u1 = (q1x * lut.size + 0.5f + nr * maxIndex) / lut.atlasWidth.toFloat()
    val v1 = (q1y * lut.size + 0.5f + ng * maxIndex) / lut.atlasHeight.toFloat()

    val c0 = sampleTexture2DLinear(atlas, lut.atlasWidth, lut.atlasHeight, u0, v0)
    val c1 = sampleTexture2DLinear(atlas, lut.atlasWidth, lut.atlasHeight, u1, v1)
    for (i in 0..2) {
      outRgb[i] = (c0[i] + (c1[i] - c0[i]) * sliceFrac).coerceIn(0f, 1f)
    }
  }

  private fun sampleTexture2DLinear(
    atlas: ByteBuffer,
    width: Int,
    height: Int,
    u: Float,
    v: Float,
  ): FloatArray {
    val tx = u.coerceIn(0f, 1f) * width - 0.5f
    val ty = v.coerceIn(0f, 1f) * height - 0.5f
    val x0 = floor(tx).toInt().coerceIn(0, width - 1)
    val y0 = floor(ty).toInt().coerceIn(0, height - 1)
    val x1 = (x0 + 1).coerceIn(0, width - 1)
    val y1 = (y0 + 1).coerceIn(0, height - 1)
    val fx = (tx - floor(tx)).coerceIn(0f, 1f)
    val fy = (ty - floor(ty)).coerceIn(0f, 1f)

    fun readTexel(x: Int, y: Int, ch: Int): Float {
      val idx = ((y * width) + x) * 4 + ch
      return (atlas.get(idx).toInt() and 0xFF) / 255.0f
    }

    return FloatArray(3) { ch ->
      val p00 = readTexel(x0, y0, ch)
      val p10 = readTexel(x1, y0, ch)
      val p01 = readTexel(x0, y1, ch)
      val p11 = readTexel(x1, y1, ch)
      val top = p00 + (p10 - p00) * fx
      val bot = p01 + (p11 - p01) * fx
      top + (bot - top) * fy
    }
  }
}
