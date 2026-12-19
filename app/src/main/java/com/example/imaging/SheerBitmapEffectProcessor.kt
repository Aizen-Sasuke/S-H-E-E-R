package com.example.imaging

import android.graphics.Bitmap

/**
 * Applies an ImagingProfileSpec to a full-resolution captured Bitmap row-by-row
 * using SheerToneMath so memory overhead remains bounded without duplicating the full bitmap.
 * For pixelated profiles ([ImagingProfileSpec.pixelScale] > 1.01), samples only the normalized
 * cell centers using GL_LINEAR-equivalent bilinear interpolation into a compact `cellsX * cellsY`
 * buffer (~200 KB even for 50MP captures) matching the GLSL fragment shader model in
 * [SheerGlPreviewProcessor].
 * When [ImagingProfileSpec.sharpening] > 0.0001, uses a circular `(2 * r + 1)`-row rolling source
 * buffer (`O(r * width)`, ~0.84 MB at 50 MP) to apply a resolution-independent, halo-clamped
 * 5-tap cross unsharp mask matching [SheerGlPreviewProcessor].
 * Noise uses Dave Hoskins' sine-free `hash32` (`4djSRW`, MIT License) with precomputed X tables.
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

    // Pre-compute spatial constants once per frame instead of per pixel.
    val vigStrength = profile.vignette
    val hasVignette = vigStrength > 0.0001f && width > 1 && height > 1
    val vigScale = vigStrength * 0.78f
    val invWm1 = if (width > 1) 1.0f / (width - 1).toFloat() else 0f
    val invHm1 = if (height > 1) 1.0f / (height - 1).toFloat() else 0f
    val nxSqTable =
      if (hasVignette) {
        FloatArray(width) { x ->
          val nx = (x.toFloat() * invWm1) * 2.0f - 1.0f
          nx * nx
        }
      } else {
        null
      }

    val noiseAmount = profile.sensorNoiseAmount
    val hasLumaNoise = noiseAmount > 0f
    val shadowNoiseBoost = profile.shadowNoiseBoost
    val hasShadowBoost = shadowNoiseBoost > 0.0001f
    val isMono = profile.monochrome != null
    val chromaNoiseAmount = profile.chromaNoiseAmount
    val hasChromaNoise = !isMono && chromaNoiseAmount > 0f
    val hasAnyNoise = hasLumaNoise || hasChromaNoise
    val xP3xTable =
      if (hasAnyNoise) {
        FloatArray(width) { x ->
          val v = (x + SheerToneMath.HASH_COORD_CENTER) * SheerToneMath.HASH_PX_SCALE
          v - v.toInt()
        }
      } else {
        null
      }
    val xP3zTable =
      if (hasAnyNoise) {
        FloatArray(width) { x ->
          val v = (x + SheerToneMath.HASH_COORD_CENTER) * SheerToneMath.HASH_PZ_SCALE
          v - v.toInt()
        }
      } else {
        null
      }

    val sharpening = profile.sharpening
    val hasSharpening = sharpening > 0.0001f && width > 1 && height > 1
    val sharpenGain = sharpening * SheerToneMath.SHARPEN_GAIN
    val sharpenClamp = SheerToneMath.SHARPEN_DELTA_CLAMP
    val sharpenRadius =
      if (hasSharpening) SheerToneMath.computeSharpenRadiusPixels(width, height) else 1
    val inv255 = 1.0f / 255.0f

    if (profile.pixelScale > 1.01f && width > 1 && height > 1) {
      val (cellsX, cellsY) = SheerToneMath.computePixelGrid(width, height, profile.pixelScale)
      if (cellsX < width || cellsY < height) {
        val rawCellPixels = sampleCellGridBilinear(target, width, height, cellsX, cellsY)
        val cellCount = cellsX * cellsY
        // Grade spatially independent color math (LUT + WB + sat + tone + bloom) ONCE per cell
        // instead of per output pixel (e.g. 49,601 vs 12,000,000 calls at 12 MP).
        val cellA = IntArray(cellCount)
        val cellR = FloatArray(cellCount)
        val cellG = FloatArray(cellCount)
        val cellB = FloatArray(cellCount)
        for (cy in 0 until cellsY) {
          val rowOffset = cy * cellsX
          val upOffset = (cy - 1).coerceAtLeast(0) * cellsX
          val downOffset = (cy + 1).coerceAtMost(cellsY - 1) * cellsX
          for (cx in 0 until cellsX) {
            val i = rowOffset + cx
            val argb = rawCellPixels[i]
            cellA[i] = argb and (0xFF shl 24)
            var sr = ((argb ushr 16) and 0xFF) * inv255
            var sg = ((argb ushr 8) and 0xFF) * inv255
            var sb = (argb and 0xFF) * inv255
            if (sharpening > 0.0001f) {
              val leftArgb = rawCellPixels[rowOffset + (cx - 1).coerceAtLeast(0)]
              val rightArgb = rawCellPixels[rowOffset + (cx + 1).coerceAtMost(cellsX - 1)]
              val upArgb = rawCellPixels[upOffset + cx]
              val downArgb = rawCellPixels[downOffset + cx]
              val lr = ((leftArgb ushr 16) and 0xFF) * inv255
              val lg = ((leftArgb ushr 8) and 0xFF) * inv255
              val lb = (leftArgb and 0xFF) * inv255
              val rr = ((rightArgb ushr 16) and 0xFF) * inv255
              val rg = ((rightArgb ushr 8) and 0xFF) * inv255
              val rb = (rightArgb and 0xFF) * inv255
              val ur = ((upArgb ushr 16) and 0xFF) * inv255
              val ug = ((upArgb ushr 8) and 0xFF) * inv255
              val ub = (upArgb and 0xFF) * inv255
              val dr = ((downArgb ushr 16) and 0xFF) * inv255
              val dg = ((downArgb ushr 8) and 0xFF) * inv255
              val db = (downArgb and 0xFF) * inv255
              sr = (sr + ((sr - 0.25f * (lr + rr + ur + dr)) * sharpenGain).coerceIn(-sharpenClamp, sharpenClamp)).coerceIn(0f, 1f)
              sg = (sg + ((sg - 0.25f * (lg + rg + ug + dg)) * sharpenGain).coerceIn(-sharpenClamp, sharpenClamp)).coerceIn(0f, 1f)
              sb = (sb + ((sb - 0.25f * (lb + rb + ub + db)) * sharpenGain).coerceIn(-sharpenClamp, sharpenClamp)).coerceIn(0f, 1f)
            }
            SheerToneMath.processRgbColorOnlyInto(sr, sg, sb, profile, scratchRgb)
            cellR[i] = scratchRgb[0]
            cellG[i] = scratchRgb[1]
            cellB[i] = scratchRgb[2]
          }
        }

        val colToCellX = IntArray(width) { x -> SheerToneMath.computeCellIndex(x, width, cellsX) }
        for (y in 0 until height) {
          val cellRowOffset = SheerToneMath.computeCellIndex(y, height, cellsY) * cellsX
          val ny = (y.toFloat() * invHm1) * 2.0f - 1.0f
          val nySq = ny * ny
          val rowP3yRaw = (y + SheerToneMath.HASH_COORD_CENTER) * SheerToneMath.HASH_PY_SCALE
          val rowP3y = rowP3yRaw - rowP3yRaw.toInt()
          val rowP3yPlus33 = rowP3y + SheerToneMath.HASH_OFFSET

          if (!hasVignette && !hasAnyNoise) {
            for (x in 0 until width) {
              val ci = cellRowOffset + colToCellX[x]
              val ir = (cellR[ci] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
              val ig = (cellG[ci] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
              val ib = (cellB[ci] * 255.0f + 0.5f).toInt().coerceIn(0, 255)
              rowBuffer[x] = cellA[ci] or (ir shl 16) or (ig shl 8) or ib
            }
          } else {
            for (x in 0 until width) {
              val ci = cellRowOffset + colToCellX[x]
              var cr = cellR[ci]
              var cg = cellG[ci]
              var cb = cellB[ci]

              if (hasVignette) {
                val distSq = nxSqTable!![x] + nySq
                val edge = ((distSq - 0.18f) / 1.82f).coerceIn(0f, 1f)
                val falloff = edge * edge * (3.0f - 2.0f * edge)
                val vig = (1.0f - vigScale * falloff).coerceIn(0.18f, 1.0f)
                if (isMono) {
                  val t = (cr * vig).coerceIn(0f, 1f)
                  cr = t
                  cg = t
                  cb = t
                } else {
                  cr = (cr * vig).coerceIn(0f, 1f)
                  cg = (cg * vig).coerceIn(0f, 1f)
                  cb = (cb * vig).coerceIn(0f, 1f)
                }
              }

              if (hasAnyNoise) {
                val luma = if (isMono) cr else (0.2126f * cr + 0.7152f * cg + 0.0722f * cb).coerceIn(0f, 1f)
                val blackWhiteGuard = (luma * 8.0f).coerceAtMost(1f) * ((1.0f - luma) * 8.0f).coerceAtMost(1f)
                val bx = xP3xTable!![x]
                val bz = xP3zTable!![x]
                val d = bx * rowP3yPlus33 + rowP3y * (bx + SheerToneMath.HASH_OFFSET) + bz * (bz + SheerToneMath.HASH_OFFSET)
                val qx = bx + d
                val qy = rowP3y + d
                val qz = bz + d
                val lumaNoise =
                  if (hasLumaNoise) {
                    val midtoneEnv = 0.30f + 0.70f * (1.0f - kotlin.math.abs(2.0f * luma - 1.0f))
                    val noiseEnv =
                      if (hasShadowBoost) {
                        val inv = 1.0f - luma
                        val shadowEnv = 0.18f + 0.82f * inv * inv
                        midtoneEnv + (shadowEnv - midtoneEnv) * shadowNoiseBoost
                      } else {
                        midtoneEnv
                      }
                    val h0 = (qx + qy) * qz
                    val hash = (h0 - h0.toInt()) * 2.0f - 1.0f
                    hash * noiseAmount * noiseEnv * blackWhiteGuard
                  } else {
                    0f
                  }
                if (isMono) {
                  val t = (cr + lumaNoise).coerceIn(0f, 1f)
                  cr = t
                  cg = t
                  cb = t
                } else if (hasChromaNoise) {
                  val inv = 1.0f - luma
                  val chromaAmp = chromaNoiseAmount * (0.28f + 0.72f * inv * inv) * blackWhiteGuard
                  val h1 = (qx + qz) * qy
                  val dR = ((h1 - h1.toInt()) * 2.0f - 1.0f) * chromaAmp
                  val h2 = (qy + qz) * qx
                  val dB = ((h2 - h2.toInt()) * 2.0f - 1.0f) * chromaAmp
                  val dG = SheerToneMath.CHROMA_GREEN_COUNTER * (dR + dB)
                  cr = (cr + lumaNoise + dR).coerceIn(0f, 1f)
                  cg = (cg + lumaNoise + dG).coerceIn(0f, 1f)
                  cb = (cb + lumaNoise + dB).coerceIn(0f, 1f)
                } else {
                  cr = (cr + lumaNoise).coerceIn(0f, 1f)
                  cg = (cg + lumaNoise).coerceIn(0f, 1f)
                  cb = (cb + lumaNoise).coerceIn(0f, 1f)
                }
              }

              val ir = (cr * 255.0f + 0.5f).toInt().coerceIn(0, 255)
              val ig = (cg * 255.0f + 0.5f).toInt().coerceIn(0, 255)
              val ib = (cb * 255.0f + 0.5f).toInt().coerceIn(0, 255)
              rowBuffer[x] = cellA[ci] or (ir shl 16) or (ig shl 8) or ib
            }
          }
          target.setPixels(rowBuffer, 0, width, 0, y, width, 1)
        }
        return target
      }
    }

    // Hoist non-pixelated profile parameters out of the inner pixel loop.
    val lutSpec = profile.lut
    val activeLut = if (lutSpec != null && lutSpec.intensity > 0f) lutSpec.lut else null
    val lutIntensity = lutSpec?.intensity ?: 0f
    val lutFull = lutIntensity >= 1.0f

    val tempShift = profile.temperature * 0.14f
    val tintShift = profile.tint * 0.10f
    val hasWb = kotlin.math.abs(profile.temperature) >= 0.0001f || kotlin.math.abs(profile.tint) >= 0.0001f

    val mono = profile.monochrome
    val monoWeights = mono?.normalized()
    val monoWR = monoWeights?.first ?: 0f
    val monoWG = monoWeights?.second ?: 0f
    val monoWB = monoWeights?.third ?: 0f

    val sat = profile.saturation
    val hasSat = kotlin.math.abs(sat - 1.0f) >= 0.0001f
    val contrast = profile.contrast
    val shadowLift = profile.shadowLift
    val highlightRollOff = profile.highlightRollOff
    val hasToneAdjust =
      kotlin.math.abs(contrast - 1.0f) >= 0.0001f ||
        kotlin.math.abs(shadowLift) >= 0.0001f ||
        kotlin.math.abs(highlightRollOff) >= 0.0001f
    val bloom = profile.bloom
    val hasBloom = bloom > 0.0001f
    val bloomScale = bloom * 0.22f

    // Allocate circular (2 * r + 1)-row rolling source buffer (O(r * width), never a full-frame copy).
    val ringSize = if (hasSharpening) (2 * sharpenRadius + 1) else 0
    val ring: Array<IntArray>? =
      if (hasSharpening) {
        Array(ringSize) { IntArray(width) }.also { buf ->
          // Slot r holds row 0; slots 0..r-1 clamp to row 0.
          target.getPixels(buf[sharpenRadius], 0, width, 0, 0, width, 1)
          for (slot in 0 until sharpenRadius) {
            System.arraycopy(buf[sharpenRadius], 0, buf[slot], 0, width)
          }
          // Slots r+1..2r hold rows 1..r clamped at height - 1.
          for (k in 1..sharpenRadius) {
            val dst = buf[sharpenRadius + k]
            if (k < height) {
              target.getPixels(dst, 0, width, 0, k, width, 1)
            } else {
              System.arraycopy(buf[sharpenRadius + k - 1], 0, dst, 0, width)
            }
          }
        }
      } else {
        null
      }
    var ringHead = 0
    val maxX = width - 1

    for (y in 0 until height) {
      val srcCurr: IntArray?
      val srcUp: IntArray?
      val srcDown: IntArray?
      if (hasSharpening) {
        val rBuf = ring!!
        srcUp = rBuf[ringHead]
        val currIdx = ringHead + sharpenRadius
        srcCurr = rBuf[if (currIdx >= ringSize) currIdx - ringSize else currIdx]
        val downIdx = ringHead + 2 * sharpenRadius
        srcDown = rBuf[if (downIdx >= ringSize) downIdx - ringSize else downIdx]
      } else {
        target.getPixels(rowBuffer, 0, width, 0, y, width, 1)
        srcCurr = null
        srcUp = null
        srcDown = null
      }
      val ny = (y.toFloat() * invHm1) * 2.0f - 1.0f
      val nySq = ny * ny
      val rowP3yRaw = (y + SheerToneMath.HASH_COORD_CENTER) * SheerToneMath.HASH_PY_SCALE
      val rowP3y = rowP3yRaw - rowP3yRaw.toInt()
      val rowP3yPlus33 = rowP3y + SheerToneMath.HASH_OFFSET

      for (x in 0 until width) {
        val argb = if (hasSharpening) srcCurr!![x] else rowBuffer[x]
        val alphaMask = argb and (0xFF shl 24)
        var curR = ((argb ushr 16) and 0xFF) * inv255
        var curG = ((argb ushr 8) and 0xFF) * inv255
        var curB = (argb and 0xFF) * inv255

        if (hasSharpening) {
          val lx = if (x >= sharpenRadius) x - sharpenRadius else 0
          val rx = if (x + sharpenRadius <= maxX) x + sharpenRadius else maxX
          val leftArgb = srcCurr!![lx]
          val rightArgb = srcCurr[rx]
          val upArgb = srcUp!![x]
          val downArgb = srcDown!![x]
          val avgR =
            0.25f *
              (((leftArgb ushr 16) and 0xFF) +
                ((rightArgb ushr 16) and 0xFF) +
                ((upArgb ushr 16) and 0xFF) +
                ((downArgb ushr 16) and 0xFF)) *
              inv255
          val avgG =
            0.25f *
              (((leftArgb ushr 8) and 0xFF) +
                ((rightArgb ushr 8) and 0xFF) +
                ((upArgb ushr 8) and 0xFF) +
                ((downArgb ushr 8) and 0xFF)) *
              inv255
          val avgB =
            0.25f *
              ((leftArgb and 0xFF) +
                (rightArgb and 0xFF) +
                (upArgb and 0xFF) +
                (downArgb and 0xFF)) *
              inv255
          curR = (curR + ((curR - avgR) * sharpenGain).coerceIn(-sharpenClamp, sharpenClamp)).coerceIn(0f, 1f)
          curG = (curG + ((curG - avgG) * sharpenGain).coerceIn(-sharpenClamp, sharpenClamp)).coerceIn(0f, 1f)
          curB = (curB + ((curB - avgB) * sharpenGain).coerceIn(-sharpenClamp, sharpenClamp)).coerceIn(0f, 1f)
        }

        if (activeLut != null) {
          activeLut.sampleInto(curR, curG, curB, scratchRgb)
          if (lutFull) {
            curR = scratchRgb[0]
            curG = scratchRgb[1]
            curB = scratchRgb[2]
          } else {
            curR = (curR + (scratchRgb[0] - curR) * lutIntensity).coerceIn(0f, 1f)
            curG = (curG + (scratchRgb[1] - curG) * lutIntensity).coerceIn(0f, 1f)
            curB = (curB + (scratchRgb[2] - curB) * lutIntensity).coerceIn(0f, 1f)
          }
        }

        if (hasWb) {
          curR = (curR + tempShift).coerceIn(0f, 1f)
          curG = (curG + tintShift).coerceIn(0f, 1f)
          curB = (curB - tempShift).coerceIn(0f, 1f)
        }

        if (isMono) {
          val luma = (curR * monoWR + curG * monoWG + curB * monoWB).coerceIn(0f, 1f)
          var tone = SheerToneMath.applyToneCurve(luma, contrast, shadowLift, highlightRollOff)
          if (hasBloom) {
            val hiMask = ((tone - 0.62f) / 0.38f).coerceIn(0f, 1f)
            tone = (tone + hiMask * hiMask * bloomScale).coerceIn(0f, 1f)
          }
          if (hasVignette) {
            val distSq = nxSqTable!![x] + nySq
            val edge = ((distSq - 0.18f) / 1.82f).coerceIn(0f, 1f)
            val falloff = edge * edge * (3.0f - 2.0f * edge)
            val vig = (1.0f - vigScale * falloff).coerceIn(0.18f, 1.0f)
            tone = (tone * vig).coerceIn(0f, 1f)
          }
          if (hasLumaNoise) {
            val midtoneEnv = 0.30f + 0.70f * (1.0f - kotlin.math.abs(2.0f * tone - 1.0f))
            val noiseEnv =
              if (hasShadowBoost) {
                val inv = 1.0f - tone
                val shadowEnv = 0.18f + 0.82f * inv * inv
                midtoneEnv + (shadowEnv - midtoneEnv) * shadowNoiseBoost
              } else {
                midtoneEnv
              }
            val blackWhiteGuard = (tone * 8.0f).coerceAtMost(1f) * ((1.0f - tone) * 8.0f).coerceAtMost(1f)
            val bx = xP3xTable!![x]
            val bz = xP3zTable!![x]
            val d = bx * rowP3yPlus33 + rowP3y * (bx + SheerToneMath.HASH_OFFSET) + bz * (bz + SheerToneMath.HASH_OFFSET)
            val qx = bx + d
            val qy = rowP3y + d
            val qz = bz + d
            val h0 = (qx + qy) * qz
            val hash = (h0 - h0.toInt()) * 2.0f - 1.0f
            tone = (tone + hash * noiseAmount * noiseEnv * blackWhiteGuard).coerceIn(0f, 1f)
          }
          val itone = (tone * 255.0f + 0.5f).toInt().coerceIn(0, 255)
          rowBuffer[x] = alphaMask or (itone shl 16) or (itone shl 8) or itone
        } else {
          if (hasSat) {
            val satLuma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
            curR = (satLuma + (curR - satLuma) * sat).coerceIn(0f, 1f)
            curG = (satLuma + (curG - satLuma) * sat).coerceIn(0f, 1f)
            curB = (satLuma + (curB - satLuma) * sat).coerceIn(0f, 1f)
          }

          if (hasToneAdjust) {
            val luma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
            val targetLuma = SheerToneMath.applyToneCurve(luma, contrast, shadowLift, highlightRollOff)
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

          if (hasBloom) {
            val hiLuma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
            val hiMask = ((hiLuma - 0.62f) / 0.38f).coerceIn(0f, 1f)
            val lift = hiMask * hiMask * bloomScale
            curR = (curR + lift * 1.08f).coerceIn(0f, 1f)
            curG = (curG + lift * 0.98f).coerceIn(0f, 1f)
            curB = (curB + lift * 0.86f).coerceIn(0f, 1f)
          }

          if (hasVignette) {
            val distSq = nxSqTable!![x] + nySq
            val edge = ((distSq - 0.18f) / 1.82f).coerceIn(0f, 1f)
            val falloff = edge * edge * (3.0f - 2.0f * edge)
            val vig = (1.0f - vigScale * falloff).coerceIn(0.18f, 1.0f)
            curR = (curR * vig).coerceIn(0f, 1f)
            curG = (curG * vig).coerceIn(0f, 1f)
            curB = (curB * vig).coerceIn(0f, 1f)
          }

          if (hasAnyNoise) {
            val luma = (0.2126f * curR + 0.7152f * curG + 0.0722f * curB).coerceIn(0f, 1f)
            val blackWhiteGuard = (luma * 8.0f).coerceAtMost(1f) * ((1.0f - luma) * 8.0f).coerceAtMost(1f)
            val bx = xP3xTable!![x]
            val bz = xP3zTable!![x]
            val d = bx * rowP3yPlus33 + rowP3y * (bx + SheerToneMath.HASH_OFFSET) + bz * (bz + SheerToneMath.HASH_OFFSET)
            val qx = bx + d
            val qy = rowP3y + d
            val qz = bz + d
            val lumaNoise =
              if (hasLumaNoise) {
                val midtoneEnv = 0.30f + 0.70f * (1.0f - kotlin.math.abs(2.0f * luma - 1.0f))
                val noiseEnv =
                  if (hasShadowBoost) {
                    val inv = 1.0f - luma
                    val shadowEnv = 0.18f + 0.82f * inv * inv
                    midtoneEnv + (shadowEnv - midtoneEnv) * shadowNoiseBoost
                  } else {
                    midtoneEnv
                  }
                val h0 = (qx + qy) * qz
                val hash = (h0 - h0.toInt()) * 2.0f - 1.0f
                hash * noiseAmount * noiseEnv * blackWhiteGuard
              } else {
                0f
              }
            if (hasChromaNoise) {
              val inv = 1.0f - luma
              val chromaAmp = chromaNoiseAmount * (0.28f + 0.72f * inv * inv) * blackWhiteGuard
              val h1 = (qx + qz) * qy
              val dR = ((h1 - h1.toInt()) * 2.0f - 1.0f) * chromaAmp
              val h2 = (qy + qz) * qx
              val dB = ((h2 - h2.toInt()) * 2.0f - 1.0f) * chromaAmp
              val dG = SheerToneMath.CHROMA_GREEN_COUNTER * (dR + dB)
              curR = (curR + lumaNoise + dR).coerceIn(0f, 1f)
              curG = (curG + lumaNoise + dG).coerceIn(0f, 1f)
              curB = (curB + lumaNoise + dB).coerceIn(0f, 1f)
            } else {
              curR = (curR + lumaNoise).coerceIn(0f, 1f)
              curG = (curG + lumaNoise).coerceIn(0f, 1f)
              curB = (curB + lumaNoise).coerceIn(0f, 1f)
            }
          }

          val ir = (curR * 255.0f + 0.5f).toInt().coerceIn(0, 255)
          val ig = (curG * 255.0f + 0.5f).toInt().coerceIn(0, 255)
          val ib = (curB * 255.0f + 0.5f).toInt().coerceIn(0, 255)
          rowBuffer[x] = alphaMask or (ir shl 16) or (ig shl 8) or ib
        }
      }
      target.setPixels(rowBuffer, 0, width, 0, y, width, 1)

      if (hasSharpening && y + 1 < height) {
        val rBuf = ring!!
        val evictedSlot = ringHead
        val newSrcY = y + 1 + sharpenRadius
        if (newSrcY < height) {
          target.getPixels(rBuf[evictedSlot], 0, width, 0, newSrcY, width, 1)
        } else {
          // Copy unmodified bottom row already buffered in the ring.
          val lastIdx = ringHead + 2 * sharpenRadius
          val lastSlot = rBuf[if (lastIdx >= ringSize) lastIdx - ringSize else lastIdx]
          System.arraycopy(lastSlot, 0, rBuf[evictedSlot], 0, width)
        }
        ringHead++
        if (ringHead == ringSize) ringHead = 0
      }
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
