package com.example.imaging

import kotlin.math.abs

/**
 * Validated, data-driven definition of a virtual camera's optical and tonal response.
 * Shared across GPU live preview and full-resolution photograph capture.
 */
data class MonochromeResponse(
  val redWeight: Float,
  val greenWeight: Float,
  val blueWeight: Float,
) {
  init {
    require(redWeight >= 0f && greenWeight >= 0f && blueWeight >= 0f) {
      "Monochrome channel weights must be non-negative"
    }
    require(redWeight + greenWeight + blueWeight > 0f) {
      "Monochrome channel weights sum must be positive"
    }
  }

  fun normalized(): Triple<Float, Float, Float> {
    val sum = redWeight + greenWeight + blueWeight
    return Triple(redWeight / sum, greenWeight / sum, blueWeight / sum)
  }
}

data class LutGradeSpec(
  val lut: CubeLut,
  val intensity: Float = 1.0f,
) {
  init {
    require(intensity.isFinite() && intensity in 0.0f..1.0f) {
      "LUT intensity must be in 0.0..1.0 (was $intensity)"
    }
  }
}

data class ImagingProfileSpec(
  val id: String,
  val displayName: String,
  val isProcessingEnabled: Boolean = false,
  val monochrome: MonochromeResponse? = null,
  val contrast: Float = 1.0f,
  val saturation: Float = 1.0f,
  val temperature: Float = 0.0f,
  val tint: Float = 0.0f,
  val shadowLift: Float = 0.0f,
  val highlightRollOff: Float = 0.0f,
  val sensorNoiseAmount: Float = 0.0f,
  val chromaNoiseAmount: Float = 0.0f,
  val shadowNoiseBoost: Float = 0.0f,
  val sharpening: Float = 0.0f,
  val vignette: Float = 0.0f,
  val bloom: Float = 0.0f,
  val pixelScale: Float = 1.0f,
  val lut: LutGradeSpec? = null,
) {
  init {
    require(id.isNotBlank()) { "Imaging profile id must not be blank" }
    require(contrast in 0.5f..2.0f) { "Contrast must be in 0.5..2.0 (was $contrast)" }
    require(saturation in 0.0f..2.0f) { "Saturation must be in 0.0..2.0 (was $saturation)" }
    require(temperature in -1.0f..1.0f) { "Temperature must be in -1.0..1.0 (was $temperature)" }
    require(tint in -1.0f..1.0f) { "Tint must be in -1.0..1.0 (was $tint)" }
    require(shadowLift in -0.25f..0.25f) { "Shadow lift must be in -0.25..0.25 (was $shadowLift)" }
    require(highlightRollOff in 0.0f..2.0f) {
      "Highlight roll-off must be in 0.0..2.0 (was $highlightRollOff)"
    }
    require(sensorNoiseAmount.isFinite() && sensorNoiseAmount in 0.0f..0.15f) {
      "Sensor noise must be in 0.0..0.15 (was $sensorNoiseAmount)"
    }
    require(chromaNoiseAmount.isFinite() && chromaNoiseAmount in 0.0f..0.15f) {
      "Chroma noise must be in 0.0..0.15 (was $chromaNoiseAmount)"
    }
    require(shadowNoiseBoost.isFinite() && shadowNoiseBoost in 0.0f..1.0f) {
      "Shadow noise boost must be in 0.0..1.0 (was $shadowNoiseBoost)"
    }
    require(sharpening.isFinite() && sharpening in 0.0f..1.0f) {
      "Sharpening must be in 0.0..1.0 (was $sharpening)"
    }
    require(vignette in 0.0f..1.0f) { "Vignette must be in 0.0..1.0 (was $vignette)" }
    require(bloom in 0.0f..1.0f) { "Bloom must be in 0.0..1.0 (was $bloom)" }
    require(pixelScale.isFinite() && pixelScale in 1.0f..8.0f) {
      "Pixel scale must be in 1.0..8.0 (was $pixelScale)"
    }
  }

  val isIdentity: Boolean
    get() =
      !isProcessingEnabled ||
        ((lut == null || lut.intensity < IDENTITY_EPSILON) &&
          monochrome == null &&
          abs(contrast - 1.0f) < IDENTITY_EPSILON &&
          abs(saturation - 1.0f) < IDENTITY_EPSILON &&
          abs(temperature) < IDENTITY_EPSILON &&
          abs(tint) < IDENTITY_EPSILON &&
          abs(shadowLift) < IDENTITY_EPSILON &&
          abs(highlightRollOff) < IDENTITY_EPSILON &&
          abs(sensorNoiseAmount) < IDENTITY_EPSILON &&
          abs(chromaNoiseAmount) < IDENTITY_EPSILON &&
          abs(sharpening) < IDENTITY_EPSILON &&
          abs(vignette) < IDENTITY_EPSILON &&
          abs(bloom) < IDENTITY_EPSILON &&
          abs(pixelScale - 1.0f) < IDENTITY_EPSILON)

  companion object {
    private const val IDENTITY_EPSILON = 0.0001f
  }
}

