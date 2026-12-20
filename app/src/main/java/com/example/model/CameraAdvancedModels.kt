package com.example.model

import android.hardware.camera2.CaptureRequest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ---------------------------------------------------------------------------
// 1B. Flash Capability Policy
// ---------------------------------------------------------------------------

/**
 * Resolved flash state combining the active virtual camera's [CameraFlashCapability],
 * the physical camera's hardware flash unit, and the user's preferred [FlashMode].
 */
data class EffectiveFlashState(
  val effectiveMode: FlashMode,
  val allowedModes: List<FlashMode>,
  val isControlEnabled: Boolean,
  val capability: CameraFlashCapability,
  val unavailableReason: String? = null,
)

object FlashPolicy {
  fun resolve(
    capability: CameraFlashCapability,
    hardwareHasFlash: Boolean,
    preferredMode: FlashMode,
  ): EffectiveFlashState {
    if (!hardwareHasFlash) {
      return EffectiveFlashState(
        effectiveMode = FlashMode.OFF,
        allowedModes = listOf(FlashMode.OFF),
        isControlEnabled = false,
        capability = capability,
        unavailableReason = "No flash unit on this lens",
      )
    }

    return when (capability) {
      CameraFlashCapability.FIXED_OFF ->
        EffectiveFlashState(
          effectiveMode = FlashMode.OFF,
          allowedModes = listOf(FlashMode.OFF),
          isControlEnabled = false,
          capability = capability,
          unavailableReason = "Available light camera",
        )

      CameraFlashCapability.SNAPSHOT_FLASH -> {
        val allowed = listOf(FlashMode.OFF, FlashMode.ON)
        val effective =
          when (preferredMode) {
            FlashMode.OFF -> FlashMode.OFF
            FlashMode.AUTO, FlashMode.ON -> FlashMode.ON
          }
        EffectiveFlashState(
          effectiveMode = effective,
          allowedModes = allowed,
          isControlEnabled = true,
          capability = capability,
        )
      }

      CameraFlashCapability.OFF_AUTO_ON ->
        EffectiveFlashState(
          effectiveMode = preferredMode,
          allowedModes = listOf(FlashMode.OFF, FlashMode.AUTO, FlashMode.ON),
          isControlEnabled = true,
          capability = capability,
        )
    }
  }
}

// ---------------------------------------------------------------------------
// 3. Honest Capture Resolution Discovery & Selection
// ---------------------------------------------------------------------------

enum class CaptureResolutionPreset(
  val key: String,
  val label: String,
  val shortLabel: String,
  val targetMegapixels: Float?,
) {
  AUTO("auto", "Auto (best supported)", "AUTO", null),
  MP_8("mp_8", "8 MP", "8MP", 8f),
  MP_12("mp_12", "12 MP", "12MP", 12f),
  MP_24("mp_24", "24 MP", "24MP", 24f),
  MP_50("mp_50", "50 MP", "50MP", 50f);

  companion object {
    fun fromKey(raw: String?): CaptureResolutionPreset? =
      entries.firstOrNull { it.key == raw }
  }
}

data class SupportedResolution(
  val width: Int,
  val height: Int,
  val isHighResolutionStream: Boolean = false,
) {
  val pixels: Long
    get() = width.toLong() * height.toLong()

  val megapixels: Float
    get() = pixels.toFloat() / 1_000_000f

  val key: String
    get() = "${width}x${height}"

  val aspectRatio: Float
    get() = if (height > 0) width.toFloat() / height.toFloat() else 0f

  fun displayDimensions(): String = "$width × $height"

  fun displayLabel(): String {
    val mp = megapixels
    val mpText = if (mp >= 9.5f) "${mp.roundToInt()} MP" else String.format(java.util.Locale.US, "%.1f MP", mp)
    return "$mpText ($width × $height)"
  }
}

data class ResolutionPresetOption(
  val preset: CaptureResolutionPreset,
  val isSupported: Boolean,
  val matchedResolution: SupportedResolution?,
  val unavailableReason: String? = null,
)

data class ResolvedCaptureResolution(
  val preferredKey: String,
  val selected: SupportedResolution?,
  val usedFallback: Boolean,
  val fallbackNotice: String? = null,
)

object SheerResolutionResolver {
  const val PREF_AUTO = "auto"

