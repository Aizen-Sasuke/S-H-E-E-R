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
import com.example.model.PhotoCaptureInfo
import com.example.model.PhotoSavingMode
import com.example.model.SheerPhoto
import com.example.model.SheerPhotoMetadataFormatter
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class OriginalBackupException(
  message: String,
  cause: Throwable? = null,
) : IllegalStateException(message, cause)

internal interface BackupStorageOps {
  fun stageBackup(source: File, stagedDest: File)

  fun promoteBackup(staged: File, destination: File, expectedDir: File)
}

internal interface SavedPhotoRollbackOps {
  fun rollbackPhoto(photo: SheerPhoto): Boolean
}

data class BulkDeleteResult(
  val deletedPhotos: List<SheerPhoto>,
  val failedPhotos: List<SheerPhoto>,
) {
  val deletedCount: Int
    get() = deletedPhotos.size

  val failedCount: Int
    get() = failedPhotos.size

  val allSucceeded: Boolean
    get() = failedPhotos.isEmpty()
}

/**
 * Queries and stores SHEER-captured photographs without requesting broad storage permissions.
 * Preserves aspect ratio, applies imaging profiles, retains profile identity,
 * and stores app-private originals for processed frames.
 */
open class SheerGalleryRepository internal constructor(
  private val context: Context,
  private val imageDecoder: JpegImageDecoder,
  private val backupOps: BackupStorageOps = DefaultBackupStorageOps,
  private val rollbackOps: SavedPhotoRollbackOps? = null,
) {

  constructor(context: Context) : this(context, SheerImageProcessor.SystemJpegImageDecoder)

  private object DefaultBackupStorageOps : BackupStorageOps {
    override fun stageBackup(source: File, stagedDest: File) {
      if (!source.isFile || source.length() <= 0L) {
        throw IOException("Source capture file is missing or empty.")
      }
      source.copyTo(stagedDest, overwrite = true)
      if (!stagedDest.isFile || stagedDest.length() != source.length()) {
        throw IOException("Staged original backup could not be verified.")
      }
    }

    override fun promoteBackup(staged: File, destination: File, expectedDir: File) {
      val canonicalExpectedDir = expectedDir.canonicalFile
      val canonicalDest = destination.canonicalFile
      if (canonicalDest.parentFile != canonicalExpectedDir) {
        throw IOException("Backup destination escapes originals directory.")
      }
      if (!staged.isFile || staged.length() <= 0L) {
        throw IOException("Staged original backup is missing or empty.")
      }
      if (canonicalDest.exists()) {
        throw IOException("Backup destination already exists: ${canonicalDest.name}")
      }
      val expectedBytes = staged.length()
      if (!staged.renameTo(canonicalDest)) {
        var copied = false
        try {
          staged.copyTo(canonicalDest, overwrite = false)
          if (!canonicalDest.isFile || canonicalDest.length() != expectedBytes) {
            throw IOException("Promoted original backup could not be verified.")
          }
          copied = true
        } finally {
          if (!copied && canonicalDest.exists()) {
            canonicalDest.delete()
          }
        }
        staged.delete()
      }
      if (!canonicalDest.isFile || canonicalDest.length() != expectedBytes) {
        throw IOException("Promoted original backup failed integrity check.")
      }
    }
  }

  private val legacyPhotosDir: File
    get() = File(context.filesDir, "sheer_photos").apply { if (!exists()) mkdirs() }

  private val originalsDir: File
    get() = File(context.filesDir, "sheer_originals").apply { if (!exists()) mkdirs() }

  open fun createTempCaptureFile(): File =
    File(context.cacheDir, "sheer_capture_${UUID.randomUUID()}.jpg")

  fun originalCaptureFileFor(displayName: String): File {
    val baseName = displayName.substringBeforeLast('.')
    return File(originalsDir, "$baseName.jpg")
  }

  open suspend fun findReadableOriginalBackup(photo: SheerPhoto): File? =
    withContext(Dispatchers.IO) {
      resolveReadableOriginalBackup(photo)
    }

  open suspend fun loadPhotoCaptureInfo(photo: SheerPhoto): PhotoCaptureInfo =
    withContext(Dispatchers.IO) {
      val readableBackup = resolveReadableOriginalBackup(photo)
      val exifDetails = readPhotoExifDetails(photo.uri)
      val resolvedProfile =
        SheerPhotoMetadataFormatter.resolveProfileDisplayName(
          profileCode = photo.profileCode,
          imageDescription = exifDetails.imageDescription,
        )
      val resolvedDateSeconds =
        photo.dateAddedSeconds.takeIf { it > 0L }
          ?: SheerPhotoMetadataFormatter.parseExifDateTimeSeconds(exifDetails.dateTimeRaw)
      val width = photo.width.coerceAtLeast(0)
      val height = photo.height.coerceAtLeast(0)
      val sizeBytes = photo.sizeBytes.coerceAtLeast(0L)

      PhotoCaptureInfo(
        photoId = photo.id,
        profileName = resolvedProfile,
        dateTakenSeconds = resolvedDateSeconds,
        width = width,
        height = height,
        aspectRatioLabel = SheerPhotoMetadataFormatter.formatAspectRatio(width, height),
        sizeBytes = sizeBytes,
        hasOriginalBackup = readableBackup != null,
        originalBackupUri = readableBackup?.let { Uri.fromFile(it) },
      )
    }

  private fun resolveReadableOriginalBackup(photo: SheerPhoto): File? {
    return runCatching {
        val candidate = originalCaptureFileFor(photo.displayName).canonicalFile
        val expectedDir = originalsDir.canonicalFile
        if (candidate.parentFile != expectedDir) return@runCatching null
        if (!candidate.isFile || !candidate.canRead() || candidate.length() < 3L) {
          return@runCatching null
        }
        val header = ByteArray(3)
        val bytesRead = candidate.inputStream().use { it.read(header) }
        val isJpegHeader =
          bytesRead == 3 &&
            (header[0].toInt() and 0xFF) == 0xFF &&
            (header[1].toInt() and 0xFF) == 0xD8 &&
            (header[2].toInt() and 0xFF) == 0xFF
        if (!isJpegHeader) return@runCatching null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(candidate.absolutePath, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) candidate else null
      }
      .getOrNull()
  }

  private data class ExifSummary(
    val imageDescription: String? = null,
    val dateTimeRaw: String? = null,
  )

  private fun readPhotoExifDetails(uri: Uri): ExifSummary {
    return runCatching {
        val exif =
          if (uri.scheme == "file") {
            val path = uri.path ?: return@runCatching ExifSummary()
            ExifInterface(path)
          } else {
            context.contentResolver.openInputStream(uri)?.use { stream ->
              ExifInterface(stream)
            } ?: return@runCatching ExifSummary()
          }
        ExifSummary(
          imageDescription = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION),
          dateTimeRaw = exif.getAttribute(ExifInterface.TAG_DATETIME),
        )
      }
      .getOrDefault(ExifSummary())
  }

  suspend fun finalizeCapturedPhoto(
    tempCaptureFile: File,
    presetCode: String,
    presetName: String = "",
    targetAspectRatio: AspectRatioOption,
    imagingProfile: ImagingProfileSpec = SheerImagingProfiles.Neutral,
    photoSavingMode: PhotoSavingMode = PhotoSavingMode.SAVE_BOTH,
  ): SheerPhoto =
    withContext(Dispatchers.IO) {
      val croppedTemp = File(context.cacheDir, "sheer_processed_${UUID.randomUUID()}.jpg")
      var backupTmp: File? = null
      var targetBackupFile: File? = null
      var savedPhoto: SheerPhoto? = null
      var backupPromoted = false
      var rollbackAttempted = false
      try {
        val timestampMs = System.currentTimeMillis()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMs))
        val safeCode = presetCode.replace("-", "").uppercase(Locale.US)
        val displayName = resolveUniqueDisplayName("SHEER_${safeCode}_$timestamp")

        val shouldCreateBackup =
          photoSavingMode.shouldSaveOriginalBackup &&
            !imagingProfile.isIdentity

        if (shouldCreateBackup) {
          if (!tempCaptureFile.isFile || tempCaptureFile.length() <= 0L) {
            throw OriginalBackupException(
              "Unable to save original backup because the captured image is unavailable.",
            )
          }
          val backupFile = originalCaptureFileFor(displayName)
          val stagedBackup = File(originalsDir, ".${backupFile.name}.${System.nanoTime()}.tmp")
          backupTmp = stagedBackup
          try {
            backupOps.stageBackup(tempCaptureFile, stagedBackup)
          } catch (cancel: CancellationException) {
            throw cancel
          } catch (t: Throwable) {
            stagedBackup.delete()
            backupTmp = null
            throw OriginalBackupException(
              "Unable to save original backup. Capture was canceled and your saving mode was not changed.",
              t,
            )
          }
          targetBackupFile = backupFile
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

        val persisted =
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
        savedPhoto = persisted

        // Promote the staged original backup ONLY after the filtered photo is durably saved.
        // In SAVE_BOTH, failure to retain the backup rolls back the newly saved photo and fails.
        if (shouldCreateBackup) {
          val staged = backupTmp
          val destination = targetBackupFile
          if (staged == null || destination == null) {
            rollbackAttempted = true
            val rolledBack = safeRollbackSavedPhoto(persisted)
            throw OriginalBackupException(rollbackFailureMessage(rolledBack))
          }
          val expectedDir = originalsDir.canonicalFile
          val destExistedBefore = runCatching { destination.canonicalFile.exists() }.getOrDefault(true)
          try {
            backupOps.promoteBackup(staged, destination, expectedDir)
            backupPromoted = true
          } catch (t: Throwable) {
            if (!destExistedBefore) {
              runCatching {
                val canonicalDest = destination.canonicalFile
                if (canonicalDest.parentFile == expectedDir && canonicalDest.isFile) {
                  canonicalDest.delete()
                }
              }
            }
            rollbackAttempted = true
            val rolledBack = safeRollbackSavedPhoto(persisted)
            if (t is CancellationException) throw t
            throw OriginalBackupException(rollbackFailureMessage(rolledBack), t)
          }
        }

        persisted
      } catch (cancel: CancellationException) {
        val persisted = savedPhoto
        if (persisted != null &&
          photoSavingMode.shouldSaveOriginalBackup &&
          !imagingProfile.isIdentity &&
          !backupPromoted &&
          !rollbackAttempted
        ) {
          rollbackAttempted = true
          safeRollbackSavedPhoto(persisted)
        }
        throw cancel
      } finally {
        tempCaptureFile.delete()
        croppedTemp.delete()
        backupTmp?.delete()
      }
    }

  private fun rollbackFailureMessage(rolledBack: Boolean): String =
    if (rolledBack) {
      "Unable to save original backup. The new photo was rolled back."
    } else {
      "Unable to save original backup, and the new photo could not be removed automatically. Please check your gallery."
    }

  /**
   * Removes ONLY the newly saved photo record/file during a SAVE_BOTH rollback.
   * Never touches `sheer_originals` so unrelated captures' backups are strictly protected.
   */
  private fun safeRollbackSavedPhoto(photo: SheerPhoto): Boolean {
    return runCatching {
        val overrideOps = rollbackOps
        if (overrideOps != null) {
          overrideOps.rollbackPhoto(photo)
        } else {
          deleteSavedPhotoOnly(photo)
        }
      }
      .getOrDefault(false)
  }

  private fun deleteSavedPhotoOnly(photo: SheerPhoto): Boolean {
    if (!isWithinSheerCollection(photo)) return false
    return if (photo.uri.scheme == "file") {
      val path = photo.uri.path ?: return false
      File(path).canonicalFile.delete()
    } else {
      context.contentResolver.delete(photo.uri, null, null) > 0
    }
  }

  internal fun resolveUniqueDisplayName(baseName: String): String {
    if (!isDisplayNameTaken(baseName)) return baseName
    for (suffix in 1..999) {
      val candidate = "${baseName}_$suffix"
      if (!isDisplayNameTaken(candidate)) return candidate
    }
    return "${baseName}_${UUID.randomUUID().toString().take(8)}"
  }

  private fun isDisplayNameTaken(displayName: String): Boolean {
    if (originalCaptureFileFor(displayName).exists()) return true
    if (File(legacyPhotosDir, "$displayName.jpg").exists()) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val existsInMediaStore =
        runCatching {
          val projection = arrayOf(MediaStore.Images.Media._ID)
          val selection =
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
          val args = arrayOf("$displayName.jpg", "%Pictures/SHEER%")
          context.contentResolver
            .query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args, null)
            ?.use { cursor -> cursor.moveToFirst() }
            ?: false
        }.getOrDefault(false)
      if (existsInMediaStore) return true
    }
    return false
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
        put(MediaStore.Images.Media.DATE_TAKEN, dateAddedSeconds * 1000L)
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

  open suspend fun loadSheerPhotos(): List<SheerPhoto> =
    withContext(Dispatchers.IO) {
      val photos =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          queryMediaStorePhotos()
        } else {
          queryLegacyFiles()
        }
      photos.sortedWith(
        compareByDescending<SheerPhoto> { it.dateAddedSeconds }
          .thenByDescending { it.id },
      )
    }

  open suspend fun deletePhoto(photo: SheerPhoto): Boolean =
    withContext(Dispatchers.IO) {
      deletePhotoInternal(photo)
    }

  open suspend fun deletePhotos(photos: List<SheerPhoto>): BulkDeleteResult =
    withContext(Dispatchers.IO) {
      if (photos.isEmpty()) {
        return@withContext BulkDeleteResult(deletedPhotos = emptyList(), failedPhotos = emptyList())
      }
      val deleted = mutableListOf<SheerPhoto>()
      val failed = mutableListOf<SheerPhoto>()
      for (photo in photos) {
        if (deletePhotoInternal(photo)) {
          deleted.add(photo)
        } else {
          failed.add(photo)
        }
      }
      BulkDeleteResult(deletedPhotos = deleted, failedPhotos = failed)
    }

  private fun deletePhotoInternal(photo: SheerPhoto): Boolean =
    runCatching {
        if (!isWithinSheerCollection(photo)) {
          return@runCatching false
        }
        val deleted =
          if (photo.uri.scheme == "file") {
            val path = photo.uri.path ?: return@runCatching false
            File(path).canonicalFile.delete()
          } else {
            context.contentResolver.delete(photo.uri, null, null) > 0
          }
        if (deleted) {
          runCatching {
            val backupFile = originalCaptureFileFor(photo.displayName).canonicalFile
            val expectedDir = originalsDir.canonicalFile
            if (backupFile.parentFile == expectedDir && backupFile.isFile) {
              backupFile.delete()
            }
          }
        }
        deleted
      }
      .getOrDefault(false)

  internal fun isWithinSheerCollection(photo: SheerPhoto): Boolean {
    return when (photo.uri.scheme) {
      "file" -> {
        val path = photo.uri.path ?: return false
        val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return false
        val sheerDir = runCatching { legacyPhotosDir.canonicalFile }.getOrNull() ?: return false
        target.parentFile == sheerDir && target.isFile
      }
      "content" -> {
        val authority = photo.uri.authority ?: return false
        val expectedPathPrefix =
          MediaStore.Images.Media.EXTERNAL_CONTENT_URI.path ?: "/external/images/media"
        val uriPath = photo.uri.path ?: return false
        if (authority != MediaStore.AUTHORITY || !uriPath.startsWith("$expectedPathPrefix/")) {
          return false
        }
        val itemId = runCatching { ContentUris.parseId(photo.uri) }.getOrNull() ?: return false
        if (itemId < 0L) {
          return false
        }

        val projection =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(
              MediaStore.MediaColumns.DISPLAY_NAME,
              MediaStore.Images.Media.RELATIVE_PATH,
            )
          } else {
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
          }

        val cursor =
          runCatching {
              context.contentResolver.query(photo.uri, projection, null, null, null)
            }
            .getOrNull() ?: return false

        cursor.use { c ->
          if (!c.moveToFirst()) {
            return false
          }
          val nameIndex = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
          if (nameIndex < 0) {
            return false
          }
          val storedName = c.getString(nameIndex) ?: return false
          val matchesName = storedName.startsWith(SHEER_FILENAME_PREFIX, ignoreCase = true)
          if (!matchesName) {
            return false
          }
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pathIndex = c.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
            if (pathIndex < 0) {
              return false
            }
            val relativePath = c.getString(pathIndex) ?: return false
            return isExactSheerRelativePath(relativePath)
          }
          true
        }
      }
      else -> false
    }
  }

  private fun isExactSheerRelativePath(relativePath: String?): Boolean {
    val normalized = relativePath?.trim()?.trimEnd('/') ?: return false
    val expected = "${Environment.DIRECTORY_PICTURES}/$SHEER_DIRECTORY_NAME"
    return normalized.equals(expected, ignoreCase = true)
  }

  private fun queryMediaStorePhotos(): List<SheerPhoto> {
    val photos = mutableListOf<SheerPhoto>()
    val projection =
      arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.DATE_ADDED,
        MediaStore.Images.Media.DATE_TAKEN,
        MediaStore.Images.Media.WIDTH,
        MediaStore.Images.Media.HEIGHT,
        MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.ORIENTATION,
      )
    val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
    val selectionArgs = arrayOf("%Pictures/SHEER%")
    val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"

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
          val dateTakenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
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

            val rawDateAdded = cursor.getLong(dateCol)
            val rawDateTaken = if (dateTakenCol >= 0) cursor.getLong(dateTakenCol) else 0L
            val resolvedDateSeconds =
              when {
                rawDateAdded > 0L -> rawDateAdded
                rawDateTaken > 0L -> rawDateTaken / 1000L
                else -> 0L
              }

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
                dateAddedSeconds = resolvedDateSeconds,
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
    private const val SHEER_DIRECTORY_NAME = "SHEER"
    private const val SHEER_FILENAME_PREFIX = "SHEER_"
    private val LEGACY_CODE_REGEX = Regex("SHEER_(SH)(\\d{2})(?:_|\\b)", RegexOption.IGNORE_CASE)
    private val CAMERA_NAME_REGEX =
      Regex(
        "SHEER_(NOKIA|JUNE|MABEL|FRANKIE|PICO04|PKTC|STR28|QCK400|AMB30|MDYX|SQ600|TOY120)(?:_|\\b)",
        RegexOption.IGNORE_CASE,
      )
    private val NORMALIZED_PROFILE_CODES =
      mapOf(
        "NOKIA" to "Nokia",
        "JUNE" to "June",
        "MABEL" to "Mabel",
        "FRANKIE" to "Frankie",
        "PICO04" to "PICO-04",
        "PKTC" to "PKT-C",
        "STR28" to "STR-28",
        "QCK400" to "QCK-400",
        "AMB30" to "AMB-30",
        "MDYX" to "MDY-X",
        "SQ600" to "SQ-600",
        "TOY120" to "TOY-120",
      )

    fun parseProfileCode(displayName: String): String? {
      LEGACY_CODE_REGEX.find(displayName)?.let { match ->
        return "${match.groupValues[1].uppercase(Locale.US)}-${match.groupValues[2]}"
      }
      CAMERA_NAME_REGEX.find(displayName)?.let { match ->
        val token = match.groupValues[1].uppercase(Locale.US)
        return NORMALIZED_PROFILE_CODES[token]
          ?: token.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }
      }
      return null
    }
  }
}
