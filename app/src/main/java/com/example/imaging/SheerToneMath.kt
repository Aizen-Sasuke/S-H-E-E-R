package com.example.imaging

import kotlin.math.abs
import kotlin.math.sin

/**
 * Shared tone, monochrome luminance, highlight-shoulder, shadow-toe, and sensor-texture math.
 * Matches the GLSL fragment shader pipeline used in SheerGlPreviewProcessor.
 */
object SheerToneMath {

  private const val CONTRAST_PIVOT = 0.48f
  private const val SHADOW_TOE_THRESHOLD = 0.20f
  private const val SHADOW_TOE_STRENGTH = 1.50f
  private const val HIGHLIGHT_SHOULDER_THRESHOLD = 0.65f
  const val REFERENCE_PIXEL_LONG_EDGE = 900.0f
  private const val MIN_PIXEL_CELLS = 16

  // Shared 5-tap cross unsharp mask constants (matching GLSL FRAGMENT_SHADER).
  const val SHARPEN_GAIN = 0.90f
  const val SHARPEN_DELTA_CLAMP = 0.18f

  // Deterministic chroma noise coordinate offsets (matching GLSL FRAGMENT_SHADER).
  const val CHROMA_R_OFFSET_X = 37.0f
  const val CHROMA_R_OFFSET_Y = 17.0f
  const val CHROMA_B_OFFSET_X = 13.0f
  const val CHROMA_B_OFFSET_Y = 61.0f
  const val CHROMA_GREEN_COUNTER = -0.35f

  /**
   * Computes a resolution-independent pixelation grid (cellsX, cellsY) so preview and
   * full-resolution captures produce perceptually identical block density across 720p, 1080p,
   * 12MP, and 50MP sensors.
   */
  fun computePixelGrid(
    width: Int,
    height: Int,
    pixelScale: Float,
  ): Pair<Int, Int> {
    if (width <= 1 || height <= 1 || !pixelScale.isFinite() || pixelScale <= 1.01f) {
      return width.coerceAtLeast(1) to height.coerceAtLeast(1)
    }
    val longEdge = maxOf(width, height).toFloat()
    val targetLongCells =
      if (longEdge >= REFERENCE_PIXEL_LONG_EDGE) {
        (REFERENCE_PIXEL_LONG_EDGE / pixelScale).coerceAtLeast(MIN_PIXEL_CELLS.toFloat())
      } else {
        (longEdge / pixelScale).coerceAtLeast(minOf(MIN_PIXEL_CELLS.toFloat(), longEdge))
      }
    val scale = (longEdge / targetLongCells).coerceAtLeast(1.0f)
    val minCellsX = minOf(MIN_PIXEL_CELLS, width)
    val minCellsY = minOf(MIN_PIXEL_CELLS, height)
    val cellsX = kotlin.math.round(width / scale).toInt().coerceIn(minCellsX, width)
    val cellsY = kotlin.math.round(height / scale).toInt().coerceIn(minCellsY, height)
    return cellsX to cellsY
  }

  /**
   * Maps a pixel coordinate's center `(coord + 0.5) / extent` to its zero-based cell index,
   * matching GLSL `clamp(floor(vTexCoord * cellCount), 0.0, cellCount - 1.0)`.
   */
  fun computeCellIndex(
    coord: Int,
    extent: Int,
    cellCount: Int,
  ): Int {
    if (extent <= 1 || cellCount <= 1) return 0
    val normalized = (coord + 0.5f) / extent.toFloat()
    return kotlin.math.floor(normalized * cellCount.toFloat())
      .toInt()
      .coerceIn(0, cellCount - 1)
  }

  /**
   * Normalized cell-center coordinate `(cellIndex + 0.5) / cellCount`,
   * matching GLSL `(cellIndex + 0.5) / cellCount`.
   */
  fun computeCellCenterUv(
    cellIndex: Int,
    cellCount: Int,
  ): Float {
    val safeCount = cellCount.coerceAtLeast(1)
    val clampedIndex = cellIndex.coerceIn(0, safeCount - 1)
    return (clampedIndex + 0.5f) / safeCount.toFloat()
  }