object SheerImagingProfiles {

  const val ID_NOKIA = "nokia"
  const val ID_JUNE = "june"
  const val ID_MABEL = "mabel"
  const val ID_FRANKIE = "frankie"
  const val ID_MONO_400 = "sh_02"
  const val ID_PICO_04 = "pico_04"
  const val ID_POCKET_C = "pocket_c"
  const val ID_STREET_28 = "street_28"
  const val ID_QUICK_400 = "quick_400"
  const val ID_AMBER_30 = "amber_30"
  const val ID_MOODY_X = "moody_x"
  const val ID_SQUARE_600 = "square_600"
  const val ID_TOY_120 = "toy_120"

  const val LUT_ASSET_NOKIA = "luts/nokia.cube"
  const val LUT_ASSET_JUNE = "luts/june.cube"
  const val LUT_ASSET_MABEL = "luts/mabel.cube"
  const val LUT_ASSET_FRANKIE = "luts/frankie.cube"
  const val LUT_ASSET_PICO_04 = "luts/pico_04.cube"
  const val LUT_ASSET_POCKET_C = "luts/pocket_c.cube"
  const val LUT_ASSET_STREET_28 = "luts/street_28.cube"
  const val LUT_ASSET_QUICK_400 = "luts/quick_400.cube"
  const val LUT_ASSET_AMBER_30 = "luts/amber_30.cube"
  const val LUT_ASSET_MOODY_X = "luts/moody_x.cube"
  const val LUT_ASSET_SQUARE_600 = "luts/square_600.cube"
  const val LUT_ASSET_TOY_120 = "luts/toy_120.cube"

  val ALL_LUT_ASSETS: List<String> =
    listOf(
      LUT_ASSET_NOKIA,
      LUT_ASSET_JUNE,
      LUT_ASSET_MABEL,
      LUT_ASSET_FRANKIE,
      LUT_ASSET_PICO_04,
      LUT_ASSET_POCKET_C,
      LUT_ASSET_STREET_28,
      LUT_ASSET_QUICK_400,
      LUT_ASSET_AMBER_30,
      LUT_ASSET_MOODY_X,
      LUT_ASSET_SQUARE_600,
      LUT_ASSET_TOY_120,
    )

  @Volatile private var defaultRepository: SheerLutRepository? = null

  fun initialize(context: android.content.Context): SheerLutRepository {
    val existing = defaultRepository
    if (existing != null) return existing
    return synchronized(this) {
      defaultRepository ?: SheerLutRepository(context.applicationContext).also {
        defaultRepository = it
      }
    }
  }

  val Neutral =
    ImagingProfileSpec(
      id = "neutral",
      displayName = "Neutral",
      isProcessingEnabled = false,
    )

