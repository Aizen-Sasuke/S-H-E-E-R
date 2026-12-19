/*
 * Adapted open-source algorithms and specifications under Apache License 2.0:
 *
 * 1. AndroidX Media3 (`androidx/media` — `libraries/effect/.../SingleColorLut.java`)
 *    - `SingleColorLut` 3D RGB cube model (`fromCube3D` `[r][g][b]` indexing & dimension validation)
 *    - Copyright 2022 The Android Open Source Project (Apache License 2.0)
 *
 * 2. Android GPUImage (`cats-oss/android-gpuimage` — `GPUImageLookupFilter.java`)
 *    - 2D-tiled 3D LUT atlas layout, half-texel center inset, and dual-slice Z interpolation (`mix`)
 *    - Copyright (C) 2018 CyberAgent, Inc. (Apache License 2.0)
 *
 * Format specification:
 * - CubeLutParser is an original zero-boxing Kotlin implementation written to the public
 *   IRIDAS / Adobe Cube LUT Specification 1.0 (`LUT_3D_SIZE`, `DOMAIN_MIN`, `DOMAIN_MAX`, `TITLE`).
 *
 * Modifications for SHEER:
 * - Generalized 2D LUT tile packing from fixed 64x64x64 (512x512) to any valid cube size (2..65).
 * - Defensive immutability for domain bounds and cube data with zero-allocation hot-path accessors.
 * - Zero-allocation trilinear interpolation (`sampleInto`) matching the OpenGL ES 2.0 shader.
 */
package com.example.imaging

import android.graphics.Color
import java.io.BufferedReader
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.sqrt

