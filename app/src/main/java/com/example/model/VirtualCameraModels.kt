package com.example.model

import androidx.annotation.DrawableRes
import com.example.R
import com.example.imaging.SheerImagingProfiles

/**
 * Top-level browsing categories for SHEER's virtual camera shelf.
 *
 * Includes filter tabs ([ALL], [FAVORITES]) alongside domain categories designed to scale
 * cleanly as future camera families ship. Categories marked [isFuture] represent out-of-scope
 * roadmap slots (such as video) with zero pretend capture modes.
 */
enum class CameraCategory(
  val id: String,
  val title: String,
  val subtitle: String,
  val isFilterTab: Boolean = false,
  val isFuture: Boolean = false,
) {
  ALL(
    id = "all",
    title = "All",
    subtitle = "Every active virtual camera in your collection.",
    isFilterTab = true,
  ),
  FAVORITES(
    id = "favorites",
    title = "Favorites",
    subtitle = "Your pinned everyday cameras for quick access.",
    isFilterTab = true,
  ),
  DIGITAL_CCD(
    id = "digital_ccd",
    title = "Digital & CCD",
    subtitle = "Early-2000s compact sensors, crisp daylight glass, and direct-flash snapshots.",
  ),
  FILM_DISPOSABLE(
    id = "film_disposable",
    title = "Film & Disposable",
    subtitle = "Tungsten evenings, tactile grain, and classic monochrome emulsions.",
  ),
  INSTANT_EXPERIMENTAL(
    id = "instant_experimental",
    title = "Instant & Experimental",
    subtitle = "Square instant frames, multi-exposure, and experimental print formats.",
    isFuture = true,
  ),
  VIDEO(
    id = "video",
    title = "Video",
    subtitle = "Magnetic tape and cine-inspired motion capture (out of scope for still phases).",
    isFuture = true,
  );

  companion object {
    val browsingOrder: List<CameraCategory> = entries.toList()
  }
}

enum class CameraFlashCapability(val label: String) {
  OFF_AUTO_ON("Off / Auto / On"),
  SNAPSHOT_FLASH("Direct Flash"),
  FIXED_OFF("Available Light"),
}

enum class CameraAvailability {
  AVAILABLE,
  PLANNED,
}

data class CameraCapabilities(
  val supportedAspectRatios: List<AspectRatioOption>,
  val flashCapability: CameraFlashCapability,
  val supportsTimer: Boolean = true,
  val supportsZoom: Boolean = true,
  val supportsExposure: Boolean = true,
  val previewEffectSupported: Boolean = true,
  val sensorSummary: String,
  val limitationNote: String? = null,
)

/**
 * First-class representation of a virtual camera in SHEER's catalog.
 *
 * Maps directly to a working [CameraPreset] and [com.example.imaging.ImagingProfileSpec] so
 * selection, capture, LUT loading, and persistence remain backward-compatible across versions.
 */
data class VirtualCamera(
  val id: String,
  val presetId: String,
  val displayName: String,
  val code: String,
  val category: CameraCategory,
  val shortSubtitle: String,
  val personalityNote: String,
  @DrawableRes val cameraBodyRes: Int,
  @DrawableRes val samplePhotoRes: Int,
  val imagingProfileId: String,
  val capabilities: CameraCapabilities,
  val availability: CameraAvailability = CameraAvailability.AVAILABLE,
  val accessorySlots: List<String> = emptyList(),
  val futureCustomSettingsKeys: List<String> = emptyList(),
) {
  val isShootable: Boolean
    get() = availability == CameraAvailability.AVAILABLE

  val preset: CameraPreset
    get() = SheerPresets.findById(presetId)
}

/**
 * Non-shootable roadmap blueprint metadata documenting future original camera concepts.
 * Kept strictly separate from [SheerCameraCatalog.cameras] so planned concepts never masquerade
 * as working capture profiles.
 */
data class CameraRoadmapConcept(
  val id: String,
  val category: CameraCategory,
  val workingTitle: String,
  val styleNote: String,
  val statusLabel: String = "Planned",
)

object SheerCameraCatalog {

  @DrawableRes
  val sampleOriginalRes: Int = R.drawable.img_sample_original