  /**
   * Deduplicates, validates, and sorts raw JPEG output sizes from Camera2 StreamConfigurationMap.
   * Largest resolutions appear first.
   */
  fun sanitizeSupportedSizes(rawSizes: Iterable<SupportedResolution>): List<SupportedResolution> =
    rawSizes
      .filter { it.width > 0 && it.height > 0 }
      .groupBy { it.width to it.height }
      .values
      .map { group ->
        group.firstOrNull { !it.isHighResolutionStream } ?: group.first()
      }
      .sortedWith(
        compareByDescending<SupportedResolution> { it.pixels }
          .thenByDescending { it.width },
      )

  /**
   * Evaluates each [CaptureResolutionPreset] honestly against genuinely supported JPEG sizes
   * matching the target aspect ratio (or closest available aspect). Never fabricates or upscales
   * higher-megapixel options (e.g., 50 MP is only enabled when hardware truly advertises ~50 MP).
   */
  fun evaluatePresets(
    supportedSizes: List<SupportedResolution>,
    targetAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  ): List<ResolutionPresetOption> {
    val sanitized = sanitizeSupportedSizes(supportedSizes)
    return CaptureResolutionPreset.entries.map { preset ->
      if (preset == CaptureResolutionPreset.AUTO) {
        val best = pickBestForAspect(sanitized, targetAspectRatio)
        ResolutionPresetOption(
          preset = preset,
          isSupported = true,
          matchedResolution = best,
        )
      } else {
        val targetMp = preset.targetMegapixels ?: 0f
        val matched = findMatchingPresetSize(sanitized, targetMp, targetAspectRatio)
        if (matched != null) {
          ResolutionPresetOption(
            preset = preset,
            isSupported = true,
            matchedResolution = matched,
          )
        } else {
          val maxAvailableMp = sanitized.maxOfOrNull { it.megapixels } ?: 0f
          val reason =
            when {
              sanitized.isEmpty() -> "No JPEG sizes reported yet"
              maxAvailableMp < targetMp * 0.85f ->
                "Sensor max is ${formatMpShort(maxAvailableMp)}"
              else -> "Not exposed by this lens"
            }
          ResolutionPresetOption(
            preset = preset,
            isSupported = false,
            matchedResolution = null,
            unavailableReason = reason,
          )
        }
      }
    }
  }

  /**
   * Resolves a persisted preference key (`"auto"`, `"mp_12"`, `"mp_50"`, or exact `"WxH"`)
   * against the currently bound physical lens's genuine JPEG output sizes.
   */
  fun resolvePreference(
    preferredKey: String,
    supportedSizes: List<SupportedResolution>,
    targetAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  ): ResolvedCaptureResolution {
    val sanitized = sanitizeSupportedSizes(supportedSizes)
    if (sanitized.isEmpty()) {
      return ResolvedCaptureResolution(
        preferredKey = preferredKey,
        selected = null,
        usedFallback = false,
      )
    }

    if (preferredKey.isBlank() || preferredKey == PREF_AUTO) {
      return ResolvedCaptureResolution(
        preferredKey = PREF_AUTO,
        selected = pickBestForAspect(sanitized, targetAspectRatio),
        usedFallback = false,
      )
    }

    // Check explicit WxH key first
    parseExplicitSize(preferredKey)?.let { (w, h) ->
      val exact = sanitized.firstOrNull { it.width == w && it.height == h }
      if (exact != null) {
        return ResolvedCaptureResolution(
          preferredKey = preferredKey,
          selected = exact,
          usedFallback = false,
        )
      }
      val fallback = pickBestForAspect(sanitized, targetAspectRatio)
      return ResolvedCaptureResolution(
        preferredKey = preferredKey,
        selected = fallback,
        usedFallback = true,
        fallbackNotice =
          "${w} × ${h} is unsupported on this lens. Using ${fallback?.displayLabel() ?: "Auto"}.",
      )
    }

    // Check named megapixel preset
    val preset = CaptureResolutionPreset.fromKey(preferredKey)
    if (preset != null && preset.targetMegapixels != null) {
      val matched = findMatchingPresetSize(sanitized, preset.targetMegapixels, targetAspectRatio)
      if (matched != null) {
        return ResolvedCaptureResolution(
          preferredKey = preferredKey,
          selected = matched,
          usedFallback = false,
        )
      }
      val fallback = pickBestForAspect(sanitized, targetAspectRatio)
      return ResolvedCaptureResolution(
        preferredKey = preferredKey,
        selected = fallback,
        usedFallback = true,
        fallbackNotice =
          "${preset.label} is not supported on this lens. Using ${fallback?.displayLabel() ?: "Auto"}.",
      )
    }

    val fallback = pickBestForAspect(sanitized, targetAspectRatio)
    return ResolvedCaptureResolution(
      preferredKey = PREF_AUTO,
      selected = fallback,
      usedFallback = preferredKey != PREF_AUTO,
    )
  }

