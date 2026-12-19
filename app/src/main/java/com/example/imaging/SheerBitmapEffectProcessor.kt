package com.example.imaging

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Applies an ImagingProfileSpec to a full-resolution captured Bitmap row-by-row
 * using SheerToneMath so memory overhead remains O(width) rather than duplicating the bitmap.
 * Supports optional resolution-scaled low-res pixelation ([ImagingProfileSpec.pixelScale])
 * before tonal/LUT grading for authentic early-mobile CCD sensors.
 */
object SheerBitmapEffectProcessor {

  fun applyInPlace(bitmap: Bitmap, profile: ImagingProfileSpec): Bitmap {
    if (profile.isIdentity) return bitmap

    val target =
      if (bitmap.isMutable && bitmap.config == Bitmap.Config.ARGB_8888) {
        bitmap
      } else {
        bitmap.copy(Bitmap.Config.ARGB_8888, true)
      }

    val width = target.width
    val height = target.height
    if (width <= 0 || height <= 0) return target

    // Apply low-res pixel block downsampling cleanly before per-pixel LUT/tone grading.
    if (profile.pixelScale > 1.01f && width >= 16 && height >= 16) {
      val factor = (profile.pixelScale * (max(width, height) / 900.0f).coerceAtLeast(1.0f))
      val lowW = (width / factor).roundToInt().coerceIn(minOf(16, width), width)
      val lowH = (height / factor).roundToInt().coerceIn(minOf(16, height), height)
      if (lowW < width || lowH < height) {
        val downscaled = Bitmap.createScaledBitmap(target, lowW, lowH, true)
        val upscaled = Bitmap.createScaledBitmap(downscaled, width, height, false)
        if (downscaled !== target) downscaled.recycle()
        val rowCopy = IntArray(width)
        for (y in 0 until height) {
          upscaled.getPixels(rowCopy, 0, width, 0, y, width, 1)
          target.setPixels(rowCopy, 0, width, 0, y, width, 1)
        }
        if (upscaled !== target) upscaled.recycle()
      }
    }

    val rowBuffer = IntArray(width)
    val scratchRgb = FloatArray(3)
    for (y in 0 until height) {
      target.getPixels(rowBuffer, 0, width, 0, y, width, 1)
      for (x in 0 until width) {
        rowBuffer[x] =
          SheerToneMath.processArgbPixel(
            argb = rowBuffer[x],
            x = x,
            y = y,
            spec = profile,
            scratchRgb = scratchRgb,
            imageWidth = width,
            imageHeight = height,
          )
      }
      target.setPixels(rowBuffer, 0, width, 0, y, width, 1)
    }
    return target
  }
}
