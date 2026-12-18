package com.example.imaging

import android.graphics.Bitmap

/**
 * Applies an ImagingProfileSpec to a full-resolution captured Bitmap row-by-row
 * using SheerToneMath so memory overhead remains O(width) rather than duplicating the bitmap.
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

    val rowBuffer = IntArray(width)
    val scratchRgb = FloatArray(3)
    for (y in 0 until height) {
      target.getPixels(rowBuffer, 0, width, 0, y, width, 1)
      for (x in 0 until width) {
        rowBuffer[x] = SheerToneMath.processArgbPixel(rowBuffer[x], x, y, profile, scratchRgb)
      }
      target.setPixels(rowBuffer, 0, width, 0, y, width, 1)
    }
    return target
  }
}
