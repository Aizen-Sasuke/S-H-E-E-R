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
    val nr = ((r - _domainMin[0]) * _domainInvRange[0]).coerceIn(0f, 1f)
    val ng = ((g - _domainMin[1]) * _domainInvRange[1]).coerceIn(0f, 1f)
    val nb = ((b - _domainMin[2]) * _domainInvRange[2]).coerceIn(0f, 1f)

    val maxIdx = size - 1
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

    val strideG = size
    val strideB = size * size

    val i000 = ((b0 * strideB) + (g0 * strideG) + r0) * 3
    val i100 = ((b0 * strideB) + (g0 * strideG) + r1) * 3
    val i010 = ((b0 * strideB) + (g1 * strideG) + r0) * 3
    val i110 = ((b0 * strideB) + (g1 * strideG) + r1) * 3

    val i001 = ((b1 * strideB) + (g0 * strideG) + r0) * 3
    val i101 = ((b1 * strideB) + (g0 * strideG) + r1) * 3
    val i011 = ((b1 * strideB) + (g1 * strideG) + r0) * 3
    val i111 = ((b1 * strideB) + (g1 * strideG) + r1) * 3

    for (c in 0..2) {
      val c00 = _rgbData[i000 + c] + (_rgbData[i100 + c] - _rgbData[i000 + c]) * fr
      val c10 = _rgbData[i010 + c] + (_rgbData[i110 + c] - _rgbData[i010 + c]) * fr
      val c01 = _rgbData[i001 + c] + (_rgbData[i101 + c] - _rgbData[i001 + c]) * fr
      val c11 = _rgbData[i011 + c] + (_rgbData[i111 + c] - _rgbData[i011 + c]) * fr

      val c0 = c00 + (c10 - c00) * fg
      val c1 = c01 + (c11 - c01) * fg

      outRgb[c] = (c0 + (c1 - c0) * fb).coerceIn(0f, 1f)
    }
  }

  /**
   * Packs the 3D LUT into a 2D RGBA8 direct ByteBuffer atlas (`gridCols x gridRows` tiles of `size x size`)
   * for OpenGL ES 2.0 `GL_TEXTURE_2D` sampling with hardware `GL_LINEAR` interpolation inside each tile.
   */
  fun toRgbaByteBuffer(): ByteBuffer {
    val buffer =
      ByteBuffer.allocateDirect(atlasWidth * atlasHeight * 4).order(ByteOrder.nativeOrder())
    val strideB = size * size
    for (atlasY in 0 until atlasHeight) {
      val tileRow = atlasY / size
      val g = atlasY % size
      for (atlasX in 0 until atlasWidth) {
        val tileCol = atlasX / size
        val r = atlasX % size
        val b = tileRow * gridCols + tileCol
        if (b < size) {
          val offset = ((b * strideB) + (g * size) + r) * 3
          buffer.put(floatToByte(_rgbData[offset]))
          buffer.put(floatToByte(_rgbData[offset + 1]))
          buffer.put(floatToByte(_rgbData[offset + 2]))
          buffer.put(0xFF.toByte())
        } else {
          buffer.put(0)
          buffer.put(0)
          buffer.put(0)
          buffer.put(0xFF.toByte())
        }
      }
    }
    buffer.position(0)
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