  /**
   * SH-02 — Mono 400:
   * - Genuine black-and-white channel mix weighted for natural skin tones (R=0.34, G=0.54, B=0.12)
   * - Controlled punchy contrast (1.24) with soft shadow toe protection (0.025)
   * - Highlight shoulder roll-off (0.85) to preserve bright detail without harsh clipping
   * - Classic midtone-weighted 400-speed luminance grain (0.024), zero chroma speckle, mild edge bite
   */
  val Mono400 =
    ImagingProfileSpec(
      id = ID_MONO_400,
      displayName = "SH-02 Mono 400",
      isProcessingEnabled = true,
      monochrome = MonochromeResponse(redWeight = 0.34f, greenWeight = 0.54f, blueWeight = 0.12f),
      contrast = 1.24f,
      saturation = 0.0f,
      shadowLift = 0.025f,
      highlightRollOff = 0.85f,
      sensorNoiseAmount = 0.024f,
      chromaNoiseAmount = 0.0f,
      shadowNoiseBoost = 0.0f,
      sharpening = 0.14f,
    )

  /**
   * Nokia — Mid-2000s flagship mobile-camera personality inspired by early European cameraphones:
   * crisp cool-slate sky blues, restrained natural saturation, warm skin protection, faint navy
   * shadow toe, light ISP edge sharpening, fine shadow-biased sensor noise with subtle chroma
   * speckle, gentle highlight bloom, and honest native resolution (no pixelation).
   */
  fun nokiaProfile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_NOKIA,
      displayName = "Nokia",
      isProcessingEnabled = true,
      contrast = 1.09f,
      saturation = 0.96f,
      temperature = -0.01f,
      tint = 0.00f,
      shadowLift = 0.014f,
      highlightRollOff = 0.42f,
      sensorNoiseAmount = 0.016f,
      chromaNoiseAmount = 0.006f,
      shadowNoiseBoost = 0.65f,
      sharpening = 0.28f,
      vignette = 0.12f,
      bloom = 0.04f,
      pixelScale = 1.0f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** June — Clean daylight aluminum compact CCD: anchored blacks, gentle sharpening, minimal noise. */
  fun juneProfile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_JUNE,
      displayName = "June",
      isProcessingEnabled = true,
      contrast = 1.0f,
      saturation = 1.06f,
      shadowLift = 0.0f,
      highlightRollOff = 0.0f,
      sensorNoiseAmount = 0.009f,
      chromaNoiseAmount = 0.003f,
      shadowNoiseBoost = 0.45f,
      sharpening = 0.18f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Mabel — Direct-flash snapshot CCD: crisp edge snap, cool slate shadows, subtle chroma speckle. */
  fun mabelProfile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_MABEL,
      displayName = "Mabel",
      isProcessingEnabled = true,
      contrast = 1.18f,
      saturation = 0.96f,
      shadowLift = -0.012f,
      highlightRollOff = 0.45f,
      sensorNoiseAmount = 0.017f,
      chromaNoiseAmount = 0.008f,
      shadowNoiseBoost = 0.60f,
      sharpening = 0.32f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Frankie — Pushed indoor/tungsten CCD: lifted warm shadows, strongest non-pixelated sensor/chroma noise. */
  fun frankieProfile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_FRANKIE,
      displayName = "Frankie",
      isProcessingEnabled = true,
      contrast = 1.08f,
      saturation = 0.92f,
      shadowLift = 0.032f,
      highlightRollOff = 0.58f,
      sensorNoiseAmount = 0.028f,
      chromaNoiseAmount = 0.014f,
      shadowNoiseBoost = 0.80f,
      sharpening = 0.08f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Pico 04 — Early-2000s low-res flip-phone sensor with pixel block sampling, heavy shadow/chroma noise, no sharpening. */
  fun pico04Profile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_PICO_04,
      displayName = "Pico 04",
      isProcessingEnabled = true,
      contrast = 1.14f,
      saturation = 0.84f,
      temperature = -0.04f,
      tint = 0.06f,
      shadowLift = 0.035f,
      highlightRollOff = 0.72f,
      sensorNoiseAmount = 0.046f,
      chromaNoiseAmount = 0.022f,
      shadowNoiseBoost = 0.90f,
      sharpening = 0.0f,
      vignette = 0.22f,
      pixelScale = 3.5f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Pocket C — Classic early-2000s flash-ready CCD compact with cool cyan clarity, crisp ISP snap, and subtle shadow noise. */
  fun pocketCProfile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_POCKET_C,
      displayName = "Pocket C",
      isProcessingEnabled = true,
      contrast = 1.20f,
      saturation = 1.12f,
      temperature = -0.06f,
      tint = -0.02f,
      shadowLift = -0.015f,
      highlightRollOff = 0.30f,
      sensorNoiseAmount = 0.018f,
      chromaNoiseAmount = 0.007f,
      shadowNoiseBoost = 0.55f,
      sharpening = 0.36f,
      vignette = 0.14f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Street 28 — Crisp high-contrast street compact with anchored graphite blacks, bite, and clean color noise. */
  fun street28Profile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_STREET_28,
      displayName = "Street 28",
      isProcessingEnabled = true,
      contrast = 1.30f,
      saturation = 1.08f,
      temperature = -0.02f,
      tint = -0.01f,
      shadowLift = -0.028f,
      highlightRollOff = 0.65f,
      sensorNoiseAmount = 0.014f,
      chromaNoiseAmount = 0.002f,
      shadowNoiseBoost = 0.35f,
      sharpening = 0.30f,
      vignette = 0.26f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Quick 400 — Disposable 35mm film with lifted emerald-cyan shadows, warm highlights, and pure luminance grain. */
  fun quick400Profile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_QUICK_400,
      displayName = "Quick 400",
      isProcessingEnabled = true,
      contrast = 1.10f,
      saturation = 0.94f,
      temperature = 0.03f,
      tint = 0.05f,
      shadowLift = 0.048f,
      highlightRollOff = 0.68f,
      sensorNoiseAmount = 0.036f,
      chromaNoiseAmount = 0.0f,
      shadowNoiseBoost = 0.0f,
      sharpening = 0.0f,
      vignette = 0.24f,
      bloom = 0.10f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Amber 30 — Warm film simulation with apricot highlights, olive greens, soft bloom, and fine luminance grain. */
  fun amber30Profile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_AMBER_30,
      displayName = "Amber 30",
      isProcessingEnabled = true,
      contrast = 1.05f,
      saturation = 1.02f,
      temperature = 0.08f,
      tint = -0.02f,
      shadowLift = 0.026f,
      highlightRollOff = 0.80f,
      sensorNoiseAmount = 0.016f,
      chromaNoiseAmount = 0.0f,
      shadowNoiseBoost = 0.0f,
      sharpening = 0.0f,
      vignette = 0.10f,
      bloom = 0.18f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Moody X — Desaturated editorial film with slate-teal shadows, bronze midtones, and pure luminance grain. */
  fun moodyXProfile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_MOODY_X,
      displayName = "Moody X",
      isProcessingEnabled = true,
      contrast = 1.16f,
      saturation = 0.78f,
      temperature = -0.05f,
      tint = 0.02f,
      shadowLift = 0.018f,
      highlightRollOff = 0.92f,
      sensorNoiseAmount = 0.026f,
      chromaNoiseAmount = 0.0f,
      shadowNoiseBoost = 0.0f,
      sharpening = 0.06f,
      vignette = 0.20f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Square 600 — Instant square print emulsion with matte cream shadows, dreamy bloom, soft fade, no sharpening. */
  fun square600Profile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_SQUARE_600,
      displayName = "Square 600",
      isProcessingEnabled = true,
      contrast = 0.92f,
      saturation = 0.86f,
      temperature = 0.06f,
      tint = 0.03f,
      shadowLift = 0.085f,
      highlightRollOff = 1.10f,
      sensorNoiseAmount = 0.020f,
      chromaNoiseAmount = 0.0f,
      shadowNoiseBoost = 0.0f,
      sharpening = 0.0f,
      vignette = 0.28f,
      bloom = 0.28f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /** Toy 120 — Medium-format lo-fi toy lens with heavy corner falloff, cross-process tint, glow, and coarse grain. */
  fun toy120Profile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_TOY_120,
      displayName = "Toy 120",
      isProcessingEnabled = true,
      contrast = 1.22f,
      saturation = 0.90f,
      temperature = 0.04f,
      tint = 0.07f,
      shadowLift = 0.042f,
      highlightRollOff = 0.85f,
      sensorNoiseAmount = 0.038f,
      chromaNoiseAmount = 0.0f,
      shadowNoiseBoost = 0.0f,
      sharpening = 0.0f,
      vignette = 0.58f,
      bloom = 0.26f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  fun lutAssetPathForPresetId(presetId: String): String? =
    when (presetId) {
      ID_NOKIA -> LUT_ASSET_NOKIA
      ID_JUNE -> LUT_ASSET_JUNE
      ID_MABEL -> LUT_ASSET_MABEL
      ID_FRANKIE -> LUT_ASSET_FRANKIE
      ID_PICO_04 -> LUT_ASSET_PICO_04
      ID_POCKET_C -> LUT_ASSET_POCKET_C
      ID_STREET_28 -> LUT_ASSET_STREET_28
      ID_QUICK_400 -> LUT_ASSET_QUICK_400
      ID_AMBER_30 -> LUT_ASSET_AMBER_30
      ID_MOODY_X -> LUT_ASSET_MOODY_X
      ID_SQUARE_600 -> LUT_ASSET_SQUARE_600
      ID_TOY_120 -> LUT_ASSET_TOY_120
      else -> null
    }

