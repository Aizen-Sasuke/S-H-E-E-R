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
  val sharpening: Float = 0.0f,
  val vignette: Float = 0.0f,
  val bloom: Float = 0.0f,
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
    require(sensorNoiseAmount in 0.0f..0.15f) {
      "Sensor noise must be in 0.0..0.15 (was $sensorNoiseAmount)"
    }
    require(sharpening in 0.0f..1.0f) { "Sharpening must be in 0.0..1.0 (was $sharpening)" }
    require(vignette in 0.0f..1.0f) { "Vignette must be in 0.0..1.0 (was $vignette)" }
    require(bloom in 0.0f..1.0f) { "Bloom must be in 0.0..1.0 (was $bloom)" }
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
          abs(sharpening) < IDENTITY_EPSILON &&
          abs(vignette) < IDENTITY_EPSILON &&
          abs(bloom) < IDENTITY_EPSILON)

  companion object {
    private const val IDENTITY_EPSILON = 0.0001f
  }
}

object SheerImagingProfiles {

  const val ID_JUNE = "june"
  const val ID_MABEL = "mabel"
  const val ID_FRANKIE = "frankie"
  const val ID_MONO_400 = "sh_02"

  const val LUT_ASSET_JUNE = "luts/june.cube"
  const val LUT_ASSET_MABEL = "luts/mabel.cube"
  const val LUT_ASSET_FRANKIE = "luts/frankie.cube"

  val ALL_LUT_ASSETS: List<String> =
    listOf(LUT_ASSET_JUNE, LUT_ASSET_MABEL, LUT_ASSET_FRANKIE)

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
   * - Restrained luminance-modulated digital sensor texture (0.022)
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
      sensorNoiseAmount = 0.022f,
    )

  /**
   * June — Everyday Daylight Compact:
   * - 33x33x33 3D LUT encodes warm-neutral daylight balance, sky/foliage separation,
   *   skin-tone protection, gentle daylight S-curve, and smooth highlight shoulder
   * - Clean anchored blacks (0.0) and crisp whites (1.0)
   * - Restrained color vibrancy (1.06) and very fine digital texture (0.008)
   */
  fun juneProfile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_JUNE,
      displayName = "June",
      isProcessingEnabled = true,
      contrast = 1.0f,
      saturation = 1.06f,
      shadowLift = 0.0f,
      highlightRollOff = 0.0f,
      sensorNoiseAmount = 0.008f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /**
   * Mabel — Indoor Snapshot / Direct-Flash Era:
   * - 33x33x33 3D LUT encodes cool slate-cyan shadow split-tone, flash highlight snap,
   *   and controlled red/skin gamut compression
   * - Punchy snapshot contrast (1.18), restrained saturation (0.96), anchored shadow depth (-0.012),
   *   crisp highlight shoulder (0.45), and subtle sensor texture (0.016)
   */
  fun mabelProfile(lut: CubeLut): ImagingProfileSpec =
    ImagingProfileSpec(
      id = ID_MABEL,
      displayName = "Mabel",
      isProcessingEnabled = true,
      contrast = 1.18f,
      saturation = 0.96f,
      shadowLift = -0.012f,
      highlightRollOff = 0.45f,
      sensorNoiseAmount = 0.016f,
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  /**
   * Frankie — Warm Low-Light / Tungsten Compact:
   * - 33x33x33 3D LUT encodes warm tungsten amber-ivory midtones, dark-saturation restraint
   *   for clean charcoal shadows, blue highlight softening, and creamy highlight curve
   * - Forgiving shadow lift (0.032), soft tungsten highlight roll-off (0.58),
   *   controlled saturation (0.92), and tactile low-light grain (0.028)
   */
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
      lut = LutGradeSpec(lut = lut, intensity = 1.0f),
    )

  fun lutAssetPathForPresetId(presetId: String): String? =
    when (presetId) {
      ID_JUNE -> LUT_ASSET_JUNE
      ID_MABEL -> LUT_ASSET_MABEL
      ID_FRANKIE -> LUT_ASSET_FRANKIE
      else -> null
    }

  fun isCached(presetId: String, lutRepository: SheerLutRepository? = defaultRepository): Boolean {
    val assetPath = lutAssetPathForPresetId(presetId) ?: return true
    return lutRepository?.getCached(assetPath) != null
  }

  fun forPresetId(
    presetId: String,
    lutRepository: SheerLutRepository? = defaultRepository,
  ): ImagingProfileSpec =
    when (presetId) {
      ID_JUNE -> {
        val repo =
          lutRepository
            ?: throw LutAssetLoadException(
              "Unable to load June LUT: LUT asset repository is not initialized.",
            )
        juneProfile(repo.loadLut(LUT_ASSET_JUNE))
      }
      ID_MABEL -> {
        val repo =
          lutRepository
            ?: throw LutAssetLoadException(
              "Unable to load Mabel LUT: LUT asset repository is not initialized.",
            )
        mabelProfile(repo.loadLut(LUT_ASSET_MABEL))
      }
      ID_FRANKIE -> {
        val repo =
          lutRepository
            ?: throw LutAssetLoadException(
              "Unable to load Frankie LUT: LUT asset repository is not initialized.",
            )
        frankieProfile(repo.loadLut(LUT_ASSET_FRANKIE))
      }
      ID_MONO_400 -> Mono400
      else -> Neutral.copy(id = presetId)
    }
}
