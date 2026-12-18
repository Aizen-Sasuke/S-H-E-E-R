package com.example.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerBitmapEffectProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.model.AspectRatioOption
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

data class CropRect(
  val left: Int,
  val top: Int,
  val width: Int,
  val height: Int,
  val needsCrop: Boolean,
)

data class ProcessedImageResult(
  val outputFile: File,
  val orientedWidth: Int,
  val orientedHeight: Int,
  val wasCropped: Boolean,
  val wasProfileProcessed: Boolean,
  val orientationNormalized: Boolean,
)

/**
 * Pure geometry, EXIF-aware cropping, and full-resolution imaging profile pipeline
 * so saved photos match both the viewfinder aspect ratio and selected imaging profile.
 */
object SheerImageProcessor {

  private const val ASPECT_TOLERANCE = 0.015f
  private const val JPEG_SAVE_QUALITY = 95

  fun isOrientationSwapped(exifOrientation: Int): Boolean =
    exifOrientation == ExifInterface.ORIENTATION_ROTATE_90 ||
      exifOrientation == ExifInterface.ORIENTATION_ROTATE_270 ||
      exifOrientation == ExifInterface.ORIENTATION_TRANSPOSE ||
      exifOrientation == ExifInterface.ORIENTATION_TRANSVERSE

  fun orientedDimensions(
    rawWidth: Int,
    rawHeight: Int,
    exifOrientation: Int,
  ): Pair<Int, Int> =
    if (isOrientationSwapped(exifOrientation)) {
      rawHeight to rawWidth
    } else {
      rawWidth to rawHeight
    }

  fun computeCenterCropRect(
    width: Int,
    height: Int,
    targetAspectRatio: Float,
  ): CropRect {
    require(width > 0 && height > 0) { "Image dimensions must be positive ($width x $height)" }
    require(targetAspectRatio > 0f) { "Target aspect ratio must be positive ($targetAspectRatio)" }

    val currentRatio = width.toFloat() / height.toFloat()
    if (abs(currentRatio - targetAspectRatio) <= ASPECT_TOLERANCE) {
      return CropRect(left = 0, top = 0, width = width, height = height, needsCrop = false)
    }

    return if (currentRatio > targetAspectRatio) {
      val cropHeight = height
      val cropWidth = (height * targetAspectRatio).roundToInt().coerceIn(1, width)
      val left = ((width - cropWidth) / 2).coerceIn(0, width - cropWidth)
      CropRect(left = left, top = 0, width = cropWidth, height = cropHeight, needsCrop = true)
    } else {
      val cropWidth = width
      val cropHeight = (width / targetAspectRatio).roundToInt().coerceIn(1, height)
      val top = ((height - cropHeight) / 2).coerceIn(0, height - cropHeight)
      CropRect(left = 0, top = top, width = cropWidth, height = cropHeight, needsCrop = true)
    }
  }

  /**
   * Maps a crop rectangle expressed in EXIF-oriented coordinates back into raw encoded pixel coordinates.
   */
  fun mapOrientedRectToRaw(
    orientedRect: CropRect,
    rawWidth: Int,
    rawHeight: Int,
    exifOrientation: Int,
  ): Rect {
    val oLeft = orientedRect.left
    val oTop = orientedRect.top
    val oRight = oLeft + orientedRect.width
    val oBottom = oTop + orientedRect.height

    val (rLeft, rTop, rRight, rBottom) =
      when (exifOrientation) {
        ExifInterface.ORIENTATION_ROTATE_90 ->
          intArrayOf(oTop, rawHeight - oRight, oBottom, rawHeight - oLeft)
        ExifInterface.ORIENTATION_ROTATE_180 ->
          intArrayOf(rawWidth - oRight, rawHeight - oBottom, rawWidth - oLeft, rawHeight - oTop)
        ExifInterface.ORIENTATION_ROTATE_270 ->
          intArrayOf(rawWidth - oBottom, oLeft, rawWidth - oTop, oRight)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
          intArrayOf(rawWidth - oRight, oTop, rawWidth - oLeft, oBottom)
        ExifInterface.ORIENTATION_FLIP_VERTICAL ->
          intArrayOf(oLeft, rawHeight - oBottom, oRight, rawHeight - oTop)
        ExifInterface.ORIENTATION_TRANSPOSE ->
          intArrayOf(oTop, oLeft, oBottom, oRight)
        ExifInterface.ORIENTATION_TRANSVERSE ->
          intArrayOf(rawWidth - oBottom, rawHeight - oRight, rawWidth - oTop, rawHeight - oLeft)
        else ->
          intArrayOf(oLeft, oTop, oRight, oBottom)
      }

    return Rect(
      rLeft.coerceIn(0, rawWidth - 1),
      rTop.coerceIn(0, rawHeight - 1),
      rRight.coerceIn(1, rawWidth),
      rBottom.coerceIn(1, rawHeight),
    )
  }