  private fun parseExplicitSize(key: String): Pair<Int, Int>? {
    val parts = key.lowercase(java.util.Locale.US).split('x')
    if (parts.size != 2) return null
    val w = parts[0].toIntOrNull() ?: return null
    val h = parts[1].toIntOrNull() ?: return null
    return if (w > 0 && h > 0) w to h else null
  }

  private fun findMatchingPresetSize(
    sanitized: List<SupportedResolution>,
    targetMp: Float,
    targetAspectRatio: AspectRatioOption,
  ): SupportedResolution? {
    // Strict honest tolerance: 50 MP matches ~45..58 MP; 12 MP matches ~10.8..13.8 MP;
    // 8 MP matches ~7.0..9.4 MP; 24 MP matches ~21.0..28.0 MP.
    // Never silently match a 12 MP stream to a 50 MP preset!
    val minMp = targetMp * 0.88f
    val maxMp = targetMp * 1.16f
    val candidates = sanitized.filter { it.megapixels in minMp..maxMp }
    if (candidates.isEmpty()) return null
    return pickBestForAspect(candidates, targetAspectRatio, targetMp)
  }

  private fun pickBestForAspect(
    sizes: List<SupportedResolution>,
    targetAspectRatio: AspectRatioOption,
    targetMp: Float? = null,
  ): SupportedResolution? {
    if (sizes.isEmpty()) return null
    val desiredLandscapeRatio =
      when (targetAspectRatio) {
        AspectRatioOption.RATIO_4_3 -> 4f / 3f
        AspectRatioOption.RATIO_1_1 -> 4f / 3f // Camera2 JPEG streams are typically 4:3 then cropped
        AspectRatioOption.RATIO_16_9 -> 16f / 9f
      }
    val matchingAspect =
      sizes.filter { size ->
        val normalizedRatio =
          if (size.width >= size.height) size.width.toFloat() / size.height.toFloat()
          else size.height.toFloat() / size.width.toFloat()
        abs(normalizedRatio - desiredLandscapeRatio) / desiredLandscapeRatio <= 0.06f
      }
    val pool = if (matchingAspect.isNotEmpty()) matchingAspect else sizes
    return if (targetMp != null) {
      pool.minByOrNull { abs(it.megapixels - targetMp) }
    } else {
      pool.maxByOrNull { it.pixels }
    }
  }

  fun formatMpShort(mp: Float): String {
    if (mp <= 0f) return "0 MP"
    return if (mp >= 9.5f) "${mp.roundToInt()} MP"
    else String.format(java.util.Locale.US, "%.1f MP", mp)
  }

  fun formatMegapixelsDetailed(width: Int, height: Int): String? {
    if (width <= 0 || height <= 0) return null
    val mp = (width.toLong() * height.toLong()).toDouble() / 1_000_000.0
    val rounded = (mp * 10.0).roundToLong() / 10.0
    return String.format(java.util.Locale.US, "%.1f MP", rounded)
  }
}

// ---------------------------------------------------------------------------
// 4. Composition Grids & Pure Normalized Geometry
// ---------------------------------------------------------------------------

enum class CompositionGridMode(
  val key: String,
  val label: String,
  val shortLabel: String,
  val description: String,
) {
  OFF("off", "Off", "OFF", "Clean unobstructed viewfinder"),
  RULE_OF_THIRDS("thirds", "Rule of thirds", "3×3", "Balanced 3×3 intersection guide"),
  GOLDEN_RATIO("golden_ratio", "Golden ratio", "φ", "Phi grid lines at 0.382 and 0.618"),
  GOLDEN_SPIRAL("golden_spiral", "Golden spiral", "SPIRAL", "Fibonacci spiral with rotation"),
  DIAGONAL("diagonal", "Diagonal", "DIAG", "Corner-to-corner dynamic diagonals"),
  CENTER_CROSS("center_cross", "Center cross", "CROSS", "Precise crosshair at frame center");

  val isVisible: Boolean
    get() = this != OFF

  companion object {
    fun fromKey(raw: String?, legacyShowGrid: Boolean? = null): CompositionGridMode {
      entries.firstOrNull { it.key == raw }?.let { return it }
      return when (legacyShowGrid) {
        false -> OFF
        true -> RULE_OF_THIRDS
        null -> RULE_OF_THIRDS
      }
    }
  }
}