  /**
   * 1D sample indices and blend fraction matching OpenGL ES `GL_LINEAR` with `GL_CLAMP_TO_EDGE`
   * (where texel `i` center sits at `(i + 0.5) / extent`).
   */
  data class BilinearTap1D(
    val i0: Int,
    val i1: Int,
    val frac: Float,
  )

  fun computeBilinearTap1D(
    normalizedUv: Float,
    extent: Int,
  ): BilinearTap1D {
    if (extent <= 1) return BilinearTap1D(0, 0, 0f)
    val maxIndex = extent - 1
    val pos = (normalizedUv * extent.toFloat() - 0.5f).coerceIn(0f, maxIndex.toFloat())
    val i0 = kotlin.math.floor(pos).toInt().coerceIn(0, maxIndex)
    val i1 = (i0 + 1).coerceAtMost(maxIndex)
    val frac = (pos - i0.toFloat()).coerceIn(0f, 1f)
    return BilinearTap1D(i0 = i0, i1 = i1, frac = frac)
  }

  /**
   * Bilinearly blends four ARGB pixels using the given horizontal and vertical fractions.
   */
  fun bilinearBlendArgb(
    c00: Int,
    c10: Int,
    c01: Int,
    c11: Int,
    fx: Float,
    fy: Float,
  ): Int {
    val invFx = 1.0f - fx
    val invFy = 1.0f - fy
    val w00 = invFx * invFy
    val w10 = fx * invFy
    val w01 = invFx * fy
    val w11 = fx * fy

    val a =
      (((c00 ushr 24) and 0xFF) * w00 +
        ((c10 ushr 24) and 0xFF) * w10 +
        ((c01 ushr 24) and 0xFF) * w01 +
        ((c11 ushr 24) and 0xFF) * w11 +
        0.5f)
        .toInt()
        .coerceIn(0, 255)
    val r =
      (((c00 ushr 16) and 0xFF) * w00 +
        ((c10 ushr 16) and 0xFF) * w10 +
        ((c01 ushr 16) and 0xFF) * w01 +
        ((c11 ushr 16) and 0xFF) * w11 +
        0.5f)
        .toInt()
        .coerceIn(0, 255)
    val g =
      (((c00 ushr 8) and 0xFF) * w00 +
        ((c10 ushr 8) and 0xFF) * w10 +
        ((c01 ushr 8) and 0xFF) * w01 +
        ((c11 ushr 8) and 0xFF) * w11 +
        0.5f)
        .toInt()
        .coerceIn(0, 255)
    val b =
      ((c00 and 0xFF) * w00 +
        (c10 and 0xFF) * w10 +
        (c01 and 0xFF) * w01 +
        (c11 and 0xFF) * w11 +
        0.5f)
        .toInt()
        .coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
  }

  fun applyToneCurve(
    luminance: Float,
    contrast: Float,
    shadowLift: Float,
    highlightRollOff: Float,
  ): Float {
    val y = luminance.coerceIn(0f, 1f)
    var tone = (y - CONTRAST_PIVOT) * contrast + CONTRAST_PIVOT

    if (tone < SHADOW_TOE_THRESHOLD) {
      val under = SHADOW_TOE_THRESHOLD - tone
      tone = SHADOW_TOE_THRESHOLD - (under / (1.0f + SHADOW_TOE_STRENGTH * under))
    }

    if (tone > HIGHLIGHT_SHOULDER_THRESHOLD && highlightRollOff > 0f) {
      val over = tone - HIGHLIGHT_SHOULDER_THRESHOLD
      tone = HIGHLIGHT_SHOULDER_THRESHOLD + (over / (1.0f + highlightRollOff * over))
    }

    if (shadowLift != 0f) {
      val clamped = tone.coerceIn(0f, 1f)
      val shadowMask = (1.0f - clamped) * (1.0f - clamped) * (clamped * 3.0f).coerceAtMost(1f)
      tone += shadowLift * shadowMask
    }

    return tone.coerceIn(0f, 1f)
  }

  /**
   * Deterministic spatial hash in [-1f, 1f] matching GLSL hash(vec2).
   */
  fun spatialHashSigned(x: Int, y: Int): Float {
    val dot = x * 12.9898f + y * 78.233f
    val raw = sin(dot) * 43758.547f
    val frac = raw - kotlin.math.floor(raw)
    return frac * 2.0f - 1.0f
  }

