package com.example.imaging

import android.graphics.Bitmap

/**
 * Applies an ImagingProfileSpec to a full-resolution captured Bitmap row-by-row
 * using SheerToneMath so memory overhead remains bounded without duplicating the full bitmap.
 * For pixelated profiles ([ImagingProfileSpec.pixelScale] > 1.01), samples only the normalized
 * cell centers using GL_LINEAR-equivalent bilinear interpolation into a compact `cellsX * cellsY`
 * buffer (~200 KB even for 50MP captures) matching the GLSL fragment shader model in
 * [SheerGlPreviewProcessor].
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

    if (profile.pixelScale > 1.01f && width > 1 && height > 1) {
      val (cellsX, cellsY) = SheerToneMath.computePixelGrid(width, height, profile.pixelScale)
      if (cellsX < width || cellsY < height) {
        val cellPixels = sampleCellGridBilinear(target, width, height, cellsX, cellsY)
        val colToCellX = IntArray(width) { x -> SheerToneMath.computeCellIndex(x, width, cellsX) }
        for (y in 0 until height) {
          val cellRowOffset = SheerToneMath.computeCellIndex(y, height, cellsY) * cellsX
          for (x in 0 until width) {
            rowBuffer[x] =
              SheerToneMath.processArgbPixel(
                argb = cellPixels[cellRowOffset + colToCellX[x]],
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

  /**
   * Samples a `(cellsX x cellsY)` grid at normalized cell centers `(cellIndex + 0.5) / cellCount`
   * using OpenGL ES `GL_LINEAR` + `GL_CLAMP_TO_EDGE` bilinear math.
   * Uses a two-slot row cache so each required source row is decoded at most once and allocates
   * only `O(cellsX * cellsY + width)` memory (never a full-frame temporary bitmap).
   */
  internal fun sampleCellGridBilinear(
    source: Bitmap,
    width: Int,
    height: Int,
    cellsX: Int,
    cellsY: Int,
  ): IntArray {
    val xI0 = IntArray(cellsX)
    val xI1 = IntArray(cellsX)
    val xFrac = FloatArray(cellsX)
    for (cx in 0 until cellsX) {
      val uvX = SheerToneMath.computeCellCenterUv(cx, cellsX)
      val tapX = SheerToneMath.computeBilinearTap1D(uvX, width)
      xI0[cx] = tapX.i0
      xI1[cx] = tapX.i1
      xFrac[cx] = tapX.frac
    }

    val cellPixels = IntArray(cellsX * cellsY)
    val rowBufA = IntArray(width)
    val rowBufB = IntArray(width)
    var cachedRowA = -1
    var cachedRowB = -1

    fun readRow(rowIndex: Int): IntArray {
      if (rowIndex == cachedRowA) return rowBufA
      if (rowIndex == cachedRowB) return rowBufB
      // Evict the older/farther row since cell rows advance monotonically downward.
      return if (cachedRowA <= cachedRowB) {
        source.getPixels(rowBufA, 0, width, 0, rowIndex, width, 1)
        cachedRowA = rowIndex
        rowBufA
      } else {
        source.getPixels(rowBufB, 0, width, 0, rowIndex, width, 1)
        cachedRowB = rowIndex
        rowBufB
      }
    }

    for (cy in 0 until cellsY) {
      val uvY = SheerToneMath.computeCellCenterUv(cy, cellsY)
      val tapY = SheerToneMath.computeBilinearTap1D(uvY, height)
      val row0 = readRow(tapY.i0)
      val row1 = if (tapY.i1 == tapY.i0) row0 else readRow(tapY.i1)
      val fy = tapY.frac
      val cellRowOffset = cy * cellsX
      for (cx in 0 until cellsX) {
        val i0 = xI0[cx]
        val i1 = xI1[cx]
        cellPixels[cellRowOffset + cx] =
          SheerToneMath.bilinearBlendArgb(
            c00 = row0[i0],
            c10 = row0[i1],
            c01 = row1[i0],
            c11 = row1[i1],
            fx = xFrac[cx],
            fy = fy,
          )
      }
    }

    return cellPixels
  }
}