enum class GoldenSpiralOrientation(
  val key: String,
  val label: String,
) {
  BOTTOM_RIGHT("br", "Bottom right"),
  BOTTOM_LEFT("bl", "Bottom left"),
  TOP_LEFT("tl", "Top left"),
  TOP_RIGHT("tr", "Top right");

  fun next(): GoldenSpiralOrientation {
    val all = entries
    return all[(ordinal + 1) % all.size]
  }

  companion object {
    fun fromKey(raw: String?): GoldenSpiralOrientation =
      entries.firstOrNull { it.key == raw } ?: BOTTOM_RIGHT
  }
}

data class NormalizedPoint(val x: Float, val y: Float)

data class NormalizedSegment(
  val start: NormalizedPoint,
  val end: NormalizedPoint,
)

/**
 * Resolution- and aspect-ratio-independent normalized `[0, 1]` geometry for every viewfinder
 * composition overlay. Consumed identically by Compose [androidx.compose.foundation.Canvas]
 * and unit tests so geometry accuracy is verified across 4:3, 1:1, and 16:9 frames.
 */
object CompositionGridGeometry {
  const val PHI_MINOR: Float = 0.38196602f // 1 / phi^2
  const val PHI_MAJOR: Float = 0.618034f // 1 / phi

  fun gridSegments(mode: CompositionGridMode): List<NormalizedSegment> =
    when (mode) {
      CompositionGridMode.OFF -> emptyList()
      CompositionGridMode.RULE_OF_THIRDS ->
        listOf(
          seg(1f / 3f, 0f, 1f / 3f, 1f),
          seg(2f / 3f, 0f, 2f / 3f, 1f),
          seg(0f, 1f / 3f, 1f, 1f / 3f),
          seg(0f, 2f / 3f, 1f, 2f / 3f),
        )
      CompositionGridMode.GOLDEN_RATIO ->
        listOf(
          seg(PHI_MINOR, 0f, PHI_MINOR, 1f),
          seg(PHI_MAJOR, 0f, PHI_MAJOR, 1f),
          seg(0f, PHI_MINOR, 1f, PHI_MINOR),
          seg(0f, PHI_MAJOR, 1f, PHI_MAJOR),
        )
      CompositionGridMode.DIAGONAL ->
        listOf(
          seg(0f, 0f, 1f, 1f),
          seg(1f, 0f, 0f, 1f),
        )
      CompositionGridMode.CENTER_CROSS ->
        listOf(
          seg(0.5f, 0.35f, 0.5f, 0.65f),
          seg(0.35f, 0.5f, 0.65f, 0.5f),
        )
      CompositionGridMode.GOLDEN_SPIRAL -> emptyList()
    }

  data class GoldenSpiralSpec(
    val dividerSegments: List<NormalizedSegment>,
    val arcPoints: List<NormalizedPoint>,
    val focalPoint: NormalizedPoint,
  )

