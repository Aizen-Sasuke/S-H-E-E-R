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
        id = "sh_01",
        code = "SH-01",
        name = "Daylight 200",
        subtitle = "Neutral editorial clarity",
        filmNote = "Balanced midtones with restrained highlight roll-off for everyday light.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Fine",
        toneLabel = "Neutral Warm",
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
        id = "sh_03",
        code = "SH-03",
        name = "Tungsten 160",
        subtitle = "Evening architectural warmth",
        filmNote = "Calibrated for indoor tungsten and twilight sodium streetlamps.",
        recommendedAspect = AspectRatioOption.RATIO_16_9,
        grainLabel = "Subtle",
        toneLabel = "Champagne Shift",
      ),
      CameraPreset(
        id = "sh_04",
        code = "SH-04",
        name = "Square 6x6",
        subtitle = "Medium-format geometry",
        filmNote = "Deliberate 1:1 framing with soft shadow density for quiet portraits.",
        recommendedAspect = AspectRatioOption.RATIO_1_1,
        grainLabel = "Fine",
        toneLabel = "Soft Matte",
      ),
      CameraPreset(
        id = "sh_05",
        code = "SH-05",
        name = "Nocturne 800",
        subtitle = "Low-light ambient texture",
        filmNote = "Open shadows and natural grain character after dusk.",
        recommendedAspect = AspectRatioOption.RATIO_4_3,
        grainLabel = "Pronounced",
        toneLabel = "Cool Graphite",
      ),
    )

  fun findById(id: String): CameraPreset = all.firstOrNull { it.id == id } ?: all.first()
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
  val shutterBlink: Boolean = true,
  val defaultAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  val ivoryGallerySurface: Boolean = true,
)
