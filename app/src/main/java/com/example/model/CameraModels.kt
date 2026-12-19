package com.example.model

import android.net.Uri
import androidx.camera.core.AspectRatio
import androidx.camera.core.ImageCapture

enum class FlashMode(val label: String, val cameraXMode: Int) {
  OFF("OFF", ImageCapture.FLASH_MODE_OFF),
  AUTO("AUTO", ImageCapture.FLASH_MODE_AUTO),
  ON("ON", ImageCapture.FLASH_MODE_ON),
}

enum class AspectRatioOption(
  val label: String,
  val portraitRatio: Float,
  val portraitWidthUnits: Int,
  val portraitHeightUnits: Int,
  val cameraXAspectRatio: Int,
) {
  RATIO_4_3("4:3", 3f / 4f, 3, 4, AspectRatio.RATIO_4_3),
  RATIO_1_1("1:1", 1f, 1, 1, AspectRatio.RATIO_4_3),
  RATIO_16_9("16:9", 9f / 16f, 9, 16, AspectRatio.RATIO_16_9);

  fun targetRatioForOrientation(isLandscape: Boolean): Float =
    if (this == RATIO_1_1) {
      1f
    } else if (isLandscape) {
      1f / portraitRatio
    } else {
      portraitRatio
    }
}

enum class TimerOption(val seconds: Int, val label: String) {
  OFF(0, "OFF"),
  THREE(3, "3s"),
  TEN(10, "10s"),
}

enum class CameraLensFacing {
  REAR,
  FRONT,
}

enum class SecondaryPanel {
  NONE,
  ZOOM,
  EXPOSURE,
  TIMER,
  RATIO,
}

data class CameraPreset(
  val id: String,
  val code: String,
  val name: String,
  val subtitle: String,
  val filmNote: String,
  val recommendedAspect: AspectRatioOption,
  val grainLabel: String,
  val toneLabel: String,
)

object SheerPresets {
  val all: List<CameraPreset> =
    listOf(
      CameraPreset(
        id = "june",
        code = "JUNE",
        name = "June",
        subtitle = "Daylight compact",
        filmNote =
          "Everyday early-2000s compact clarity with warm-neutral tones, natural skin, and open highlights.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Fine",
        toneLabel = "Daylight",
      ),
      CameraPreset(
        id = "mabel",
        code = "MABEL",
        name = "Mabel",
        subtitle = "Direct-flash snapshot",
        filmNote =
          "Punchy indoor snapshot contrast with cool slate shadows, controlled reds, and crisp highlights.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Subtle",
        toneLabel = "Snapshot",
      ),
      CameraPreset(
        id = "frankie",
        code = "FRANKIE",
        name = "Frankie",
        subtitle = "Warm tungsten low-light",
        filmNote =
          "Amber-ivory evening warmth with forgiving shadows, restrained darks, and gentle low-light grain.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Medium",
        toneLabel = "Tungsten",
      ),
      CameraPreset(
        id = "sh_02",
        code = "SH-02",
        name = "Mono 400",
        subtitle = "Silver gelatin contrast",
        filmNote = "Deep graphite shadows and crisp ivory separation inspired by classic 400 ASA stock.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Medium",
        toneLabel = "Monochrome",
      ),
    )

  fun normalizePresetId(id: String?): String =
    when (id) {
      "june", "mabel", "frankie", "sh_02" -> id
      "sh_01" -> "june"
      "sh_03" -> "frankie"
      else -> all.first().id
    }

  fun findById(id: String): CameraPreset {
    val normalized = normalizePresetId(id)
    return all.firstOrNull { it.id == normalized } ?: all.first()
  }
}

data class SheerPhoto(
  val id: Long,
  val uri: Uri,
  val displayName: String,
  val dateAddedSeconds: Long,
  val width: Int,
  val height: Int,
  val sizeBytes: Long,
  val profileCode: String? = null,
)

data class SheerSettings(
  val showGrid: Boolean = true,
  val tactileHaptics: Boolean = true,
  val shutterSound: Boolean = true,
  val shutterBlink: Boolean = true,
  val defaultAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  val ivoryGallerySurface: Boolean = true,
)

data class GalleryDateSection(
  val key: String,
  val title: String,
  val photos: List<SheerPhoto>,
)

object SheerGalleryGrouper {
  fun groupByDate(
    photos: List<SheerPhoto>,
    todayLabel: String = "Today",
    yesterdayLabel: String = "Yesterday",
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: java.util.TimeZone = java.util.TimeZone.getDefault(),
    locale: java.util.Locale = java.util.Locale.getDefault(),
  ): List<GalleryDateSection> {
    if (photos.isEmpty()) return emptyList()

    val sortedPhotos =
      photos.sortedWith(
        compareByDescending<SheerPhoto> { it.dateAddedSeconds }
          .thenByDescending { it.id },
      )

    val todayCalendar =
      java.util.Calendar.getInstance(timeZone, locale).apply {
        timeInMillis = nowMillis
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
      }
    val todayYear = todayCalendar.get(java.util.Calendar.YEAR)
    val todayDayOfYear = todayCalendar.get(java.util.Calendar.DAY_OF_YEAR)

    val yesterdayCalendar =
      (todayCalendar.clone() as java.util.Calendar).apply {
        add(java.util.Calendar.DAY_OF_YEAR, -1)
      }
    val yesterdayYear = yesterdayCalendar.get(java.util.Calendar.YEAR)
    val yesterdayDayOfYear = yesterdayCalendar.get(java.util.Calendar.DAY_OF_YEAR)

    val keyFormatter =
      java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
        this.timeZone = timeZone
      }
    val titleFormatter =
      java.text.SimpleDateFormat("MMMM d, yyyy", locale).apply {
        this.timeZone = timeZone
      }
    val photoCalendar = java.util.Calendar.getInstance(timeZone, locale)

    val buckets = LinkedHashMap<String, Pair<String, MutableList<SheerPhoto>>>()

    for (photo in sortedPhotos) {
      val photoMillis = photo.dateAddedSeconds.coerceAtLeast(0L) * 1000L
      photoCalendar.timeInMillis = photoMillis
      val year = photoCalendar.get(java.util.Calendar.YEAR)
      val dayOfYear = photoCalendar.get(java.util.Calendar.DAY_OF_YEAR)

      val key: String
      val title: String
      when {
        year == todayYear && dayOfYear == todayDayOfYear -> {
          key = "today"
          title = todayLabel
        }
        year == yesterdayYear && dayOfYear == yesterdayDayOfYear -> {
          key = "yesterday"
          title = yesterdayLabel
        }
        else -> {
          val date = java.util.Date(photoMillis)
          key = keyFormatter.format(date)
          title = titleFormatter.format(date)
        }
      }

      val entry = buckets.getOrPut(key) { title to mutableListOf() }
      entry.second.add(photo)
    }

    return buckets.map { (key, titleAndItems) ->
      GalleryDateSection(
        key = key,
        title = titleAndItems.first,
        photos = titleAndItems.second,
      )
    }
  }
}
