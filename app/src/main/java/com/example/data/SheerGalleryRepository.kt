package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.camera.ImageProcessingException
import com.example.camera.JpegImageDecoder
import com.example.camera.SheerImageProcessor
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerImagingProfiles
import com.example.model.AspectRatioOption
import com.example.model.SheerPhoto
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Queries and stores SHEER-captured photographs without requesting broad storage permissions.
 * Preserves aspect ratio, applies imaging profiles, retains profile identity,
 * and stores app-private originals for processed frames.
 */
class SheerGalleryRepository internal constructor(
  private val context: Context,
  private val imageDecoder: JpegImageDecoder,
) {

  constructor(context: Context) : this(context, SheerImageProcessor.SystemJpegImageDecoder)

  private val legacyPhotosDir: File
    get() = File(context.filesDir, "sheer_photos").apply { if (!exists()) mkdirs() }

  private val originalsDir: File
    get() = File(context.filesDir, "sheer_originals").apply { if (!exists()) mkdirs() }

  fun createTempCaptureFile(): File =
    File(context.cacheDir, "sheer_capture_${UUID.randomUUID()}.jpg")

  fun originalCaptureFileFor(displayName: String): File {
    val baseName = displayName.substringBeforeLast('.')
    return File(originalsDir, "$baseName.jpg")
  }

  suspend fun finalizeCapturedPhoto(
    tempCaptureFile: File,
    presetCode: String,
    presetName: String = "",
    targetAspectRatio: AspectRatioOption,
    imagingProfile: ImagingProfileSpec = SheerImagingProfiles.Neutral,
  ): SheerPhoto =
    withContext(Dispatchers.IO) {
      val croppedTemp = File(context.cacheDir, "sheer_processed_${UUID.randomUUID()}.jpg")
      try {
        val timestampMs = System.currentTimeMillis()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMs))
        val safeCode = presetCode.replace("-", "").uppercase(Locale.US)
        val displayName = "SHEER_${safeCode}_$timestamp"

        if (!imagingProfile.isIdentity && tempCaptureFile.exists() && tempCaptureFile.length() > 0L) {
          val backupFile = originalCaptureFileFor(displayName)
          val backupTmp = File(originalsDir, ".${backupFile.name}.${System.nanoTime()}.tmp")
          runCatching {
            tempCaptureFile.copyTo(backupTmp, overwrite = true)
            if (backupFile.exists()) backupFile.delete()
            if (!backupTmp.renameTo(backupFile)) {
              backupTmp.copyTo(backupFile, overwrite = true)
              backupTmp.delete()
            }
          }.onFailure {
            backupTmp.delete()
          }
        }

        val profileLabel =
          if (presetName.isNotBlank() && !presetName.equals(presetCode, ignoreCase = true)) {
            "SHEER $presetCode $presetName"
          } else {
            "SHEER ${presetName.ifBlank { presetCode }}"
          }

        val processed =
          SheerImageProcessor.processCapturedJpeg(
            sourceFile = tempCaptureFile,
            outputFile = croppedTemp,
            aspectRatioOption = targetAspectRatio,
            imagingProfile = imagingProfile,
            profileLabel = profileLabel,
            imageDecoder = imageDecoder,
          )

        if (!imagingProfile.isIdentity) {
          if (!processed.wasProfileProcessed ||
            processed.outputFile != croppedTemp ||
            !croppedTemp.exists() ||
            croppedTemp.length() <= 0L
          ) {
            throw ImageProcessingException(
              "Unable to save ${imagingProfile.displayName} photo because processing did not complete.",
            )
          }
        }

        val sourceToPersist = processed.outputFile
        val sizeBytes = sourceToPersist.length()
        val resolvedProfileCode = parseProfileCode(displayName) ?: presetCode

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          saveToMediaStoreQPlus(
            sourceFile = sourceToPersist,
            displayName = displayName,
            width = processed.orientedWidth,
            height = processed.orientedHeight,
            sizeBytes = sizeBytes,
            dateAddedSeconds = timestampMs / 1000L,
            profileCode = resolvedProfileCode,
          )
        } else {
          saveToLegacyStorage(
            sourceFile = sourceToPersist,
            displayName = displayName,
            width = processed.orientedWidth,
            height = processed.orientedHeight,
            dateAddedSeconds = timestampMs / 1000L,
            profileCode = resolvedProfileCode,
          )
        }
      } finally {
        tempCaptureFile.delete()
        croppedTemp.delete()
      }
    }

  private fun saveToMediaStoreQPlus(
    sourceFile: File,
    displayName: String,
    width: Int,
    height: Int,
    sizeBytes: Long,
    dateAddedSeconds: Long,
    profileCode: String,
  ): SheerPhoto {
    val resolver = context.contentResolver
    val values =
      ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "$displayName.jpg")
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SHEER")
        if (width > 0 && height > 0) {
          put(MediaStore.MediaColumns.WIDTH, width)
          put(MediaStore.MediaColumns.HEIGHT, height)
        }
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }

    val uri =
      resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Unable to create MediaStore entry for captured frame.")

    try {
      resolver.openOutputStream(uri)?.use { out ->
        sourceFile.inputStream().use { input -> input.copyTo(out) }
      } ?: error("Unable to open MediaStore output stream.")

      val publishValues =
        ContentValues().apply {
          put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
      resolver.update(uri, publishValues, null, null)

      val id = runCatching { ContentUris.parseId(uri) }.getOrDefault(System.nanoTime())
      return SheerPhoto(
        id = id,
        uri = uri,
        displayName = displayName,
        dateAddedSeconds = dateAddedSeconds,
        width = width,
        height = height,
        sizeBytes = sizeBytes,
        profileCode = profileCode,
      )
    } catch (t: Throwable) {
      runCatching { resolver.delete(uri, null, null) }
      throw t
    }
  }

  private fun saveToLegacyStorage(
    sourceFile: File,
    displayName: String,
    width: Int,
    height: Int,
    dateAddedSeconds: Long,
    profileCode: String,
  ): SheerPhoto {
    val destFile = File(legacyPhotosDir, "$displayName.jpg")
    val stagingFile = File(legacyPhotosDir, ".${destFile.name}.${System.nanoTime()}.tmp")
    var moved = false
    try {
      sourceFile.copyTo(stagingFile, overwrite = true)
      if (destFile.exists() && !destFile.delete()) {
        throw IllegalStateException("Unable to overwrite destination photo file.")
      }
      if (!stagingFile.renameTo(destFile)) {
        stagingFile.copyTo(destFile, overwrite = true)
        stagingFile.delete()
      }
      moved = true
      return SheerPhoto(
        id = destFile.absolutePath.hashCode().toLong(),
        uri = Uri.fromFile(destFile),
        displayName = displayName,
        dateAddedSeconds = dateAddedSeconds,
        width = width,
        height = height,
        sizeBytes = destFile.length(),
        profileCode = profileCode,
      )
    } finally {
      stagingFile.delete()
      if (!moved) {
        destFile.delete()
      }
    }
  }

  suspend fun loadSheerPhotos(): List<SheerPhoto> =
    withContext(Dispatchers.IO) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        queryMediaStorePhotos()
      } else {
        queryLegacyFiles()
      }
    }

  suspend fun deletePhoto(photo: SheerPhoto): Boolean =
    withContext(Dispatchers.IO) {
      runCatching {
          val deleted =
            if (photo.uri.scheme == "file") {
              val path = photo.uri.path ?: return@runCatching false
              File(path).delete()
            } else {
              context.contentResolver.delete(photo.uri, null, null) > 0
            }
          if (deleted) {
            originalCaptureFileFor(photo.displayName).delete()
          }
          deleted
        }
        .getOrDefault(false)
    }

  private fun queryMediaStorePhotos(): List<SheerPhoto> {
    val photos = mutableListOf<SheerPhoto>()
    val projection =
      arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.DATE_ADDED,
        MediaStore.Images.Media.WIDTH,
        MediaStore.Images.Media.HEIGHT,
        MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.ORIENTATION,
      )
    val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
    val selectionArgs = arrayOf("%Pictures/SHEER%")
    val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

    runCatching {
      context.contentResolver
        .query(
          MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          projection,
          selection,
          selectionArgs,
          sortOrder,
        )
        ?.use { cursor ->
          val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
          val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
          val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
          val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
          val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
          val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
          val orientCol = cursor.getColumnIndex(MediaStore.Images.Media.ORIENTATION)

          while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            val contentUri =
              ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            val name = cursor.getString(nameCol) ?: "SHEER Frame"
            var width = cursor.getInt(widthCol)
            var height = cursor.getInt(heightCol)
            val orientationDeg = if (orientCol >= 0) cursor.getInt(orientCol) else 0

            if (width <= 0 || height <= 0) {
              val inspected = inspectUriDimensions(contentUri)
              width = inspected.first
              height = inspected.second
            } else if (orientationDeg == 90 || orientationDeg == 270) {
              val exifOrient = readUriExifOrientation(contentUri)
              if (SheerImageProcessor.isOrientationSwapped(exifOrient)) {
                val swapped = height to width
                width = swapped.first
                height = swapped.second
              }
            }

            photos.add(
              SheerPhoto(
                id = id,
                uri = contentUri,
                displayName = name,
                dateAddedSeconds = cursor.getLong(dateCol),
                width = width,
                height = height,
                sizeBytes = cursor.getLong(sizeCol),
                profileCode = parseProfileCode(name),
              ),
            )
          }
        }
    }
    return photos
  }

  private fun inspectUriDimensions(uri: Uri): Pair<Int, Int> {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
          BitmapFactory.decodeStream(stream, null, bounds)
        }
        val orientation = readUriExifOrientation(uri)
        SheerImageProcessor.orientedDimensions(
          bounds.outWidth.coerceAtLeast(0),
          bounds.outHeight.coerceAtLeast(0),
          orientation,
        )
      }
      .getOrDefault(0 to 0)
  }

  private fun readUriExifOrientation(uri: Uri): Int {
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
          ExifInterface(stream)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
      }
      .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
  }

  private fun queryLegacyFiles(): List<SheerPhoto> {
    val files =
      legacyPhotosDir.listFiles { file ->
          file.isFile && (file.extension.equals("jpg", true) || file.extension.equals("jpeg", true))
        }
        ?.sortedByDescending { it.lastModified() }
        ?: return emptyList()

    return files.mapIndexed { index, file ->
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(file.absolutePath, bounds)
      val exifOrientation =
        runCatching {
            ExifInterface(file.absolutePath)
              .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
          }
          .getOrDefault(ExifInterface.ORIENTATION_NORMAL)

      val (orientedW, orientedH) =
        SheerImageProcessor.orientedDimensions(
          bounds.outWidth.coerceAtLeast(0),
          bounds.outHeight.coerceAtLeast(0),
          exifOrientation,
        )

      val name = file.nameWithoutExtension
      SheerPhoto(
        id = file.absolutePath.hashCode().toLong() + index,
        uri = Uri.fromFile(file),
        displayName = name,
        dateAddedSeconds = file.lastModified() / 1000L,
        width = orientedW,
        height = orientedH,
        sizeBytes = file.length(),
        profileCode = parseProfileCode(name),
      )
    }
  }

  companion object {
    private val LEGACY_CODE_REGEX = Regex("SHEER_(SH)(\\d{2})", RegexOption.IGNORE_CASE)
    private val CAMERA_NAME_REGEX =
      Regex("SHEER_(JUNE|MABEL|FRANKIE)(?:_|\\b)", RegexOption.IGNORE_CASE)

    fun parseProfileCode(displayName: String): String? {
      LEGACY_CODE_REGEX.find(displayName)?.let { match ->
        return "${match.groupValues[1].uppercase(Locale.US)}-${match.groupValues[2]}"
      }
      CAMERA_NAME_REGEX.find(displayName)?.let { match ->
        return match.groupValues[1].lowercase(Locale.US)
          .replaceFirstChar { it.titlecase(Locale.US) }
      }
      return null
    }
  }
}