  /**
   * Computes a golden-rectangle subdivision and smooth spiral polyline in normalized `[0, 1]`
   * coordinates, then transforms it for the requested [orientation].
   * Always stays strictly inside `[0, 1] x [0, 1]` regardless of frame aspect ratio.
   */
  fun goldenSpiral(
    orientation: GoldenSpiralOrientation = GoldenSpiralOrientation.BOTTOM_RIGHT,
    iterations: Int = 7,
    samplesPerArc: Int = 12,
  ): GoldenSpiralSpec {
    var left = 0f
    var top = 0f
    var right = 1f
    var bottom = 1f

    val dividers = mutableListOf<NormalizedSegment>()
    val curve = mutableListOf<NormalizedPoint>()

    // Subdivide sequentially clockwise: left -> top -> right -> bottom
    // converging toward the bottom-right golden eye before orientation mirroring.
    val safeIterations = iterations.coerceIn(3, 9)
    val safeSamples = samplesPerArc.coerceIn(6, 24)

    for (step in 0 until safeIterations) {
      val w = right - left
      val h = bottom - top
      val side = step % 4
      val cx: Float
      val cy: Float
      val rx: Float
      val ry: Float
      val startAngleRad: Double
      val sweepRad = Math.PI / 2.0

      when (side) {
        0 -> {
          // Cut left golden square/region
          val splitX = left + w * PHI_MAJOR
          dividers.add(seg(splitX, top, splitX, bottom))
          cx = splitX
          cy = bottom
          rx = splitX - left
          ry = bottom - top
          startAngleRad = Math.PI // 180° -> 270° (bottom-left to top-right corner)
          left = splitX
        }
        1 -> {
          // Cut top region
          val splitY = top + h * PHI_MAJOR
          dividers.add(seg(left, splitY, right, splitY))
          cx = left
          cy = splitY
          rx = right - left
          ry = splitY - top
          startAngleRad = 1.5 * Math.PI // 270° -> 360°
          top = splitY
        }
        2 -> {
          // Cut right region
          val splitX = right - w * PHI_MAJOR
          dividers.add(seg(splitX, top, splitX, bottom))
          cx = splitX
          cy = top
          rx = right - splitX
          ry = bottom - top
          startAngleRad = 0.0 // 0° -> 90°
          right = splitX
        }
        else -> {
          // Cut bottom region
          val splitY = bottom - h * PHI_MAJOR
          dividers.add(seg(left, splitY, right, splitY))
          cx = right
          cy = splitY
          rx = right - left
          ry = bottom - splitY
          startAngleRad = 0.5 * Math.PI // 90° -> 180°
          bottom = splitY
        }
      }

      val startIdx = if (step == 0) 0 else 1
      for (i in startIdx..safeSamples) {
        val t = i.toFloat() / safeSamples.toFloat()
        val angle = startAngleRad + sweepRad * t
        val px = (cx + rx * kotlin.math.cos(angle).toFloat()).coerceIn(0f, 1f)
        val py = (cy + ry * kotlin.math.sin(angle).toFloat()).coerceIn(0f, 1f)
        curve.add(NormalizedPoint(px, py))
      }
    }

    val eye = NormalizedPoint(((left + right) * 0.5f).coerceIn(0f, 1f), ((top + bottom) * 0.5f).coerceIn(0f, 1f))

    fun orient(p: NormalizedPoint): NormalizedPoint =
      when (orientation) {
        GoldenSpiralOrientation.BOTTOM_RIGHT -> p
        GoldenSpiralOrientation.BOTTOM_LEFT -> NormalizedPoint(1f - p.x, p.y)
        GoldenSpiralOrientation.TOP_RIGHT -> NormalizedPoint(p.x, 1f - p.y)
        GoldenSpiralOrientation.TOP_LEFT -> NormalizedPoint(1f - p.x, 1f - p.y)
      }

    return GoldenSpiralSpec(
      dividerSegments = dividers.map { NormalizedSegment(orient(it.start), orient(it.end)) },
      arcPoints = curve.map(::orient),
      focalPoint = orient(eye),
    )
  }

  private fun seg(x1: Float, y1: Float, x2: Float, y2: Float): NormalizedSegment =
    NormalizedSegment(NormalizedPoint(x1, y1), NormalizedPoint(x2, y2))
}

// ---------------------------------------------------------------------------
// 5. Physical Lens Switching & Zoom Utilities
// ---------------------------------------------------------------------------

enum class PhysicalLensRole(
  val shortLabel: String,
  val displayName: String,
  val sortOrder: Int,
) {
  ULTRAWIDE("UW", "Ultra Wide", 0),
  WIDE("W", "Wide", 1),
  TELEPHOTO("T", "Telephoto", 2),
  MACRO("M", "Macro", 3),
  FRONT("F", "Front", 4),
}

enum class LensSwitchStrategy {
  /** Standalone CameraX camera ID selected via CameraSelector filter. */
  CAMERA_SELECTOR,

  /**
   * Sub-camera wrapped inside a logical multi-camera; switched via calibrated zoom ratio
   * targeting the logical camera's lens transition.
   */
  LOGICAL_ZOOM_TARGET,
}