class CubeLutValidationException(
  message: String,
  cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * Validated, strictly immutable 3D Color Look-Up Table (.cube / RGB cube) shared across
 * OpenGL ES 2.0 live preview and full-resolution CPU photo export.
 *
 * Supported dimensions: `2..65` (`MIN_LUT_SIZE..MAX_LUT_SIZE`).
 */
class CubeLut(
  val title: String? = null,
  val size: Int,
  domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
  domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
  rgbData: FloatArray,
) {
  private val _domainMin: FloatArray = domainMin.copyOf()
  private val _domainMax: FloatArray = domainMax.copyOf()
  private val _rgbData: FloatArray = rgbData.copyOf()
  private val _domainInvRange: FloatArray
  private val contentHash: Int

  val gridCols: Int
  val gridRows: Int
  val atlasWidth: Int
  val atlasHeight: Int

  init {
    if (size !in MIN_LUT_SIZE..MAX_LUT_SIZE) {
      throw CubeLutValidationException(
        "LUT_3D_SIZE must be in $MIN_LUT_SIZE..$MAX_LUT_SIZE (was $size)",
      )
    }
    if (_domainMin.size != 3 || _domainMax.size != 3) {
      throw CubeLutValidationException("LUT domain bounds must each contain 3 components")
    }
    for (i in 0..2) {
      val minV = _domainMin[i]
      val maxV = _domainMax[i]
      if (!minV.isFinite() || !maxV.isFinite()) {
        throw CubeLutValidationException("LUT domain bounds must be finite")
      }
      if (maxV <= minV) {
        throw CubeLutValidationException(
          "LUT DOMAIN_MAX[$i] ($maxV) must be greater than DOMAIN_MIN[$i] ($minV)",
        )
      }
    }
    val expectedFloats = size.toLong() * size.toLong() * size.toLong() * 3L
    if (_rgbData.size.toLong() != expectedFloats) {
      throw CubeLutValidationException(
        "Expected $expectedFloats RGB float entries for ${size}x${size}x$size LUT (was ${_rgbData.size})",
      )
    }
    for (i in _rgbData.indices) {
      if (!_rgbData[i].isFinite()) {
        throw CubeLutValidationException("LUT entry at float index $i is not finite")
      }
    }

    gridCols = ceil(sqrt(size.toDouble())).toInt()
    gridRows = (size + gridCols - 1) / gridCols
    atlasWidth = gridCols * size
    atlasHeight = gridRows * size

    _domainInvRange =
      floatArrayOf(
        1.0f / (_domainMax[0] - _domainMin[0]),
        1.0f / (_domainMax[1] - _domainMin[1]),
        1.0f / (_domainMax[2] - _domainMin[2]),
      )

    var hash = title?.hashCode() ?: 0
    hash = 31 * hash + size
    hash = 31 * hash + _domainMin.contentHashCode()
    hash = 31 * hash + _domainMax.contentHashCode()
    hash = 31 * hash + _rgbData.contentHashCode()
    contentHash = hash
  }

  /** Returns a defensive copy so external callers cannot mutate the LUT domain. */
  val domainMin: FloatArray
    get() = _domainMin.copyOf()

  /** Returns a defensive copy so external callers cannot mutate the LUT domain. */
  val domainMax: FloatArray
    get() = _domainMax.copyOf()

  fun domainMinCopy(): FloatArray = _domainMin.copyOf()

  fun domainMaxCopy(): FloatArray = _domainMax.copyOf()

  fun domainInvRangeCopy(): FloatArray = _domainInvRange.copyOf()

  val domainMinR: Float get() = _domainMin[0]
  val domainMinG: Float get() = _domainMin[1]
  val domainMinB: Float get() = _domainMin[2]

  val domainMaxR: Float get() = _domainMax[0]
  val domainMaxG: Float get() = _domainMax[1]
  val domainMaxB: Float get() = _domainMax[2]

  internal val domainInvRangeR: Float get() = _domainInvRange[0]
  internal val domainInvRangeG: Float get() = _domainInvRange[1]
  internal val domainInvRangeB: Float get() = _domainInvRange[2]

  /**
   * Trilinear 3D LUT lookup writing normalized [0f..1f] RGB into [outRgb] with zero allocations.
   */
  fun sampleInto(r: Float, g: Float, b: Float, outRgb: FloatArray) {
    val dMin = _domainMin
    val dInv = _domainInvRange
    val data = _rgbData
    val s = size

    val nr = ((r - dMin[0]) * dInv[0]).coerceIn(0f, 1f)
    val ng = ((g - dMin[1]) * dInv[1]).coerceIn(0f, 1f)
    val nb = ((b - dMin[2]) * dInv[2]).coerceIn(0f, 1f)

    val maxIdx = s - 1
    val rScaled = nr * maxIdx
    val gScaled = ng * maxIdx
    val bScaled = nb * maxIdx

    val r0 = rScaled.toInt().coerceIn(0, maxIdx)
    val g0 = gScaled.toInt().coerceIn(0, maxIdx)
    val b0 = bScaled.toInt().coerceIn(0, maxIdx)

    val r1 = if (r0 < maxIdx) r0 + 1 else maxIdx
    val g1 = if (g0 < maxIdx) g0 + 1 else maxIdx
    val b1 = if (b0 < maxIdx) b0 + 1 else maxIdx

    val fr = rScaled - r0
    val fg = gScaled - g0
    val fb = bScaled - b0

    val strideB = s * s
    val bg00 = b0 * strideB + g0 * s
    val bg10 = b0 * strideB + g1 * s
    val bg01 = b1 * strideB + g0 * s
    val bg11 = b1 * strideB + g1 * s

    val i000 = (bg00 + r0) * 3
    val i100 = (bg00 + r1) * 3
    val i010 = (bg10 + r0) * 3
    val i110 = (bg10 + r1) * 3

    val i001 = (bg01 + r0) * 3
    val i101 = (bg01 + r1) * 3
    val i011 = (bg11 + r0) * 3
    val i111 = (bg11 + r1) * 3

    // Red channel
    val r00 = data[i000] + (data[i100] - data[i000]) * fr
    val r10 = data[i010] + (data[i110] - data[i010]) * fr
    val r01 = data[i001] + (data[i101] - data[i001]) * fr
    val r11 = data[i011] + (data[i111] - data[i011]) * fr
    val rc0 = r00 + (r10 - r00) * fg
    val rc1 = r01 + (r11 - r01) * fg
    outRgb[0] = (rc0 + (rc1 - rc0) * fb).coerceIn(0f, 1f)

    // Green channel
    val g00 = data[i000 + 1] + (data[i100 + 1] - data[i000 + 1]) * fr
    val g10 = data[i010 + 1] + (data[i110 + 1] - data[i010 + 1]) * fr
    val g01 = data[i001 + 1] + (data[i101 + 1] - data[i001 + 1]) * fr
    val g11 = data[i011 + 1] + (data[i111 + 1] - data[i011 + 1]) * fr
    val gc0 = g00 + (g10 - g00) * fg
    val gc1 = g01 + (g11 - g01) * fg
    outRgb[1] = (gc0 + (gc1 - gc0) * fb).coerceIn(0f, 1f)

    // Blue channel
    val b00 = data[i000 + 2] + (data[i100 + 2] - data[i000 + 2]) * fr
    val b10 = data[i010 + 2] + (data[i110 + 2] - data[i010 + 2]) * fr
    val b01 = data[i001 + 2] + (data[i101 + 2] - data[i001 + 2]) * fr
    val b11 = data[i011 + 2] + (data[i111 + 2] - data[i011 + 2]) * fr
    val bc0 = b00 + (b10 - b00) * fg
    val bc1 = b01 + (b11 - b01) * fg
    outRgb[2] = (bc0 + (bc1 - bc0) * fb).coerceIn(0f, 1f)
  }

  /**
   * Required byte count for a packed 2D RGBA8 atlas buffer representing this LUT.
   */
  val rgbaAtlasByteSize: Int
    get() = atlasWidth * atlasHeight * 4

  /**
   * Writes the 2D RGBA8 atlas into [target] starting at position 0, then rewinds [target] to 0
   * for immediate `glTexImage2D` upload without allocating a new direct ByteBuffer.
   */
  fun writeRgbaInto(target: ByteBuffer) {
    require(target.capacity() >= rgbaAtlasByteSize) {
      "Target buffer capacity ${target.capacity()} is smaller than required $rgbaAtlasByteSize bytes"
    }
    target.clear()
    val data = _rgbData
    val s = size
    val cols = gridCols
    val strideB = s * s
    val alpha = 0xFF.toByte()
    for (atlasY in 0 until atlasHeight) {
      val tileRow = atlasY / s
      val g = atlasY % s
      val rowTileBase = tileRow * cols
      val gOffset = g * s
      for (atlasX in 0 until atlasWidth) {
        val tileCol = atlasX / s
        val r = atlasX % s
        val b = rowTileBase + tileCol
        if (b < s) {
          val offset = ((b * strideB) + gOffset + r) * 3
          target.put(floatToByte(data[offset]))
          target.put(floatToByte(data[offset + 1]))
          target.put(floatToByte(data[offset + 2]))
          target.put(alpha)
        } else {
          target.put(0)
          target.put(0)
          target.put(0)
          target.put(alpha)
        }
      }
    }
    target.flip()
  }

  /**
   * Packs the 3D LUT into a 2D RGBA8 direct ByteBuffer atlas (`gridCols x gridRows` tiles of `size x size`)
   * for OpenGL ES 2.0 `GL_TEXTURE_2D` sampling with hardware `GL_LINEAR` interpolation inside each tile.
   */
  fun toRgbaByteBuffer(): ByteBuffer {
    val buffer =
      ByteBuffer.allocateDirect(rgbaAtlasByteSize).order(ByteOrder.nativeOrder())
    writeRgbaInto(buffer)
    return buffer
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is CubeLut) return false
    if (contentHash != other.contentHash) return false
    return size == other.size &&
      title == other.title &&
      _domainMin.contentEquals(other._domainMin) &&
      _domainMax.contentEquals(other._domainMax) &&
      _rgbData.contentEquals(other._rgbData)
  }

  override fun hashCode(): Int = contentHash

  companion object {
    const val MIN_LUT_SIZE = 2
    const val MAX_LUT_SIZE = 65

    private fun floatToByte(value: Float): Byte =
      (value.coerceIn(0f, 1f) * 255.0f + 0.5f).toInt().coerceIn(0, 255).toByte()

    fun identity(size: Int = 17, title: String = "Identity"): CubeLut {
      if (size !in MIN_LUT_SIZE..MAX_LUT_SIZE) {
        throw CubeLutValidationException(
          "Identity LUT size must be in $MIN_LUT_SIZE..$MAX_LUT_SIZE (was $size)",
        )
      }
      val data = FloatArray(size * size * size * 3)
      val scale = 1.0f / (size - 1)
      var idx = 0
      for (b in 0 until size) {
        val fb = b * scale
        for (g in 0 until size) {
          val fg = g * scale
          for (r in 0 until size) {
            data[idx++] = r * scale
            data[idx++] = fg
            data[idx++] = fb
          }
        }
      }
      return CubeLut(title = title, size = size, rgbData = data)
    }

    /**
     * Converts a `[r][g][b]` ARGB integer cube (matching AndroidX Media3 `SingleColorLut.createFromCube`)
     * into a validated `CubeLut`.
     */
    fun fromCube3D(cube: Array<Array<IntArray>>, title: String? = null): CubeLut {
      val size = cube.size
      if (size !in MIN_LUT_SIZE..MAX_LUT_SIZE) {
        throw CubeLutValidationException(
          "Cube LUT size must be in $MIN_LUT_SIZE..$MAX_LUT_SIZE (was $size)",
        )
      }
      val data = FloatArray(size * size * size * 3)
      var idx = 0
      for (b in 0 until size) {
        for (g in 0 until size) {
          for (r in 0 until size) {
            if (cube[r].size != size || cube[r][g].size != size) {
              throw CubeLutValidationException("All 3 cube dimensions must equal $size")
            }
            val color = cube[r][g][b]
            data[idx++] = Color.red(color) / 255.0f
            data[idx++] = Color.green(color) / 255.0f
            data[idx++] = Color.blue(color) / 255.0f
          }
        }
      }
      return CubeLut(title = title, size = size, rgbData = data)
    }
  }
}

