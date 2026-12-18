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

  fun processRgbNormalized(
    r: Float,
    g: Float,
    b: Float,
    x: Int,
    y: Int,
    spec: ImagingProfileSpec,
  ): Triple<Float, Float, Float> {
    if (spec.isIdentity) {
      return Triple(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
    }

    val mono = spec.monochrome
    if (mono != null) {
      val (wR, wG, wB) = mono.normalized()
      val luma = (r * wR + g * wG + b * wB).coerceIn(0f, 1f)
      var tone =
        applyToneCurve(
          luminance = luma,
          contrast = spec.contrast,
          shadowLift = spec.shadowLift,
          highlightRollOff = spec.highlightRollOff,
        )
      if (spec.sensorNoiseAmount > 0f) {
        val midtoneEnvelope = 0.30f + 0.70f * (1.0f - abs(2.0f * tone - 1.0f))
        val blackWhiteGuard = (tone * 8.0f).coerceAtMost(1f) * ((1.0f - tone) * 8.0f).coerceAtMost(1f)
        val noise = spatialHashSigned(x, y) * spec.sensorNoiseAmount * midtoneEnvelope * blackWhiteGuard
        tone = (tone + noise).coerceIn(0f, 1f)
      }
      return Triple(tone, tone, tone)
    }

    return Triple(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
  }

  fun processArgbPixel(
    argb: Int,
    x: Int,
    y: Int,
    spec: ImagingProfileSpec,
  ): Int {
    if (spec.isIdentity) return argb
    val a = (argb ushr 24) and 0xFF
    val r = ((argb ushr 16) and 0xFF) / 255.0f
    val g = ((argb ushr 8) and 0xFF) / 255.0f
    val b = (argb and 0xFF) / 255.0f

    val (outR, outG, outB) = processRgbNormalized(r, g, b, x, y, spec)
    val ir = (outR * 255.0f + 0.5f).toInt().coerceIn(0, 255)
    val ig = (outG * 255.0f + 0.5f).toInt().coerceIn(0, 255)
    val ib = (outB * 255.0f + 0.5f).toInt().coerceIn(0, 255)
    return (a shl 24) or (ir shl 16) or (ig shl 8) or ib
  }
}
