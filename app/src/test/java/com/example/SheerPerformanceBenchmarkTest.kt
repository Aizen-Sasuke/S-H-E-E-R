package com.example

import android.app.Application
import android.graphics.Bitmap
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
import kotlin.system.measureNanoTime
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Repeatable JVM/Robolectric benchmark and correctness guard for SHEER's CPU imaging pipeline.
 * Prints median timings and allocation metrics to stdout for before/after comparison.
 * Does NOT assert brittle wall-clock thresholds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SheerPerformanceBenchmarkTest {

  private fun openLutAsset(path: String) =
    runCatching {
        ApplicationProvider.getApplicationContext<Application>().assets.open(path)
      }
      .getOrElse {
        File("src/main/assets/$path").inputStream()
      }

  private fun buildSyntheticBitmap(width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val row = IntArray(width)
    for (y in 0 until height) {
      val gy = (y * 255) / (height - 1).coerceAtLeast(1)
      val yBand = (y / 32) and 1
      for (x in 0 until width) {
        val rx = (x * 255) / (width - 1).coerceAtLeast(1)
        val b = (((x + y) * 127) / (width + height).coerceAtLeast(1) + yBand * 64) and 0xFF
        row[x] = (0xFF shl 24) or (rx shl 16) or (gy shl 8) or b
      }
      bitmap.setPixels(row, 0, width, 0, y, width, 1)
    }
    return bitmap
  }

  private fun medianMs(samplesNanos: List<Long>): Double {
    val sorted = samplesNanos.sorted()
    val mid = sorted.size / 2
    val nanos = if (sorted.size % 2 == 1) sorted[mid].toDouble() else (sorted[mid - 1] + sorted[mid]) / 2.0
    return nanos / 1_000_000.0
  }

  private fun benchmarkProfile(
    label: String,
    profile: ImagingProfileSpec,
    width: Int,
    height: Int,
    immutableInput: Boolean = false,
    warmupRuns: Int = 1,
    measuredRuns: Int = 3,
  ) {
    val base = buildSyntheticBitmap(width, height)
    val inputTemplate =
      if (immutableInput) {
        val copy = base.copy(Bitmap.Config.ARGB_8888, false)
        base.recycle()
        copy
      } else {
        base
      }

    var copiedCount = 0
    try {
      repeat(warmupRuns) {
        val src = inputTemplate.copy(Bitmap.Config.ARGB_8888, !immutableInput)
        val out = SheerBitmapEffectProcessor.applyInPlace(src, profile)
        if (out !== src) src.recycle()
        out.recycle()
      }

      val rt = Runtime.getRuntime()
      val times = ArrayList<Long>(measuredRuns)
      val heapDeltasMb = ArrayList<Double>(measuredRuns)

      repeat(measuredRuns) {
        val src = inputTemplate.copy(Bitmap.Config.ARGB_8888, !immutableInput)
        System.gc()
        val beforeBytes = rt.totalMemory() - rt.freeMemory()
        var out: Bitmap? = null
        val elapsed = measureNanoTime {
          out = SheerBitmapEffectProcessor.applyInPlace(src, profile)
        }
        val afterBytes = rt.totalMemory() - rt.freeMemory()
        val result = out!!
        if (result !== src) {
          copiedCount++
          src.recycle()
        }
        result.recycle()
        times.add(elapsed)
        heapDeltasMb.add((afterBytes - beforeBytes) / (1024.0 * 1024.0))
      }

      val medMs = medianMs(times)
      val minMs = times.minOrNull()!! / 1_000_000.0
      val maxMs = times.maxOrNull()!! / 1_000_000.0
      val medHeapDelta = heapDeltasMb.sorted()[heapDeltasMb.size / 2]
      val mp = (width.toLong() * height.toLong()) / 1_000_000.0
      println(
        String.format(
          Locale.US,
          "BENCH %-36s | %dx%d (%.1f MP) | med=%8.2f ms (min=%.2f, max=%.2f) | heapDelta=%+6.2f MB | copied=%d/%d",
          label,
          width,
          height,
          mp,
          medMs,
          minMs,
          maxMs,
          medHeapDelta,
          copiedCount,
          measuredRuns,
        ),
      )
      assertTrue("Expected positive timing for $label", medMs >= 0.0)
    } finally {
      inputTemplate.recycle()
    }
  }

  @Test
  fun runImagingPipelineBenchmark() {
    val rt = Runtime.getRuntime()
    println(
      String.format(
        Locale.US,
        "BENCH ENV | java=%s | arch=%s | cpus=%d | maxHeap=%.0f MB",
        System.getProperty("java.version"),
        System.getProperty("os.arch"),
        rt.availableProcessors(),
        rt.maxMemory() / (1024.0 * 1024.0),
      ),
    )

    // 1. Cold .cube LUT parse benchmark (33^3, ~948 KB)
    val lutParseTimes = ArrayList<Long>(3)
    var parsedSize = 0
    repeat(1) {
      openLutAsset(SheerImagingProfiles.LUT_ASSET_NOKIA).use { CubeLutParser.parse(it) }
    }
    repeat(3) {
      val nanos = measureNanoTime {
        val lut = openLutAsset(SheerImagingProfiles.LUT_ASSET_NOKIA).use { CubeLutParser.parse(it) }
        parsedSize = lut.size
      }
      lutParseTimes.add(nanos)
    }
    println(
      String.format(
        Locale.US,
        "BENCH %-36s | size=%d^3 | med=%8.2f ms",
        "CubeLutParser.parse(nokia.cube)",
        parsedSize,
        medianMs(lutParseTimes),
      ),
    )

    val repo = SheerLutRepository(::openLutAsset)
    val nokia = SheerImagingProfiles.forPresetId(SheerImagingProfiles.ID_NOKIA, repo)
    val june = SheerImagingProfiles.forPresetId(SheerImagingProfiles.ID_JUNE, repo)
    val pico04 = SheerImagingProfiles.forPresetId(SheerImagingProfiles.ID_PICO_04, repo)
    val mono400 = SheerImagingProfiles.Mono400

    val (cells12x, cells12y) = SheerToneMath.computePixelGrid(4000, 3000, pico04.pixelScale)
    println(
      String.format(
        Locale.US,
        "BENCH INFO | Pico 04 grid at 4000x3000 (12 MP) = %dx%d (%d cells vs %d pixels)",
        cells12x,
        cells12y,
        cells12x * cells12y,
        4000 * 3000,
      ),
    )

    // 2. LUT atlas RGBA packing benchmark (camera switch GL upload prep)
    val nokiaLut = nokia.lut!!.lut
    val packTimes = ArrayList<Long>(5)
    repeat(2) { nokiaLut.toRgbaByteBuffer() }
    repeat(5) {
      packTimes.add(measureNanoTime { nokiaLut.toRgbaByteBuffer() })
    }
    println(
      String.format(
        Locale.US,
        "BENCH %-36s | %dx%d | med=%8.2f ms",
        "CubeLut.toRgbaByteBuffer(nokia)",
        nokiaLut.atlasWidth,
        nokiaLut.atlasHeight,
        medianMs(packTimes),
      ),
    )

    // 3. Isolated per-stage benchmarks (same bitmap, warmup=1, measured=3) at 1080p (1920x1080)
    val baseLutOnly = june.copy(sensorNoiseAmount = 0f, chromaNoiseAmount = 0f, sharpening = 0f)
    val lumaNoiseOnly = ImagingProfileSpec(id = "bench_luma", displayName = "LumaOnly", isProcessingEnabled = true, sensorNoiseAmount = 0.025f, shadowNoiseBoost = 0.65f)
    val chromaNoiseOnly = ImagingProfileSpec(id = "bench_chroma", displayName = "ChromaOnly", isProcessingEnabled = true, chromaNoiseAmount = 0.015f)
    val sharpeningOnly = ImagingProfileSpec(id = "bench_sharp", displayName = "SharpOnly", isProcessingEnabled = true, sharpening = 0.28f)

    benchmarkProfile("ISO Base LUT+tone (1080p)", baseLutOnly, 1920, 1080, warmupRuns = 2, measuredRuns = 5)
    benchmarkProfile("ISO Luma noise only (1080p)", lumaNoiseOnly, 1920, 1080, warmupRuns = 2, measuredRuns = 5)
    benchmarkProfile("ISO Chroma noise only (1080p)", chromaNoiseOnly, 1920, 1080, warmupRuns = 2, measuredRuns = 5)
    benchmarkProfile("ISO Sharpening only (1080p)", sharpeningOnly, 1920, 1080, warmupRuns = 2, measuredRuns = 5)

    // 4. Combined camera profiles at 1080p (1920x1080 = 2.07 MP)
    benchmarkProfile("Nokia (mutable)", nokia, 1920, 1080, immutableInput = false, warmupRuns = 2, measuredRuns = 5)
    benchmarkProfile("June (mutable)", june, 1920, 1080, immutableInput = false, warmupRuns = 2, measuredRuns = 5)
    benchmarkProfile("June (immutable decode)", june, 1920, 1080, immutableInput = true, warmupRuns = 2, measuredRuns = 5)
    benchmarkProfile("Mono 400 (mutable)", mono400, 1920, 1080, immutableInput = false, warmupRuns = 2, measuredRuns = 5)
    benchmarkProfile("Pico 04 (mutable)", pico04, 1920, 1080, immutableInput = false, warmupRuns = 2, measuredRuns = 5)

    // 5. High-res 12 MP (4000x3000) isolated + combined when heap allows (>= 512 MB max)
    if (rt.maxMemory() >= 512L * 1024L * 1024L) {
      benchmarkProfile("ISO Base LUT+tone (12MP)", baseLutOnly, 4000, 3000)
      benchmarkProfile("ISO Luma noise only (12MP)", lumaNoiseOnly, 4000, 3000)
      benchmarkProfile("ISO Chroma noise only (12MP)", chromaNoiseOnly, 4000, 3000)
      benchmarkProfile("ISO Sharpening only (12MP)", sharpeningOnly, 4000, 3000)
      benchmarkProfile("June (12MP mutable)", june, 4000, 3000, immutableInput = false, warmupRuns = 1, measuredRuns = 3)
      benchmarkProfile("Pico 04 (12MP mutable)", pico04, 4000, 3000, immutableInput = false, warmupRuns = 1, measuredRuns = 3)
      // Verify no accidental mismatch with reference point samples (exact 0-LSB parity)
      val sample = buildSyntheticBitmap(160, 120)
      val out = SheerBitmapEffectProcessor.applyInPlace(sample.copy(Bitmap.Config.ARGB_8888, true), nokia)
      val rPxRadius = SheerToneMath.computeSharpenRadiusPixels(160, 120)
      val cPx = sample.getPixel(80, 60)
      val lPx = sample.getPixel(80 - rPxRadius, 60)
      val rPx = sample.getPixel(80 + rPxRadius, 60)
      val uPx = sample.getPixel(80, 60 - rPxRadius)
      val dPx = sample.getPixel(80, 60 + rPxRadius)
      val sr = SheerToneMath.computeUnsharpChannel(((cPx ushr 16) and 0xFF) / 255f, ((lPx ushr 16) and 0xFF) / 255f, ((rPx ushr 16) and 0xFF) / 255f, ((uPx ushr 16) and 0xFF) / 255f, ((dPx ushr 16) and 0xFF) / 255f, nokia.sharpening)
      val sg = SheerToneMath.computeUnsharpChannel(((cPx ushr 8) and 0xFF) / 255f, ((lPx ushr 8) and 0xFF) / 255f, ((rPx ushr 8) and 0xFF) / 255f, ((uPx ushr 8) and 0xFF) / 255f, ((dPx ushr 8) and 0xFF) / 255f, nokia.sharpening)
      val sb = SheerToneMath.computeUnsharpChannel((cPx and 0xFF) / 255f, (lPx and 0xFF) / 255f, (rPx and 0xFF) / 255f, (uPx and 0xFF) / 255f, (dPx and 0xFF) / 255f, nokia.sharpening)
      val expRgb = FloatArray(3)
      SheerToneMath.processRgbInto(sr, sg, sb, 80, 60, nokia, expRgb, 160, 120)
      val expectedCenter =
        (0xFF shl 24) or
          ((expRgb[0] * 255f + 0.5f).toInt().coerceIn(0, 255) shl 16) or
          ((expRgb[1] * 255f + 0.5f).toInt().coerceIn(0, 255) shl 8) or
          (expRgb[2] * 255f + 0.5f).toInt().coerceIn(0, 255)
      val actualCenter = out.getPixel(80, 60)
      val diffR = abs(((actualCenter ushr 16) and 0xFF) - ((expectedCenter ushr 16) and 0xFF))
      val diffG = abs(((actualCenter ushr 8) and 0xFF) - ((expectedCenter ushr 8) and 0xFF))
      val diffB = abs((actualCenter and 0xFF) - (expectedCenter and 0xFF))
      sample.recycle()
      out.recycle()
      assertTrue("Center pixel drifted: dR=$diffR dG=$diffG dB=$diffB", maxOf(diffR, diffG, diffB) == 0)
    } else {
      println("BENCH SKIP | 12 MP benchmark skipped due to maxHeap < 512 MB")
    }
  }
}