/**
 * Streaming, zero-boxing parser for IRIDAS / Adobe `.cube` 3D LUT files.
 *
 * Format support:
 * - **Supported:** Standard 3D `.cube` files (`LUT_3D_SIZE` in `2..65`, maximum supported
 *   dimension `65`, R-fastest / G-middle / B-outer RGB triplet order).
 * - **Supported metadata:** `TITLE`, `LUT_3D_SIZE`, `DOMAIN_MIN`, `DOMAIN_MAX`, plus `#` comments
 *   and blank lines.
 * - **Unsupported (explicitly rejected with [CubeLutValidationException]):** 1D LUTs
 *   (`LUT_1D_SIZE`, `LUT_1D_INPUT_RANGE`) and combined 1D shaper + 3D LUT files.
 */
object CubeLutParser {

  fun parse(text: String): CubeLut = text.reader().buffered().use(::parse)

  fun parse(inputStream: InputStream): CubeLut = inputStream.bufferedReader().use(::parse)

  fun parseOrNull(text: String): CubeLut? = runCatching { parse(text) }.getOrNull()

  fun parseOrNull(inputStream: InputStream): CubeLut? = runCatching { parse(inputStream) }.getOrNull()

  fun parse(reader: BufferedReader): CubeLut {
    var title: String? = null
    var lutSize = -1
    var domainMin = floatArrayOf(0f, 0f, 0f)
    var domainMax = floatArrayOf(1f, 1f, 1f)
    var data: FloatArray? = null
    var floatCount = 0
    var expectedFloatCount = 0
    var lineNumber = 0
    val tokenBuffer = FloatArray(3)

    while (true) {
      val rawLine = reader.readLine() ?: break
      lineNumber++
      val trimmed = stripComment(rawLine).trim()
      if (trimmed.isEmpty()) continue

      when {
        startsWithKeyword(trimmed, "TITLE") -> {
          title = trimmed.substring(5).trim().trim('"').ifBlank { null }
        }
        startsWithKeyword(trimmed, "LUT_1D_SIZE") ||
          startsWithKeyword(trimmed, "LUT_1D_INPUT_RANGE") -> {
          throw CubeLutValidationException(
            "Unsupported 1D or combined 1D-shaper + 3D LUT directive at line $lineNumber; " +
              "only standalone 3D LUTs are supported.",
          )
        }
        startsWithKeyword(trimmed, "LUT_3D_INPUT_RANGE") -> {
          throw CubeLutValidationException(
            "Unsupported LUT_3D_INPUT_RANGE directive at line $lineNumber; " +
              "use DOMAIN_MIN and DOMAIN_MAX instead.",
          )
        }
        startsWithKeyword(trimmed, "LUT_3D_SIZE") -> {
          if (lutSize != -1) {
            throw CubeLutValidationException("Duplicate LUT_3D_SIZE declaration at line $lineNumber.")
          }
          val sizeToken = trimmed.substring(11).trim()
          val parsedSize =
            sizeToken.toIntOrNull()
              ?: throw CubeLutValidationException("Invalid LUT_3D_SIZE '$sizeToken' at line $lineNumber.")
          if (parsedSize !in CubeLut.MIN_LUT_SIZE..CubeLut.MAX_LUT_SIZE) {
            throw CubeLutValidationException(
              "LUT_3D_SIZE $parsedSize out of supported range (${CubeLut.MIN_LUT_SIZE}..${CubeLut.MAX_LUT_SIZE}).",
            )
          }
          lutSize = parsedSize
          expectedFloatCount = parsedSize * parsedSize * parsedSize * 3
          data = FloatArray(expectedFloatCount)
        }
        startsWithKeyword(trimmed, "DOMAIN_MIN") -> {
          parseTriplet(trimmed.substring(10), lineNumber, "DOMAIN_MIN", tokenBuffer)
          domainMin = tokenBuffer.copyOf()
        }
        startsWithKeyword(trimmed, "DOMAIN_MAX") -> {
          parseTriplet(trimmed.substring(10), lineNumber, "DOMAIN_MAX", tokenBuffer)
          domainMax = tokenBuffer.copyOf()
        }
        else -> {
          val target =
            data
              ?: throw CubeLutValidationException(
                "Unexpected entry before LUT_3D_SIZE at line $lineNumber: '$trimmed'",
              )
          if (floatCount + 3 > expectedFloatCount) {
            throw CubeLutValidationException(
              "Too many LUT data entries at line $lineNumber (expected ${expectedFloatCount / 3} rows).",
            )
          }
          parseTriplet(trimmed, lineNumber, "LUT data", tokenBuffer)
          target[floatCount++] = tokenBuffer[0]
          target[floatCount++] = tokenBuffer[1]
          target[floatCount++] = tokenBuffer[2]
        }
      }
    }

    if (lutSize == -1 || data == null) {
      throw CubeLutValidationException("Missing LUT_3D_SIZE header in .cube file.")
    }
    if (floatCount != expectedFloatCount) {
      throw CubeLutValidationException(
        "Incomplete .cube LUT data: expected ${expectedFloatCount / 3} rows, found ${floatCount / 3}.",
      )
    }

    return try {
      CubeLut(
        title = title,
        size = lutSize,
        domainMin = domainMin,
        domainMax = domainMax,
        rgbData = data,
      )
    } catch (e: IllegalArgumentException) {
      throw CubeLutValidationException(e.message ?: "Invalid LUT configuration", e)
    }
  }