data class PhysicalLensInfo(
  val cameraId: String,
  val role: PhysicalLensRole,
  val label: String,
  val zoomHint: Float,
  val focalLengthMm: Float? = null,
  val equivalentFocalLengthMm: Float? = null,
  val hasFlash: Boolean = false,
  val switchStrategy: LensSwitchStrategy = LensSwitchStrategy.CAMERA_SELECTOR,
  val parentLogicalCameraId: String? = null,
) {
  val isLogicalSubCamera: Boolean
    get() = switchStrategy == LensSwitchStrategy.LOGICAL_ZOOM_TARGET
}

/**
 * Reports whether the active physical sensor behind a logical multi-camera is genuinely confirmed
 * by Camera2 CaptureResult metadata rather than inferred from a requested zoom ratio.
 */
enum class PhysicalSensorConfirmation {
  /** Platform or bound camera does not expose active physical sensor identity. */
  UNAVAILABLE,

  /** Logical multi-camera is bound on API 29+, waiting for or receiving null/unmapped IDs. */
  UNKNOWN,

  /** CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID matched a discovered rear lens. */
  CONFIRMED,
}

data class ActivePhysicalCameraState(
  val confirmation: PhysicalSensorConfirmation = PhysicalSensorConfirmation.UNAVAILABLE,
  val reportedPhysicalCameraId: String? = null,
  val matchedLensId: String? = null,
) {
  val isConfirmed: Boolean
    get() = confirmation == PhysicalSensorConfirmation.CONFIRMED && matchedLensId != null
}

/**
 * Classifies physical focal lengths into honest lens roles using 35mm-equivalent focal length
 * (when sensor physical width is available) or raw focal length heuristics.
 */
object PhysicalLensClassifier {
  fun equivalentFocalLengthMm(focalLengthMm: Float?, sensorPhysicalWidthMm: Float?): Float? {
    if (focalLengthMm == null || focalLengthMm <= 0f) return null
    if (sensorPhysicalWidthMm == null || sensorPhysicalWidthMm <= 0f) return null
    // Full-frame 35mm sensor width = 36 mm
    return focalLengthMm * (36f / sensorPhysicalWidthMm)
  }

  fun classifyRearLens(
    focalLengthMm: Float?,
    equivalentFocalLengthMm: Float?,
    baseWideEquivalentMm: Float?,
    minFocusDistanceDiopters: Float? = null,
    isDedicatedMacroCandidate: Boolean = false,
    isPrimaryWideLens: Boolean = false,
  ): PhysicalLensRole {
    if (
      !isPrimaryWideLens &&
      isDedicatedMacroCandidate &&
      minFocusDistanceDiopters != null &&
      minFocusDistanceDiopters >= 10f
    ) {
      return PhysicalLensRole.MACRO
    }
    if (equivalentFocalLengthMm != null && baseWideEquivalentMm != null && baseWideEquivalentMm > 0f) {
      val ratio = equivalentFocalLengthMm / baseWideEquivalentMm
      return when {
        ratio < 0.78f -> PhysicalLensRole.ULTRAWIDE
        ratio > 1.45f -> PhysicalLensRole.TELEPHOTO
        else -> PhysicalLensRole.WIDE
      }
    }
    val eq = equivalentFocalLengthMm ?: return PhysicalLensRole.WIDE
    return when {
      eq < 20f -> PhysicalLensRole.ULTRAWIDE
      eq > 42f -> PhysicalLensRole.TELEPHOTO
      else -> PhysicalLensRole.WIDE
    }
  }

  fun formatZoomHint(ratio: Float): String {
    val safe = ratio.coerceAtLeast(0.1f)
    return if (abs(safe - safe.roundToInt()) < 0.08f) {
      "${safe.roundToInt()}×"
    } else {
      String.format(java.util.Locale.US, "%.1f×", safe)
    }
  }

