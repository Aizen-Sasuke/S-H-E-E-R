package com.example.model

import androidx.annotation.DrawableRes
import com.example.R
import com.example.imaging.SheerImagingProfiles

/**
 * Top-level browsing categories for SHEER's virtual camera collection.
 *
 * Includes filter tabs ([ALL], [FAVORITES]) alongside the four domain categories mirroring the
 * full target catalog structure (Digital & CCD, Film & Disposable, Instant & Creative, Video).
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
    subtitle = "Every camera entry across active and planned collections.",
    isFilterTab = true,
  ),
  FAVORITES(
    id = "favorites",
    title = "Favorites",
    subtitle = "Your pinned active cameras for quick access.",
    isFilterTab = true,
  ),
  DIGITAL_CCD(
    id = "digital_ccd",
    title = "Digital & CCD",
    subtitle = "Early mobile sensors, compact CCD cameras, and street digital bodies.",
  ),
  FILM_DISPOSABLE(
    id = "film_disposable",
    title = "Film & Disposable",
    subtitle = "Warm color stocks, single-use cameras, toy medium-format, and monochrome.",
  ),
  INSTANT_CREATIVE(
    id = "instant_creative",
    title = "Instant & Creative",
    subtitle = "Square instant prints and multi-frame creative formats.",
  ),
  VIDEO(
    id = "video",
    title = "Video",
    subtitle = "Tape and cine motion formats (planned for a future video engine).",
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
 * Active, shootable virtual camera wired to a real [CameraPreset] and
 * [com.example.imaging.ImagingProfileSpec] (unique 3D `.cube` LUT or monochrome curve +
 * shared CPU/GPU effects).
 */
data class VirtualCamera(
  val id: String,
  val presetId: String,
  val displayName: String,
  val code: String,
  val referenceLabel: String,
  val category: CameraCategory,
  val shortSubtitle: String,
  val personalityNote: String,
  @DrawableRes val cameraBodyRes: Int,
  @DrawableRes val samplePhotoRes: Int,
  val imagingProfileId: String,
  val capabilities: CameraCapabilities,
  val availability: CameraAvailability = CameraAvailability.AVAILABLE,
  val isFlagship: Boolean = false,
  val accessorySlots: List<String> = emptyList(),
  val futureCustomSettingsKeys: List<String> = emptyList(),
) {
  val isShootable: Boolean
    get() = availability == CameraAvailability.AVAILABLE

  val preset: CameraPreset
    get() = SheerPresets.findById(presetId)
}

/**
 * Honest, non-selectable planned catalog entry representing a distinct reference camera experience
 * that has not yet been implemented. Kept strictly separate from [SheerCameraCatalog.cameras] so
 * users can browse the full roadmap without ever encountering fake or duplicated cameras.
 */
data class PlannedCameraEntry(
  val id: String,
  val referenceLabel: String,
  val workingTitle: String,
  val category: CameraCategory,
  val shortSubtitle: String,
  val plannedReason: String,
  val statusLabel: String = "Planned",
)

object SheerCameraCatalog {

  @DrawableRes
  val sampleOriginalRes: Int = R.drawable.img_sample_original