  /**
   * Deterministic spatial hash at an offset coordinate in [-1f, 1f], matching GLSL
   * `hashSigned(pixelCoord + vec2(offsetX, offsetY))` for independent chroma speckle.
   */
  fun spatialHashSignedOffset(
    x: Int,
    y: Int,
    offsetX: Float,
    offsetY: Float,
  ): Float {
    val dot = (x + offsetX) * 12.9898f + (y + offsetY) * 78.233f
    val raw = sin(dot) * 43758.547f
    val frac = raw - kotlin.math.floor(raw)
    return frac * 2.0f - 1.0f
  }

  /**
   * Luminance noise weighting envelope:
   * - `shadowNoiseBoost == 0`: midtone-centered film grain (`0.30 + 0.70*(1 - |2y - 1|)`)
   * - `shadowNoiseBoost == 1`: shadow-weighted digital CCD read/shot noise (`0.18 + 0.82*(1 - y)^2`)
   */
  fun computeNoiseEnvelope(luma: Float, shadowNoiseBoost: Float): Float {
    val midtoneEnv = 0.30f + 0.70f * (1.0f - abs(2.0f * luma - 1.0f))
    if (shadowNoiseBoost <= 0.0001f) return midtoneEnv
    val inv = 1.0f - luma
    val shadowEnv = 0.18f + 0.82f * inv * inv
    return midtoneEnv + (shadowEnv - midtoneEnv) * shadowNoiseBoost.coerceIn(0f, 1f)
  }

  /**
   * Shadow-weighted envelope for digital CCD chroma speckle so color noise concentrates in dark
   * regions instead of polluting bright skies or neutral highlights.
   */
  fun computeChromaNoiseEnvelope(luma: Float): Float {
    val inv = 1.0f - luma
    return 0.28f + 0.72f * inv * inv
  }

  /**
   * Halo-clamped 5-tap cross unsharp mask on one normalized channel `[0f, 1f]`.
   * Leaves flat regions strictly unchanged (`delta == 0`).
   * Adapted conceptually from GPUImageSharpenFilter (Apache-2.0).
   */
  fun computeUnsharpChannel(
    center: Float,
    left: Float,
    right: Float,
    up: Float,
    down: Float,
    sharpening: Float,
  ): Float {
    if (sharpening <= 0.0001f) return center.coerceIn(0f, 1f)
    val neighborAvg = 0.25f * (left + right + up + down)
    val delta = ((center - neighborAvg) * (sharpening * SHARPEN_GAIN))
      .coerceIn(-SHARPEN_DELTA_CLAMP, SHARPEN_DELTA_CLAMP)
    return (center + delta).coerceIn(0f, 1f)
  }

  fun applyWhiteBalance(
    r: Float,
    g: Float,
    b: Float,
    temperature: Float,
    tint: Float,
    outRgb: FloatArray,
  ) {
    val rr = (r + temperature * 0.14f).coerceIn(0f, 1f)
    val gg = (g + tint * 0.10f).coerceIn(0f, 1f)
    val bb = (b - temperature * 0.14f).coerceIn(0f, 1f)
    outRgb[0] = rr
    outRgb[1] = gg
    outRgb[2] = bb
  }

  fun computeVignetteFactor(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    strength: Float,
  ): Float {
    if (strength <= 0.0001f || width <= 1 || height <= 1) return 1.0f
    val nx = (x.toFloat() / (width - 1).toFloat()) * 2.0f - 1.0f
    val ny = (y.toFloat() / (height - 1).toFloat()) * 2.0f - 1.0f
    val distSq = nx * nx + ny * ny
    val edge = ((distSq - 0.18f) / 1.82f).coerceIn(0f, 1f)
    val falloff = edge * edge * (3.0f - 2.0f * edge)
    return (1.0f - strength * 0.78f * falloff).coerceIn(0.18f, 1.0f)
  }