  /**
   * The four currently implemented, shootable virtual cameras backed by real SHEER imaging
   * profiles (3D `.cube` LUTs for June/Mabel/Frankie and weighted monochrome curve for Mono 400).
   */
  val cameras: List<VirtualCamera> =
    listOf(
      VirtualCamera(
        id = SheerImagingProfiles.ID_JUNE,
        presetId = SheerImagingProfiles.ID_JUNE,
        displayName = "June",
        code = "JUNE",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Daylight compact CCD",
        personalityNote =
          "Balanced early-2000s aluminum compact with warm-neutral daylight color, protected skin tones, crisp blue sky separation, and fine sensor grain.",
        cameraBodyRes = R.drawable.img_cam_june,
        samplePhotoRes = R.drawable.img_sample_june,
        imagingProfileId = SheerImagingProfiles.ID_JUNE,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.OFF_AUTO_ON,
            sensorSummary = "33³ LUT · Daylight",
            limitationNote = "Best in open daylight; neutral blacks with gentle highlight roll-off.",
          ),
        accessorySlots = listOf("date_stamp", "soft_vignette"),
        futureCustomSettingsKeys = listOf("grain_strength", "warmth_bias"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_MABEL,
        presetId = SheerImagingProfiles.ID_MABEL,
        displayName = "Mabel",
        code = "MABEL",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Direct-flash snapshot",
        personalityNote =
          "Two-tone pocket snapshot camera built for candid flash-era punch: cool slate shadows, crisp highlights, restrained reds, and subtle digital grit.",
        cameraBodyRes = R.drawable.img_cam_mabel,
        samplePhotoRes = R.drawable.img_sample_mabel,
        imagingProfileId = SheerImagingProfiles.ID_MABEL,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.SNAPSHOT_FLASH,
            sensorSummary = "33³ LUT · Snapshot",
            limitationNote = "High-contrast shadow toe; hardware flash depends on rear device lamp.",
          ),
        accessorySlots = listOf("flash_diffuser", "date_stamp"),
        futureCustomSettingsKeys = listOf("flash_punch", "shadow_coolness"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_FRANKIE,
        presetId = SheerImagingProfiles.ID_FRANKIE,
        displayName = "Frankie",
        code = "FRANKIE",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Warm tungsten low-light",
        personalityNote =
          "Evening street compact dressed in charcoal and leatherette. Delivers amber-ivory midtones, forgiving lifted shadows, creamy highlights, and tactile grain.",
        cameraBodyRes = R.drawable.img_cam_frankie,
        samplePhotoRes = R.drawable.img_sample_frankie,
        imagingProfileId = SheerImagingProfiles.ID_FRANKIE,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.OFF_AUTO_ON,
            sensorSummary = "33³ LUT · Tungsten",
            limitationNote = "Tuned for warm indoor and dusk scenes with soft highlight compression.",
          ),
        accessorySlots = listOf("halation", "film_border"),
        futureCustomSettingsKeys = listOf("grain_strength", "shadow_lift"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_MONO_400,
        presetId = SheerImagingProfiles.ID_MONO_400,
        displayName = "Mono 400",
        code = "SH-02",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Silver gelatin monochrome",
        personalityNote =
          "Rangefinder-inspired black-and-white body tuned with skin-weighted luminance, deep graphite blacks, sculpted midtones, and classic 400-speed grain.",
        cameraBodyRes = R.drawable.img_cam_mono,
        samplePhotoRes = R.drawable.img_sample_mono,
        imagingProfileId = SheerImagingProfiles.ID_MONO_400,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.FIXED_OFF,
            sensorSummary = "B&W Curve · 400 ISO",
            limitationNote = "Monochrome output only; no LUT file required for instant loading.",
          ),
        accessorySlots = listOf("yellow_filter", "red_filter", "film_border"),
        futureCustomSettingsKeys = listOf("contrast_grade", "grain_strength"),
      ),
    )

  /**
   * Future original camera concepts retained strictly as non-interactive roadmap metadata.
   * No brand trademarks or fake active profiles are included.
   */
  val roadmapConcepts: List<CameraRoadmapConcept> =
    listOf(
      CameraRoadmapConcept(
        id = "concept_pocket_lo_fi",
        category = CameraCategory.DIGITAL_CCD,
        workingTitle = "Lo-Res Flip Sensor",
        styleNote = "Early mobile-era softness, tight color palette, and pocket snapshot framing.",
      ),
      CameraRoadmapConcept(
        id = "concept_pastel_compact",
        category = CameraCategory.FILM_DISPOSABLE,
        workingTitle = "Pastel Day 35",
        styleNote = "Airy daylight film response with gentle matte shadows and warm highlights.",
      ),
      CameraRoadmapConcept(
        id = "concept_disposable_party",
        category = CameraCategory.FILM_DISPOSABLE,
        workingTitle = "Single-Use Flash",
        styleNote = "Fixed-focus disposable look with punchy green-cyan shadow cast.",
      ),
      CameraRoadmapConcept(
        id = "concept_instant_square",
        category = CameraCategory.INSTANT_EXPERIMENTAL,
        workingTitle = "Square Print Instant",
        styleNote = "Classic square framing with soft chemical fade and optional ivory border.",
      ),
      CameraRoadmapConcept(
        id = "concept_double_exposure",
        category = CameraCategory.INSTANT_EXPERIMENTAL,
        workingTitle = "Double Exposure & Collage",
        styleNote = "Layered still-frame compositing and multi-frame contact sheets.",
      ),
      CameraRoadmapConcept(
        id = "concept_tape_cam",
        category = CameraCategory.VIDEO,
        workingTitle = "Analog Tape & Cine Motion",
        styleNote = "Out of scope for the current still-camera phases; reserved for a future video engine.",
        statusLabel = "Future",
      ),
    )

  fun findByPresetId(presetId: String?): VirtualCamera {
    val normalized = SheerPresets.normalizePresetId(presetId)
    return cameras.firstOrNull { it.presetId == normalized } ?: cameras.first()
  }

  fun findById(cameraId: String?): VirtualCamera? =
    cameras.firstOrNull { it.id == cameraId }

  fun camerasForCategory(
    category: CameraCategory,
    favoriteCameraIds: Set<String> = emptySet(),
  ): List<VirtualCamera> =
    when (category) {
      CameraCategory.ALL -> cameras
      CameraCategory.FAVORITES -> cameras.filter { it.id in favoriteCameraIds }
      else -> cameras.filter { it.category == category }
    }

  fun roadmapForCategory(category: CameraCategory): List<CameraRoadmapConcept> =
    when (category) {
      CameraCategory.ALL, CameraCategory.FAVORITES -> emptyList()
      else -> roadmapConcepts.filter { it.category == category }
    }

  fun activeCountForCategory(
    category: CameraCategory,
    favoriteCameraIds: Set<String> = emptySet(),
  ): Int = camerasForCategory(category, favoriteCameraIds).size
}
