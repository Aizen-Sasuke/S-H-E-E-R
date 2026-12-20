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
  GRID,
  RES,
  MANUAL,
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
        id = "nokia",
        code = "NOKIA",
        name = "Nokia",
        subtitle = "Classic mobile CCD",
        filmNote =
          "Inspired by mid-2000s flagship cameraphones: crisp daylight clarity, cool-slate skies, natural skin tones, gentle highlight roll-off, and fine sensor grain without pixelation.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Fine",
        toneLabel = "Flagship",
      ),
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
      CameraPreset(
        id = "pico_04",
        code = "PICO-04",
        name = "Pico 04",
        subtitle = "Lo-res mobile CCD",
        filmNote =
          "Early-2000s pocket mobile sensor with deliberate pixel softness, green shadow tint, and gritty grain.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Heavy",
        toneLabel = "Lo-Res",
      ),
      CameraPreset(
        id = "pocket_c",
        code = "PKT-C",
        name = "Pocket C",
        subtitle = "Classic flash CCD",
        filmNote =
          "Crisp early-2000s CCD clarity with cool-cyan highlights, punchy saturation, and tight optical vignette.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Subtle",
        toneLabel = "CCD",
      ),
      CameraPreset(
        id = "street_28",
        code = "STR-28",
        name = "Street 28",
        subtitle = "High-contrast street",
        filmNote =
          "Positive-film street compact punch with deep graphite shadows, crisp micro-contrast, and subtle corner falloff.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Fine",
        toneLabel = "Street",
      ),
      CameraPreset(
        id = "quick_400",
        code = "QCK-400",
        name = "Quick 400",
        subtitle = "Disposable 35mm",
        filmNote =
          "Single-use daylight/flash emulsion with lifted emerald-cyan shadows, warm highlights, and tactile grain.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Pronounced",
        toneLabel = "Disposable",
      ),
      CameraPreset(
        id = "amber_30",
        code = "AMB-30",
        name = "Amber 30",
        subtitle = "Warm film simulation",
        filmNote =
          "Golden-apricot highlight glow, muted olive greens, smooth shadow roll-off, and gentle bloom.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Fine",
        toneLabel = "Warm Film",
      ),
      CameraPreset(
        id = "moody_x",
        code = "MDY-X",
        name = "Moody X",
        subtitle = "Desaturated editorial",
        filmNote =
          "Restrained editorial emulsion with slate-teal shadows, bronze midtones, and compressed highlight contrast.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Medium",
        toneLabel = "Moody",
      ),
      CameraPreset(
        id = "square_600",
        code = "SQ-600",
        name = "Square 600",
        subtitle = "Instant square print",
        filmNote =
          "Classic square instant chemistry with matte cream lifted shadows, warm glow, and soft corner fade.",
        recommendedAspect = AspectRatioOption.RATIO_1_1,
        grainLabel = "Soft",
        toneLabel = "Instant",
      ),
      CameraPreset(
        id = "toy_120",
        code = "TOY-120",
        name = "Toy 120",
        subtitle = "Medium-format lo-fi",
        filmNote =
          "Plastic-lens square toy camera with strong radial vignette, cross-process tint, and dreamy bloom.",
        recommendedAspect = AspectRatioOption.RATIO_1_1,
        grainLabel = "Pronounced",
        toneLabel = "Lo-Fi",
      ),
    )

  private val validIds: Set<String> = all.map { it.id }.toSet()

  fun normalizePresetId(id: String?): String =
    when (id) {
      in validIds -> id!!
      "sh_01" -> "june"
      "sh_03" -> "frankie"
      else -> "june"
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
  val compositionGrid: CompositionGridMode =
    if (showGrid) CompositionGridMode.RULE_OF_THIRDS else CompositionGridMode.OFF,
  val goldenSpiralOrientation: GoldenSpiralOrientation = GoldenSpiralOrientation.BOTTOM_RIGHT,
  val preferredCaptureResolution: String = SheerResolutionResolver.PREF_AUTO,
  val tactileHaptics: Boolean = true,
  val shutterSound: Boolean = true,
  val shutterBlink: Boolean = true,
  val antiFlickerMode: AntiFlickerMode = AntiFlickerMode.AUTO,
  val photoSavingMode: PhotoSavingMode = PhotoSavingMode.SAVE_BOTH,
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