  private fun stripComment(line: String): String {
    val idx = line.indexOf('#')
    return if (idx >= 0) line.substring(0, idx) else line
  }

  private fun startsWithKeyword(line: String, keyword: String): Boolean {
    if (!line.startsWith(keyword, ignoreCase = true)) return false
    if (line.length == keyword.length) return true
    val next = line[keyword.length]
    return next.isWhitespace()
  }

  private fun parseTriplet(
    slice: String,
    lineNumber: Int,
    contextLabel: String,
    out: FloatArray,
  ) {
    var pos = 0
    val len = slice.length
    var tokenCount = 0

    while (pos < len) {
      while (pos < len && slice[pos].isWhitespace()) pos++
      if (pos >= len) break
      val start = pos
      while (pos < len && !slice[pos].isWhitespace()) pos++
      if (tokenCount >= 3) {
        throw CubeLutValidationException(
          "Expected 3 values for $contextLabel at line $lineNumber, found more.",
        )
      }
      val token = slice.substring(start, pos)
      val value =
        token.toFloatOrNull()
          ?: throw CubeLutValidationException(
            "Invalid float '$token' in $contextLabel at line $lineNumber.",
          )
      if (!value.isFinite()) {
        throw CubeLutValidationException(
          "Non-finite value '$token' in $contextLabel at line $lineNumber.",
        )
      }
      out[tokenCount++] = value
    }

    if (tokenCount != 3) {
      throw CubeLutValidationException(
        "Expected 3 values for $contextLabel at line $lineNumber, found $tokenCount.",
      )
    }
  }
}