  /**
   * 13 active, shootable virtual cameras — flagship Nokia (inspired) + 4 original profiles
   * (preserved IDs) + 8 expansion profiles, each with its own unique imaging behavior and
   * processed sample frame.
   */
  val cameras: List<VirtualCamera> =
    listOf(
      // --- Digital & CCD (7 active) ---
      VirtualCamera(
        id = SheerImagingProfiles.ID_NOKIA,
        presetId = SheerImagingProfiles.ID_NOKIA,
        displayName = "Nokia",
        code = "NOKIA",
        referenceLabel = "Nokia",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Flagship mobile CCD",
        personalityNote =
          "Inspired by mid-2000s flagship cameraphones: crisp daylight optics, cool-slate skies, protected skin tones, soft highlight roll-off, and fine sensor grain without pixelation.",
        cameraBodyRes = R.drawable.img_cam_nokia,
        samplePhotoRes = R.drawable.img_sample_nokia,
        imagingProfileId = SheerImagingProfiles.ID_NOKIA,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.OFF_AUTO_ON,
            sensorSummary = "33³ LUT · Classic CCD",
            limitationNote = "Inspired tonal profile — no official manufacturer affiliation. Crisp non-pixelated optics.",
          ),
        isFlagship = true,
        accessorySlots = listOf("date_stamp", "soft_vignette"),
        futureCustomSettingsKeys = listOf("grain_strength", "cool_bias"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_JUNE,
        presetId = SheerImagingProfiles.ID_JUNE,
        displayName = "June",
        code = "JUNE",
        referenceLabel = "D Classic",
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
        referenceLabel = "CCD R",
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
        referenceLabel = "NT16",
        category = CameraCategory.DIGITAL_CCD,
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
        id = SheerImagingProfiles.ID_PICO_04,
        presetId = SheerImagingProfiles.ID_PICO_04,
        displayName = "Pico 04",
        code = "PICO-04",
        referenceLabel = "Early Mobile VGA",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Lo-res mobile CCD",
        personalityNote =
          "Inspired by early-2000s candybar phone sensors: genuine low-resolution pixel block sampling, cool green-shifted shadows, heavy digital grit, and compact vignette.",
        cameraBodyRes = R.drawable.img_cam_pico_04,
        samplePhotoRes = R.drawable.img_sample_pico_04,
        imagingProfileId = SheerImagingProfiles.ID_PICO_04,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.FIXED_OFF,
            sensorSummary = "33³ LUT · Lo-Res",
            limitationNote = "Intentionally softens fine detail via low-res pixel sampling on preview and export.",
          ),
        accessorySlots = listOf("date_stamp"),
        futureCustomSettingsKeys = listOf("pixel_scale", "grain_strength"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_POCKET_C,
        presetId = SheerImagingProfiles.ID_POCKET_C,
        displayName = "Pocket C",
        code = "PKT-C",
        referenceLabel = "CCD",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Classic flash CCD",
        personalityNote =
          "Silver pocket CCD compact built for crisp daylight and flash snapshots: cool cyan-blue highlights, punchy color clarity, clean contrast, and subtle corner falloff.",
        cameraBodyRes = R.drawable.img_cam_pocket_c,
        samplePhotoRes = R.drawable.img_sample_pocket_c,
        imagingProfileId = SheerImagingProfiles.ID_POCKET_C,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.SNAPSHOT_FLASH,
            sensorSummary = "33³ LUT · Flash CCD",
            limitationNote = "Cooler highlight curve favors outdoor blue skies and flash-lit interiors.",
          ),
        accessorySlots = listOf("flash_diffuser", "date_stamp"),
        futureCustomSettingsKeys = listOf("cool_bias", "flash_punch"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_STREET_28,
        presetId = SheerImagingProfiles.ID_STREET_28,
        displayName = "Street 28",
        code = "STR-28",
        referenceLabel = "GR2",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "High-contrast street",
        personalityNote =
          "Matte-black pocket street camera delivering crisp positive-film tonal bite: anchored cool-graphite blacks, punchy micro-contrast, and optical vignette.",
        cameraBodyRes = R.drawable.img_cam_street_28,
        samplePhotoRes = R.drawable.img_sample_street_28,
        imagingProfileId = SheerImagingProfiles.ID_STREET_28,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.OFF_AUTO_ON,
            sensorSummary = "33³ LUT · Street",
            limitationNote = "Strong shadow anchor; best for architectural light and high-contrast scenes.",
          ),
        accessorySlots = listOf("snap_focus_indicator", "vignette"),
        futureCustomSettingsKeys = listOf("contrast_grade", "vignette_strength"),
      ),