  fun isCached(presetId: String, lutRepository: SheerLutRepository? = defaultRepository): Boolean {
    val assetPath = lutAssetPathForPresetId(presetId) ?: return true
    return lutRepository?.getCached(assetPath) != null
  }

  private fun requireLut(
    label: String,
    assetPath: String,
    lutRepository: SheerLutRepository?,
  ): CubeLut {
    val repo =
      lutRepository
        ?: throw LutAssetLoadException(
          "Unable to load $label LUT: LUT asset repository is not initialized.",
        )
    return repo.loadLut(assetPath)
  }

  fun forPresetId(
    presetId: String,
    lutRepository: SheerLutRepository? = defaultRepository,
  ): ImagingProfileSpec =
    when (presetId) {
      ID_NOKIA -> nokiaProfile(requireLut("Nokia", LUT_ASSET_NOKIA, lutRepository))
      ID_JUNE -> juneProfile(requireLut("June", LUT_ASSET_JUNE, lutRepository))
      ID_MABEL -> mabelProfile(requireLut("Mabel", LUT_ASSET_MABEL, lutRepository))
      ID_FRANKIE -> frankieProfile(requireLut("Frankie", LUT_ASSET_FRANKIE, lutRepository))
      ID_MONO_400 -> Mono400
      ID_PICO_04 -> pico04Profile(requireLut("Pico 04", LUT_ASSET_PICO_04, lutRepository))
      ID_POCKET_C -> pocketCProfile(requireLut("Pocket C", LUT_ASSET_POCKET_C, lutRepository))
      ID_STREET_28 -> street28Profile(requireLut("Street 28", LUT_ASSET_STREET_28, lutRepository))
      ID_QUICK_400 -> quick400Profile(requireLut("Quick 400", LUT_ASSET_QUICK_400, lutRepository))
      ID_AMBER_30 -> amber30Profile(requireLut("Amber 30", LUT_ASSET_AMBER_30, lutRepository))
      ID_MOODY_X -> moodyXProfile(requireLut("Moody X", LUT_ASSET_MOODY_X, lutRepository))
      ID_SQUARE_600 -> square600Profile(requireLut("Square 600", LUT_ASSET_SQUARE_600, lutRepository))
      ID_TOY_120 -> toy120Profile(requireLut("Toy 120", LUT_ASSET_TOY_120, lutRepository))
      else -> Neutral.copy(id = presetId)
    }
}
