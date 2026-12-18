package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.camera.core.ImageCapture
import com.example.model.SheerPhoto
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Queries and stores SHEER-captured photographs without requesting broad storage permissions.
 * Uses MediaStore Pictures/SHEER on Android 10+ and app-private storage on API 24-28.
 */
class SheerGalleryRepository(private val context: Context) {

  private val legacyPhotosDir: File
    get() = File(context.filesDir, "sheer_photos").apply { if (!exists()) mkdirs() }

  fun createOutputFileOptions(presetCode: String): ImageCapture.OutputFileOptions {
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val safeCode = presetCode.replace("-", "")
    val displayName = "SHEER_${safeCode}_$timestamp"

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val contentValues =
        ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
          put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
          put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SHEER")
        }
      ImageCapture.OutputFileOptions.Builder(
          context.contentResolver,
          MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          contentValues,
        )
        .build()
    } else {
      val file = File(legacyPhotosDir, "$displayName.jpg")
      ImageCapture.OutputFileOptions.Builder(file).build()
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
          if (photo.uri.scheme == "file") {
            val path = photo.uri.path ?: return@runCatching false
            File(path).delete()
          } else {
            context.contentResolver.delete(photo.uri, null, null) > 0
          }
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

          while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            val contentUri =
              ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            photos.add(
              SheerPhoto(
                id = id,
                uri = contentUri,
                displayName = cursor.getString(nameCol) ?: "SHEER Frame",
                dateAddedSeconds = cursor.getLong(dateCol),
                width = cursor.getInt(widthCol),
                height = cursor.getInt(heightCol),
                sizeBytes = cursor.getLong(sizeCol),
              ),
            )
          }
        }
    }
    return photos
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
      SheerPhoto(
        id = file.absolutePath.hashCode().toLong() + index,
        uri = Uri.fromFile(file),
        displayName = file.nameWithoutExtension,
        dateAddedSeconds = file.lastModified() / 1000L,
        width = bounds.outWidth.coerceAtLeast(0),
        height = bounds.outHeight.coerceAtLeast(0),
        sizeBytes = file.length(),
      )
    }
  }
}