      // --- Film & Disposable (5 active) ---
      VirtualCamera(
        id = SheerImagingProfiles.ID_MONO_400,
        presetId = SheerImagingProfiles.ID_MONO_400,
        displayName = "Mono 400",
        code = "SH-02",
        referenceLabel = "D Black",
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
      VirtualCamera(
        id = SheerImagingProfiles.ID_QUICK_400,
        presetId = SheerImagingProfiles.ID_QUICK_400,
        displayName = "Quick 400",
        code = "QCK-400",
        referenceLabel = "FQS R",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Disposable 35mm",
        personalityNote =
          "Forest-green single-use camera tuned for candid daylight and party flash: lifted emerald-cyan shadows, warm highlights, light bloom, vignette, and gritty grain.",
        cameraBodyRes = R.drawable.img_cam_quick_400,
        samplePhotoRes = R.drawable.img_sample_quick_400,
        imagingProfileId = SheerImagingProfiles.ID_QUICK_400,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.SNAPSHOT_FLASH,
            sensorSummary = "33³ LUT · Disposable",
            limitationNote = "Lifted green-cyan shadows replicate consumer single-use film scans.",
          ),
        accessorySlots = listOf("date_stamp", "flash_diffuser"),
        futureCustomSettingsKeys = listOf("shadow_tint", "grain_strength"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_AMBER_30,
        presetId = SheerImagingProfiles.ID_AMBER_30,
        displayName = "Amber 30",
        code = "AMB-30",
        referenceLabel = "XT30",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Warm film simulation",
        personalityNote =
          "Classic rangefinder-style body with golden-apricot highlights, muted olive foliage, creamy skin transitions, and a subtle warm highlight bloom.",
        cameraBodyRes = R.drawable.img_cam_amber_30,
        samplePhotoRes = R.drawable.img_sample_amber_30,
        imagingProfileId = SheerImagingProfiles.ID_AMBER_30,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.OFF_AUTO_ON,
            sensorSummary = "33³ LUT · Warm Film",
            limitationNote = "Warm daylight balance with soft highlight bloom.",
          ),
        accessorySlots = listOf("halation", "film_border"),
        futureCustomSettingsKeys = listOf("warmth_bias", "bloom_amount"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_MOODY_X,
        presetId = SheerImagingProfiles.ID_MOODY_X,
        displayName = "Moody X",
        code = "MDY-X",
        referenceLabel = "FUJI-X",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Desaturated editorial film",
        personalityNote =
          "Slate-titanium compact tuned for quiet overcast moods: desaturated teal-slate shadows, restrained greens, bronze midtones, and compressed cinematic highlights.",
        cameraBodyRes = R.drawable.img_cam_moody_x,
        samplePhotoRes = R.drawable.img_sample_moody_x,
        imagingProfileId = SheerImagingProfiles.ID_MOODY_X,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.OFF_AUTO_ON,
            sensorSummary = "33³ LUT · Moody",
            limitationNote = "Intentionally muted palette for overcast streets and editorial portraits.",
          ),
        accessorySlots = listOf("film_border", "vignette"),
        futureCustomSettingsKeys = listOf("saturation", "shadow_coolness"),
      ),
      VirtualCamera(
        id = SheerImagingProfiles.ID_TOY_120,
        presetId = SheerImagingProfiles.ID_TOY_120,
        displayName = "Toy 120",
        code = "TOY-120",
        referenceLabel = "Hoga",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Medium-format lo-fi",
        personalityNote =
          "Boxy plastic-lens 120 camera defaulting to square framing: heavy radial optical vignette, cross-processed shadows, warm dreamy bloom, and coarse analog grain.",
        cameraBodyRes = R.drawable.img_cam_toy_120,
        samplePhotoRes = R.drawable.img_sample_toy_120,
        imagingProfileId = SheerImagingProfiles.ID_TOY_120,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_4_3, AspectRatioOption.RATIO_16_9),
            flashCapability = CameraFlashCapability.OFF_AUTO_ON,
            sensorSummary = "33³ LUT · Toy 120",
            limitationNote = "Defaults to 1:1 square format with heavy corner darkening and highlight glow.",
          ),
        accessorySlots = listOf("light_leak", "film_border"),
        futureCustomSettingsKeys = listOf("vignette_strength", "bloom_amount"),
      ),

      // --- Instant & Creative (1 active) ---
      VirtualCamera(
        id = SheerImagingProfiles.ID_SQUARE_600,
        presetId = SheerImagingProfiles.ID_SQUARE_600,
        displayName = "Square 600",
        code = "SQ-600",
        referenceLabel = "Inst SQ",
        category = CameraCategory.INSTANT_CREATIVE,
        shortSubtitle = "Instant square print",
        personalityNote =
          "Cream-bodied instant camera defaulting to 1:1 square frames: matte lifted shadows, soft chemical fade, warm creamy bloom, and gentle optical falloff.",
        cameraBodyRes = R.drawable.img_cam_square_600,
        samplePhotoRes = R.drawable.img_sample_square_600,
        imagingProfileId = SheerImagingProfiles.ID_SQUARE_600,
        capabilities =
          CameraCapabilities(
            supportedAspectRatios = listOf(AspectRatioOption.RATIO_1_1, AspectRatioOption.RATIO_4_3),
            flashCapability = CameraFlashCapability.SNAPSHOT_FLASH,
            sensorSummary = "33³ LUT · Instant",
            limitationNote = "Chemical print frame borders are planned as a future print-border option.",
          ),
        accessorySlots = listOf("instant_border", "light_leak"),
        futureCustomSettingsKeys = listOf("fade_amount", "bloom_amount"),
      ),
    )

  /**
   * 27 honest, non-selectable planned catalog entries so every single item in the 40-camera
   * reference lineup is explicitly tracked without pretending unimplemented modes work.
   */
  val plannedEntries: List<PlannedCameraEntry> =
    listOf(
      // --- Digital & CCD (7 planned) ---
      PlannedCameraEntry(
        id = "planned_motorola",
        referenceLabel = "Motorola",
        workingTitle = "Flip 05",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Early flip-phone flash",
        plannedReason = "Needs dedicated chromatic fringe and harsh flash tone curve.",
      ),
      PlannedCameraEntry(
        id = "planned_5s",
        referenceLabel = "5S",
        workingTitle = "Pocket 13",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Early smartphone clarity",
        plannedReason = "Planned neutral-warm mobile ISP sharpening and highlight curve.",
      ),
      PlannedCameraEntry(
        id = "planned_g_ccd",
        referenceLabel = "G-CCD",
        workingTitle = "Gold CCD",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Warm-gold compact sensor",
        plannedReason = "Planned dedicated golden-skin CCD LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_cpm35",
        referenceLabel = "CPM35",
        workingTitle = "Pastel Compact",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Soft pastel compact",
        plannedReason = "Planned airy pastel LUT with matte highlight compression.",
      ),
      PlannedCameraEntry(
        id = "planned_grd_r",
        referenceLabel = "GRD R",
        workingTitle = "Street Noir R",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "High-contrast street mono",
        plannedReason = "Planned ultra-crisp street monochrome curve distinct from Mono 400.",
      ),
      PlannedCameraEntry(
        id = "planned_gr_f",
        referenceLabel = "GR F",
        workingTitle = "Street F",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Warm street positive",
        plannedReason = "Planned warm-shifted street positive LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_s_classic",
        referenceLabel = "S Classic",
        workingTitle = "Silver S",
        category = CameraCategory.DIGITAL_CCD,
        shortSubtitle = "Classic silver digital",
        plannedReason = "Planned cool-silver everyday compact LUT.",
      ),

      // --- Film & Disposable (13 planned) ---
      PlannedCameraEntry(
        id = "planned_120ed",
        referenceLabel = "120ED",
        workingTitle = "Roll 120",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Medium-format color roll",
        plannedReason = "Planned balanced 120 color-negative LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_fino35",
        referenceLabel = "Fino35",
        workingTitle = "Fino 35",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Lo-res 35mm compact",
        plannedReason = "Planned soft-focus consumer 35mm pipeline.",
      ),
      PlannedCameraEntry(
        id = "planned_cannon",
        referenceLabel = "Cannon",
        workingTitle = "Range 35",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Classic 35mm compact",
        plannedReason = "Planned classic warm-red compact film LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_konica",
        referenceLabel = "Konica",
        workingTitle = "Skin 200",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Warm skin & metallic",
        plannedReason = "Planned peach-skin LUT with crisp metallic highlights.",
      ),
      PlannedCameraEntry(
        id = "planned_fxn_r",
        referenceLabel = "FXN R",
        workingTitle = "Verdant 400",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Lush green negative",
        plannedReason = "Planned emerald-shadow consumer negative LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_d_fun_s",
        referenceLabel = "D Fun S",
        workingTitle = "SunSnap 800",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "High-speed disposable",
        plannedReason = "Planned punchy warm-yellow disposable flash LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_ofm",
        referenceLabel = "OFM",
        workingTitle = "Frame 400",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Everyday 35mm frame",
        plannedReason = "Planned balanced daylight consumer film LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_paf_r",
        referenceLabel = "PAF R",
        workingTitle = "Half 35",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Half-frame travel film",
        plannedReason = "Planned paired half-frame diptych layout and warm travel LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_135sr",
        referenceLabel = "135SR",
        workingTitle = "Street 135",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Punchy 35mm SLR",
        plannedReason = "Planned crisp 35mm SLR color LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_s_67",
        referenceLabel = "S 67",
        workingTitle = "Studio 67",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "6×7 portrait medium format",
        plannedReason = "Planned clean portrait-negative curve with subtle pastel skin.",
      ),
      PlannedCameraEntry(
        id = "planned_slide_p",
        referenceLabel = "Slide P",
        workingTitle = "Chrome 100",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Vivid slide positive",
        plannedReason = "Planned high-saturation reversal slide LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_classic_u",
        referenceLabel = "Classic U",
        workingTitle = "Classic 400",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Neutral-warm print roll",
        plannedReason = "Planned understated everyday print-film LUT.",
      ),
      PlannedCameraEntry(
        id = "planned_d_exp",
        referenceLabel = "D Exp",
        workingTitle = "Double Exp",
        category = CameraCategory.FILM_DISPOSABLE,
        shortSubtitle = "Double-exposure still",
        plannedReason = "Requires a two-frame capture compositor pipeline.",
      ),

      // --- Instant & Creative (1 planned) ---
      PlannedCameraEntry(
        id = "planned_collage",
        referenceLabel = "Collage",
        workingTitle = "Contact Grid",
        category = CameraCategory.INSTANT_CREATIVE,
        shortSubtitle = "Multi-frame collage",
        plannedReason = "Requires a multi-capture layout composer and border renderer.",
      ),

      // --- Video (6 planned — out of scope for still phases) ---
      PlannedCameraEntry(
        id = "planned_dv",
        referenceLabel = "DV camera collection",
        workingTitle = "MiniDV Tape",
        category = CameraCategory.VIDEO,
        shortSubtitle = "Early digital tape video",
        plannedReason = "Out of scope: requires a dedicated video capture & encoding engine.",
        statusLabel = "Future Video",
      ),
      PlannedCameraEntry(
        id = "planned_vhs",
        referenceLabel = "VHS",
        workingTitle = "Magnetic VHS",
        category = CameraCategory.VIDEO,
        shortSubtitle = "Analog magnetic tape",
        plannedReason = "Out of scope: requires real-time video scanline & audio processing.",
        statusLabel = "Future Video",
      ),
      PlannedCameraEntry(
        id = "planned_8mm",
        referenceLabel = "8mm",
        workingTitle = "Home Cine 8",
        category = CameraCategory.VIDEO,
        shortSubtitle = "8mm home movie reel",
        plannedReason = "Out of scope: requires frame-rate cadence and video pipeline.",
        statusLabel = "Future Video",
      ),
      PlannedCameraEntry(
        id = "planned_16mm",
        referenceLabel = "16mm",
        workingTitle = "Cine 16",
        category = CameraCategory.VIDEO,
        shortSubtitle = "16mm film motion",
        plannedReason = "Out of scope: requires video capture, gate weave, and encoding.",
        statusLabel = "Future Video",
      ),
      PlannedCameraEntry(
        id = "planned_kv80",
        referenceLabel = "KV80",
        workingTitle = "Tape KV80",
        category = CameraCategory.VIDEO,
        shortSubtitle = "Retro camcorder 80",
        plannedReason = "Out of scope: reserved for a future video engine phase.",
        statusLabel = "Future Video",
      ),
      PlannedCameraEntry(
        id = "planned_kv88",
        referenceLabel = "KV88",
        workingTitle = "Tape KV88 (Legacy)",
        category = CameraCategory.VIDEO,
        shortSubtitle = "Legacy camcorder reference",
        plannedReason = "Legacy video reference retained for catalog completeness.",
        statusLabel = "Legacy Video",
      ),
    )

  val totalCatalogCount: Int
    get() = cameras.size + plannedEntries.size

  fun findByPresetId(presetId: String?): VirtualCamera {
    val normalized = SheerPresets.normalizePresetId(presetId)
    return cameras.firstOrNull { it.presetId == normalized } ?: cameras.first()
  }

  fun findById(cameraId: String?): VirtualCamera? =
    cameras.firstOrNull { it.id == cameraId }

  fun camerasForCategory(
    category: CameraCategory,
    favoriteCameraIds: Set<String> = emptySet(),
    query: String = "",
  ): List<VirtualCamera> {
    val base =
      when (category) {
        CameraCategory.ALL -> cameras
        CameraCategory.FAVORITES -> cameras.filter { it.id in favoriteCameraIds }
        else -> cameras.filter { it.category == category }
      }
    val q = query.trim()
    if (q.isEmpty()) return base
    return base.filter { cam ->
      cam.displayName.contains(q, ignoreCase = true) ||
        cam.code.contains(q, ignoreCase = true) ||
        cam.referenceLabel.contains(q, ignoreCase = true) ||
        cam.shortSubtitle.contains(q, ignoreCase = true) ||
        cam.category.title.contains(q, ignoreCase = true)
    }
  }

  fun plannedForCategory(
    category: CameraCategory,
    query: String = "",
  ): List<PlannedCameraEntry> {
    val base =
      when (category) {
        CameraCategory.ALL -> plannedEntries
        CameraCategory.FAVORITES -> emptyList()
        else -> plannedEntries.filter { it.category == category }
      }
    val q = query.trim()
    if (q.isEmpty()) return base
    return base.filter { entry ->
      entry.workingTitle.contains(q, ignoreCase = true) ||
        entry.referenceLabel.contains(q, ignoreCase = true) ||
        entry.shortSubtitle.contains(q, ignoreCase = true) ||
        entry.category.title.contains(q, ignoreCase = true)
    }
  }

  fun activeCountForCategory(
    category: CameraCategory,
    favoriteCameraIds: Set<String> = emptySet(),
  ): Int = camerasForCategory(category, favoriteCameraIds).size
}