  fun computeZoomStops(
    minZoom: Float,
    maxZoom: Float,
    lensZoomHints: List<Float> = emptyList(),
  ): List<Float> {
    val bounds = ZoomLimits.resolveBounds(minZoom, maxZoom)
    if (!bounds.isAdjustable) {
      return listOf(bounds.minZoom)
    }
    val safeMin = bounds.minZoom.coerceAtLeast(0.1f)
    val safeMax = max(safeMin, bounds.maxZoom)
    val candidates = mutableListOf<Float>()

    if (safeMin < 0.85f) {
      candidates.add(roundStop(safeMin))
    }
    candidates.addAll(lensZoomHints.map(::roundStop))
    listOf(1.0f, 2.0f, 3.0f, 5.0f).forEach { std ->
      if (std in safeMin..safeMax) candidates.add(std)
    }
    if (safeMax > 1.0f && candidates.none { abs(it - safeMax) < 0.25f }) {
      candidates.add(roundStop(safeMax))
    }

    val deduped = mutableListOf<Float>()
    for (value in candidates.filter { it in (safeMin - 0.01f)..(safeMax + 0.01f) }.sorted()) {
      val clamped = value.coerceIn(safeMin, safeMax)
      if (deduped.none { abs(it - clamped) < 0.14f }) {
        deduped.add(clamped)
      }
    }
    return deduped.ifEmpty { listOf(min(1.0f, safeMax).coerceAtLeast(safeMin)) }
  }

  private fun roundStop(value: Float): Float = (value * 10f).roundToInt() / 10f
}

/**
 * Single source of truth for effective zoom bounds shared by camera controller, ViewModel,
 * pinch-to-zoom, slider, and quick zoom stops.
 */
object ZoomLimits {
  const val DEFAULT_MIN_ZOOM: Float = 1.0f
  const val DEFAULT_MAX_ZOOM: Float = 4.0f
  const val MAX_USER_ZOOM: Float = 10.0f
  const val FIXED_ZOOM_EPSILON: Float = 0.01f

  data class Bounds(
    val minZoom: Float,
    val maxZoom: Float,
  ) {
    val isAdjustable: Boolean
      get() = (maxZoom - minZoom) > FIXED_ZOOM_EPSILON
  }

  fun resolveBounds(reportedMinZoom: Float, reportedMaxZoom: Float): Bounds {
    val safeMin =
      if (reportedMinZoom.isFinite() && reportedMinZoom > 0f) reportedMinZoom
      else DEFAULT_MIN_ZOOM
    val safeReportedMax =
      if (reportedMaxZoom.isFinite() && reportedMaxZoom > 0f) reportedMaxZoom
      else DEFAULT_MAX_ZOOM
    val effectiveMax = max(safeMin, min(safeReportedMax, MAX_USER_ZOOM))
    return Bounds(minZoom = safeMin, maxZoom = effectiveMax)
  }

  fun clamp(zoomRatio: Float, reportedMinZoom: Float, reportedMaxZoom: Float): Float {
    val bounds = resolveBounds(reportedMinZoom, reportedMaxZoom)
    val safeZoom = if (zoomRatio.isFinite()) zoomRatio else bounds.minZoom
    return safeZoom.coerceIn(bounds.minZoom, bounds.maxZoom)
  }
}

/**
 * Single source of truth for hardware-reported exposure compensation bounds across
 * [com.example.camera.SheerCameraController], [com.example.viewmodel.SheerViewModel], and UI.
 * Guards against NaN, infinite, zero, or inverted ranges/steps.
 */
object ExposureLimits {
  private const val MAX_SLIDER_STEPS = 48

  data class Bounds(
    val minIndex: Int,
    val maxIndex: Int,
    val stepEv: Float,
  ) {
    val isSupported: Boolean
      get() =
        stepEv.isFinite() &&
          stepEv > 0f &&
          maxIndex > minIndex &&
          (minIndex.toFloat() * stepEv).isFinite() &&
          (maxIndex.toFloat() * stepEv).isFinite()

    val minEv: Float
      get() = if (isSupported) minIndex * stepEv else 0f

    val maxEv: Float
      get() = if (isSupported) maxIndex * stepEv else 0f

    /**
     * Discrete intermediate stops strictly between [minEv] and [maxEv] for Compose Slider.
     * Falls back to 0 (continuous slider snapped via [clampEv]) for unsupported or overly dense ranges.
     */
    val sliderSteps: Int
      get() {
        if (!isSupported) return 0
        val intervals = maxIndex - minIndex
        return if (intervals in 2..MAX_SLIDER_STEPS) intervals - 1 else 0
      }
  }