  fun processRgbNormalized(
    r: Float,
    g: Float,
    b: Float,
    x: Int,
    y: Int,
    spec: ImagingProfileSpec,
    imageWidth: Int = 0,
    imageHeight: Int = 0,
  ): Triple<Float, Float, Float> {
    val out = FloatArray(3)
    processRgbInto(r, g, b, x, y, spec, out, imageWidth, imageHeight)
    return Triple(out[0], out[1], out[2])
  }

  /**
   * Evaluates only the spatially independent portion of [spec] (LUT, white balance,
   * monochrome/saturation, tone curve, and bloom) so pixelated profiles can grade each unique
   * cell once before applying per-pixel vignette and sensor noise.
   * Arithmetic order matches [processRgbInto] exactly.
   */
  fun processRgbColorOnlyInto(
    r: Float,
    g: Float,
    b: Float,
    spec: ImagingProfileSpec,
    outRgb: FloatArray,
  ) {
    var curR = r.coerceIn(0f, 1f)
    var curG = g.coerceIn(0f, 1f)
    var curB = b.coerceIn(0f, 1f)

    if (spec.isIdentity) {
      outRgb[0] = curR
      outRgb[1] = curG
      outRgb[2] = curB
      return
    }

    val lutSpec = spec.lut
    if (lutSpec != null && lutSpec.intensity > 0f) {
      lutSpec.lut.sampleInto(curR, curG, curB, outRgb)
      val intensity = lutSpec.intensity
      if (intensity >= 1.0f) {
        curR = outRgb[0]
        curG = outRgb[1]
        curB = outRgb[2]
      } else {
        curR = (curR + (outRgb[0] - curR) * intensity).coerceIn(0f, 1f)
        curG = (curG + (outRgb[1] - curG) * intensity).coerceIn(0f, 1f)
        curB = (curB + (outRgb[2] - curB) * intensity).coerceIn(0f, 1f)
      }
    }

    if (abs(spec.temperature) >= 0.0001f || abs(spec.tint) >= 0.0001f) {
      curR = (curR + spec.temperature * 0.14f).coerceIn(0f, 1f)
      curG = (curG + spec.tint * 0.10f).coerceIn(0f, 1f)
      curB = (curB - spec.temperature * 0.14f).coerceIn(0f, 1f)
    }

    val mono = spec.monochrome
    if (mono != null) {
      val (wR, wG, wB) = mono.normalized()
      val luma = (curR * wR + curG * wG + curB * wB).coerceIn(0f, 1f)
      var tone =
        applyToneCurve(
          luminance = luma,
          contrast = spec.contrast,
          shadowLift = spec.shadowLift,
          highlightRollOff = spec.highlightRollOff,
        )
      if (spec.bloom > 0.0001f) {
        val hiMask = ((tone - 0.62f) / 0.38f).coerceIn(0f, 1f)
        tone = (tone + hiMask * hiMask * spec.bloom * 0.22f).coerceIn(0f, 1f)
      }
      outRgb[0] = tone
      outRgb[1] = tone
      outRgb[2] = tone
      return
    }

    if (abs(spec.saturation - 1.0f) >= 0.0001f) {
      val satLuma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val sat = spec.saturation
      curR = (satLuma + (curR - satLuma) * sat).coerceIn(0f, 1f)
      curG = (satLuma + (curG - satLuma) * sat).coerceIn(0f, 1f)
      curB = (satLuma + (curB - satLuma) * sat).coerceIn(0f, 1f)
    }

    val hasToneAdjust =
      abs(spec.contrast - 1.0f) >= 0.0001f ||
        abs(spec.shadowLift) >= 0.0001f ||
        abs(spec.highlightRollOff) >= 0.0001f
    if (hasToneAdjust) {
      val luma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val targetLuma =
        applyToneCurve(
          luminance = luma,
          contrast = spec.contrast,
          shadowLift = spec.shadowLift,
          highlightRollOff = spec.highlightRollOff,
        )
      if (luma > 0.0005f) {
        val ratio = targetLuma / luma
        curR = (curR * ratio).coerceIn(0f, 1f)
        curG = (curG * ratio).coerceIn(0f, 1f)
        curB = (curB * ratio).coerceIn(0f, 1f)
      } else {
        curR = targetLuma
        curG = targetLuma
        curB = targetLuma
      }
    }

    if (spec.bloom > 0.0001f) {
      val hiLuma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val hiMask = ((hiLuma - 0.62f) / 0.38f).coerceIn(0f, 1f)
      val lift = hiMask * hiMask * spec.bloom * 0.22f
      curR = (curR + lift * 1.08f).coerceIn(0f, 1f)
      curG = (curG + lift * 0.98f).coerceIn(0f, 1f)
      curB = (curB + lift * 0.86f).coerceIn(0f, 1f)
    }

    outRgb[0] = curR
    outRgb[1] = curG
    outRgb[2] = curB
  }