  fun orientationMatrix(exifOrientation: Int): Matrix =
    Matrix().apply {
      when (exifOrientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
          postRotate(90f)
          postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
          postRotate(270f)
          postScale(-1f, 1f)
        }
      }
    }

  /**
   * Ensures [sourceFile] matches [aspectRatioOption] and [imagingProfile].
   * If neither cropping nor profile processing is needed, returns [sourceFile] untouched with zero re-encoding.
   */
  fun processCapturedJpeg(
    sourceFile: File,
    outputFile: File,
    aspectRatioOption: AspectRatioOption,
    imagingProfile: ImagingProfileSpec = SheerImagingProfiles.Neutral,
    profileLabel: String? = null,
  ): ProcessedImageResult {
    val exif = runCatching { ExifInterface(sourceFile.absolutePath) }.getOrNull()
    val exifOrientation =
      exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ?: ExifInterface.ORIENTATION_NORMAL

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
    val rawWidth = bounds.outWidth
    val rawHeight = bounds.outHeight
    if (rawWidth <= 0 || rawHeight <= 0) {
      return ProcessedImageResult(
        outputFile = sourceFile,
        orientedWidth = 0,
        orientedHeight = 0,
        wasCropped = false,
        wasProfileProcessed = false,
        orientationNormalized = false,
      )
    }

    val (orientedW, orientedH) = orientedDimensions(rawWidth, rawHeight, exifOrientation)
    val isLandscape = orientedW > orientedH
    val targetRatio = aspectRatioOption.targetRatioForOrientation(isLandscape)
    val cropRect = computeCenterCropRect(orientedW, orientedH, targetRatio)
    val needsProfile = !imagingProfile.isIdentity

    if (!cropRect.needsCrop && !needsProfile) {
      return ProcessedImageResult(
        outputFile = sourceFile,
        orientedWidth = orientedW,
        orientedHeight = orientedH,
        wasCropped = false,
        wasProfileProcessed = false,
        orientationNormalized = false,
      )
    }

    val decodedBitmap =
      if (cropRect.needsCrop) {
        val rawRect = mapOrientedRectToRaw(cropRect, rawWidth, rawHeight, exifOrientation)
        decodeRegionOrFallback(sourceFile, rawRect)
      } else {
        BitmapFactory.decodeFile(sourceFile.absolutePath)
      }
        ?: return ProcessedImageResult(
          outputFile = sourceFile,
          orientedWidth = orientedW,
          orientedHeight = orientedH,
          wasCropped = false,
          wasProfileProcessed = false,
          orientationNormalized = false,
        )

    val orientedBitmap =
      if (exifOrientation != ExifInterface.ORIENTATION_NORMAL &&
        exifOrientation != ExifInterface.ORIENTATION_UNDEFINED
      ) {
        val matrix = orientationMatrix(exifOrientation)
        val rotated =
          Bitmap.createBitmap(
            decodedBitmap,
            0,
            0,
            decodedBitmap.width,
            decodedBitmap.height,
            matrix,
            true,
          )
        if (rotated !== decodedBitmap) {
          decodedBitmap.recycle()
        }
        rotated
      } else {
        decodedBitmap
      }

    var finalBitmap = orientedBitmap
    try {
      if (needsProfile) {
        val processedBitmap = SheerBitmapEffectProcessor.applyInPlace(orientedBitmap, imagingProfile)
        if (processedBitmap !== orientedBitmap) {
          orientedBitmap.recycle()
        }
        finalBitmap = processedBitmap
      }

      FileOutputStream(outputFile).use { stream ->
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_SAVE_QUALITY, stream)
      }
      copySafeExifMetadata(
        source = exif,
        targetPath = outputFile.absolutePath,
        width = finalBitmap.width,
        height = finalBitmap.height,
        profileLabel = profileLabel,
      )
      return ProcessedImageResult(
        outputFile = outputFile,
        orientedWidth = finalBitmap.width,
        orientedHeight = finalBitmap.height,
        wasCropped = cropRect.needsCrop,
        wasProfileProcessed = needsProfile,
        orientationNormalized = true,
      )
    } finally {
      finalBitmap.recycle()
    }
  }

  private fun decodeRegionOrFallback(sourceFile: File, rawRect: Rect): Bitmap? {
    val regionDecoded =
      runCatching {
          val decoder =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
              BitmapRegionDecoder.newInstance(sourceFile.absolutePath)
            } else {
              @Suppress("DEPRECATION")
              BitmapRegionDecoder.newInstance(sourceFile.absolutePath, false)
            }
          try {
            decoder.decodeRegion(rawRect, BitmapFactory.Options())
          } finally {
            decoder.recycle()
          }
        }
        .getOrNull()

    if (regionDecoded != null) return regionDecoded

    val fullBitmap = BitmapFactory.decodeFile(sourceFile.absolutePath) ?: return null
    val safeLeft = rawRect.left.coerceIn(0, (fullBitmap.width - 1).coerceAtLeast(0))
    val safeTop = rawRect.top.coerceIn(0, (fullBitmap.height - 1).coerceAtLeast(0))
    val safeWidth = rawRect.width().coerceIn(1, fullBitmap.width - safeLeft)
    val safeHeight = rawRect.height().coerceIn(1, fullBitmap.height - safeTop)
    val cropped = Bitmap.createBitmap(fullBitmap, safeLeft, safeTop, safeWidth, safeHeight)
    if (cropped !== fullBitmap) {
      fullBitmap.recycle()
    }
    return cropped
  }

  private fun copySafeExifMetadata(
    source: ExifInterface?,
    targetPath: String,
    width: Int,
    height: Int,
    profileLabel: String?,
  ) {
    runCatching {
      val dest = ExifInterface(targetPath)
      if (source != null) {
        val tags =
          listOf(
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_ISO_SPEED_RATINGS,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE,
          )
        tags.forEach { tag ->
          val value = source.getAttribute(tag)
          if (!value.isNullOrEmpty()) {
            dest.setAttribute(tag, value)
          }
        }
      }
      if (!profileLabel.isNullOrBlank()) {
        dest.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, profileLabel)
        dest.setAttribute(ExifInterface.TAG_SOFTWARE, "SHEER")
      }
      dest.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
      dest.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, width.toString())
      dest.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, height.toString())
      dest.saveAttributes()
    }
  }
}