  fun resolve(range: android.util.Range<Int>?, stepEv: Float): Bounds {
    if (range == null || !stepEv.isFinite() || stepEv <= 0f) {
      return Bounds(minIndex = 0, maxIndex = 0, stepEv = 0f)
    }
    val lower = range.lower
    val upper = range.upper
    if (upper <= lower) {
      return Bounds(minIndex = 0, maxIndex = 0, stepEv = 0f)
    }
    val candidate = Bounds(minIndex = lower, maxIndex = upper, stepEv = stepEv)
    return if (candidate.isSupported) candidate else Bounds(minIndex = 0, maxIndex = 0, stepEv = 0f)
  }

  fun clampEv(targetEv: Float, bounds: Bounds): Float {
    if (!bounds.isSupported || !targetEv.isFinite()) return 0f
    val index = (targetEv / bounds.stepEv).roundToInt().coerceIn(bounds.minIndex, bounds.maxIndex)
    return if (index == 0) 0f else index * bounds.stepEv
  }
}

/**
 * Throttles rapid pinch/slider zoom updates so CameraX isn't flooded on every frame while
 * still guaranteeing final settled values can be flushed immediately.
 */
class ZoomRequestThrottler(
  private val minIntervalMs: Long = 28L,
  private val minDelta: Float = 0.015f,
  private val clockMs: () -> Long = System::currentTimeMillis,
) {
  private var lastDispatchMs: Long = Long.MIN_VALUE
  private var lastSentZoom: Float = Float.NaN

  fun shouldDispatch(zoomRatio: Float, force: Boolean = false): Boolean {
    val now = clockMs()
    val delta = if (lastSentZoom.isNaN()) Float.MAX_VALUE else abs(zoomRatio - lastSentZoom)
    if (force && delta > 0.001f) {
      lastDispatchMs = now
      lastSentZoom = zoomRatio
      return true
    }
    if (delta < minDelta) return false
    if (lastDispatchMs != Long.MIN_VALUE && now - lastDispatchMs < minIntervalMs) {
      return false
    }
    lastDispatchMs = now
    lastSentZoom = zoomRatio
    return true
  }

  fun reset(currentZoom: Float = Float.NaN) {
    lastDispatchMs = Long.MIN_VALUE
    lastSentZoom = currentZoom
  }
}

// ---------------------------------------------------------------------------
// 6. Anti-Flicker (Camera2 AE Antibanding)
// ---------------------------------------------------------------------------

/**
 * Maps user-selected lighting frequency anti-flicker modes to Camera2
 * `CaptureRequest.CONTROL_AE_ANTIBANDING_MODE` constants.
 */
enum class AntiFlickerMode(
  val key: String,
  val label: String,
  val description: String,
  val camera2Mode: Int,
) {
  AUTO(
    key = "auto",
    label = "Auto",
    description = "Adapts automatically to 50 Hz and 60 Hz lighting",
    camera2Mode = CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO,
  ),
  HZ_50(
    key = "50hz",
    label = "50 Hz",
    description = "Reduces banding in 50 Hz regions (Europe, Asia, Australia)",
    camera2Mode = CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_50HZ,
  ),
  HZ_60(
    key = "60hz",
    label = "60 Hz",
    description = "Reduces banding in 60 Hz regions (Americas, parts of Asia)",
    camera2Mode = CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_60HZ,
  ),
  OFF(
    key = "off",
    label = "Off",
    description = "Disables AE anti-banding correction",
    camera2Mode = CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_OFF,
  );

  companion object {
    fun fromKey(raw: String?): AntiFlickerMode =
      entries.firstOrNull { it.key == raw } ?: AUTO
  }
}

// ---------------------------------------------------------------------------
// 7. Photo Saving Mode (Original Backup Preference)
// ---------------------------------------------------------------------------

/**
 * Controls whether SHEER stores an untouched original backup alongside each processed frame.
 * Defaults to [SAVE_BOTH] so existing users preserve comparison behavior on upgrade.
 */
enum class PhotoSavingMode(
  val key: String,
  val label: String,
  val description: String,
) {
  SAVE_BOTH(
    key = "both",
    label = "Save both",
    description = "Keeps an original backup for side-by-side comparison alongside the filtered photo",
  ),
  FILTERED_ONLY(
    key = "filtered_only",
    label = "Save filtered only",
    description = "Saves only the processed photo to minimize storage usage",
  );

  val shouldSaveOriginalBackup: Boolean
    get() = this == SAVE_BOTH

  companion object {
    fun fromKey(raw: String?): PhotoSavingMode =
      entries.firstOrNull { it.key == raw } ?: SAVE_BOTH
  }
}