  fun processRgbInto(
    r: Float,
    g: Float,
    b: Float,
    x: Int,
    y: Int,
    spec: ImagingProfileSpec,
    outRgb: FloatArray,
    imageWidth: Int = 0,
    imageHeight: Int = 0,
  ) {
    var curR = r.coerceIn(0f, 1f)
    var curG = g.coerceIn(0f, 1f)
    var curB = b.coerceIn(0f, 1f)

    if (spec.isIdentity) {
      outRgb[0] = curR
      outRgb[1] = curG
      outRgb[2] = curB
      return
    }

    val lutSpec = spec.lut
    if (lutSpec != null && lutSpec.intensity > 0f) {
      lutSpec.lut.sampleInto(curR, curG, curB, outRgb)
      val intensity = lutSpec.intensity
      if (intensity >= 1.0f) {
        curR = outRgb[0]
        curG = outRgb[1]
        curB = outRgb[2]
      } else {
        curR = (curR + (outRgb[0] - curR) * intensity).coerceIn(0f, 1f)
        curG = (curG + (outRgb[1] - curG) * intensity).coerceIn(0f, 1f)
        curB = (curB + (outRgb[2] - curB) * intensity).coerceIn(0f, 1f)
      }
    }

    if (abs(spec.temperature) >= 0.0001f || abs(spec.tint) >= 0.0001f) {
      applyWhiteBalance(curR, curG, curB, spec.temperature, spec.tint, outRgb)
      curR = outRgb[0]
      curG = outRgb[1]
      curB = outRgb[2]
    }

    val mono = spec.monochrome
    if (mono != null) {
      val (wR, wG, wB) = mono.normalized()
      val luma = (curR * wR + curG * wG + curB * wB).coerceIn(0f, 1f)
      var tone =
        applyToneCurve(
          luminance = luma,
          contrast = spec.contrast,
          shadowLift = spec.shadowLift,
          highlightRollOff = spec.highlightRollOff,
        )
      if (spec.bloom > 0.0001f) {
        val hiMask = ((tone - 0.62f) / 0.38f).coerceIn(0f, 1f)
        tone = (tone + hiMask * hiMask * spec.bloom * 0.22f).coerceIn(0f, 1f)
      }
      if (spec.vignette > 0.0001f) {
        tone = (tone * computeVignetteFactor(x, y, imageWidth, imageHeight, spec.vignette)).coerceIn(0f, 1f)
      }
      if (spec.sensorNoiseAmount > 0f) {
        val noiseEnv = computeNoiseEnvelope(tone, spec.shadowNoiseBoost)
        val blackWhiteGuard = (tone * 8.0f).coerceAtMost(1f) * ((1.0f - tone) * 8.0f).coerceAtMost(1f)
        val noise = spatialHashSigned(x, y) * spec.sensorNoiseAmount * noiseEnv * blackWhiteGuard
        tone = (tone + noise).coerceIn(0f, 1f)
      }
      outRgb[0] = tone
      outRgb[1] = tone
      outRgb[2] = tone
      return
    }

    if (abs(spec.saturation - 1.0f) >= 0.0001f) {
      val satLuma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val sat = spec.saturation
      curR = (satLuma + (curR - satLuma) * sat).coerceIn(0f, 1f)
      curG = (satLuma + (curG - satLuma) * sat).coerceIn(0f, 1f)
      curB = (satLuma + (curB - satLuma) * sat).coerceIn(0f, 1f)
    }

    val hasToneAdjust =
      abs(spec.contrast - 1.0f) >= 0.0001f ||
        abs(spec.shadowLift) >= 0.0001f ||
        abs(spec.highlightRollOff) >= 0.0001f
    if (hasToneAdjust) {
      val luma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val targetLuma =
        applyToneCurve(
          luminance = luma,
          contrast = spec.contrast,
          shadowLift = spec.shadowLift,
          highlightRollOff = spec.highlightRollOff,
        )
      if (luma > 0.0005f) {
        val ratio = targetLuma / luma
        curR = (curR * ratio).coerceIn(0f, 1f)
        curG = (curG * ratio).coerceIn(0f, 1f)
        curB = (curB * ratio).coerceIn(0f, 1f)
      } else {
        curR = targetLuma
        curG = targetLuma
        curB = targetLuma
      }
    }

    if (spec.bloom > 0.0001f) {
      val hiLuma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val hiMask = ((hiLuma - 0.62f) / 0.38f).coerceIn(0f, 1f)
      val lift = hiMask * hiMask * spec.bloom * 0.22f
      // Warm cream halation-tinted highlight lift
      curR = (curR + lift * 1.08f).coerceIn(0f, 1f)
      curG = (curG + lift * 0.98f).coerceIn(0f, 1f)
      curB = (curB + lift * 0.86f).coerceIn(0f, 1f)
    }

    if (spec.vignette > 0.0001f) {
      val vig = computeVignetteFactor(x, y, imageWidth, imageHeight, spec.vignette)
      curR = (curR * vig).coerceIn(0f, 1f)
      curG = (curG * vig).coerceIn(0f, 1f)
      curB = (curB * vig).coerceIn(0f, 1f)
    }

    if (spec.sensorNoiseAmount > 0f || spec.chromaNoiseAmount > 0f) {
      val luma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
      val blackWhiteGuard = (luma * 8.0f).coerceAtMost(1f) * ((1.0f - luma) * 8.0f).coerceAtMost(1f)
      val lumaNoise =
        if (spec.sensorNoiseAmount > 0f) {
          val noiseEnv = computeNoiseEnvelope(luma, spec.shadowNoiseBoost)
          spatialHashSigned(x, y) * spec.sensorNoiseAmount * noiseEnv * blackWhiteGuard
        } else {
          0f
        }
      if (spec.chromaNoiseAmount > 0f) {
        val chromaAmp = spec.chromaNoiseAmount * computeChromaNoiseEnvelope(luma) * blackWhiteGuard
        val dR = spatialHashSignedOffset(x, y, CHROMA_R_OFFSET_X, CHROMA_R_OFFSET_Y) * chromaAmp
        val dB = spatialHashSignedOffset(x, y, CHROMA_B_OFFSET_X, CHROMA_B_OFFSET_Y) * chromaAmp
        val dG = CHROMA_GREEN_COUNTER * (dR + dB)
        curR = (curR + lumaNoise + dR).coerceIn(0f, 1f)
        curG = (curG + lumaNoise + dG).coerceIn(0f, 1f)
        curB = (curB + lumaNoise + dB).coerceIn(0f, 1f)
      } else {
        curR = (curR + lumaNoise).coerceIn(0f, 1f)
        curG = (curG + lumaNoise).coerceIn(0f, 1f)
        curB = (curB + lumaNoise).coerceIn(0f, 1f)
      }
    }

    outRgb[0] = curR
    outRgb[1] = curG
    outRgb[2] = curB
  }

  fun processArgbPixel(
    argb: Int,
    x: Int,
    y: Int,
    spec: ImagingProfileSpec,
    scratchRgb: FloatArray = FloatArray(3),
    imageWidth: Int = 0,
    imageHeight: Int = 0,
  ): Int {
    if (spec.isIdentity) return argb
    val a = (argb ushr 24) and 0xFF
    val r = ((argb ushr 16) and 0xFF) / 255.0f
    val g = ((argb ushr 8) and 0xFF) / 255.0f
    val b = (argb and 0xFF) / 255.0f

    processRgbInto(r, g, b, x, y, spec, scratchRgb, imageWidth, imageHeight)
    val ir = (scratchRgb[0] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
    val ig = (scratchRgb[1] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
    val ib = (scratchRgb[2] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
    return (a shl 24) or (ir shl 16) or (ig shl 8) or ib
  }
}
