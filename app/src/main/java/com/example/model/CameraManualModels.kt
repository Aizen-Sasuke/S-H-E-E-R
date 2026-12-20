package com.example.model

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Range
import java.util.Locale
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// 1. Tap-to-Focus & Metering State
// ---------------------------------------------------------------------------

enum class FocusReticlePhase {
  IDLE,
  FOCUSING,
  FOCUSED,
  LOCKED,
  FAILED,
}

data class FocusIndicatorState(
  val normalizedX: Float = 0.5f,
  val normalizedY: Float = 0.5f,
  val phase: FocusReticlePhase = FocusReticlePhase.IDLE,
  val isAfAeLocked: Boolean = false,
  val requestId: Long = 0L,
) {
  val isVisible: Boolean
    get() = phase != FocusReticlePhase.IDLE
}

data class FocusMeteringRequest(
  val viewX: Float,
  val viewY: Float,
  val normalizedX: Float,
  val normalizedY: Float,
  val lockAfAe: Boolean = false,
)

enum class FocusMeteringOutcome {
  SUCCESS,
  NOT_FOCUSED,
  CANCELLED,
  UNSUPPORTED,
  FAILED,
}

// ---------------------------------------------------------------------------
// 2. Honest Camera2 White Balance & Manual Exposure Controls
// ---------------------------------------------------------------------------

/**
 * Hardware Camera2 white balance presets mapped strictly to [CaptureRequest.CONTROL_AWB_MODE].
 * Presets are only exposed when reported in `CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES`.
 */
enum class WhiteBalancePreset(
  val key: String,
  val label: String,
  val shortLabel: String,
  val camera2AwbMode: Int,
) {
  AUTO("auto", "Auto", "AWB", CaptureRequest.CONTROL_AWB_MODE_AUTO),
  DAYLIGHT("daylight", "Daylight", "DAY", CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT),
  CLOUDY("cloudy", "Cloudy", "CLD", CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
  TUNGSTEN("tungsten", "Tungsten", "INC", CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT),
  FLUORESCENT("fluorescent", "Fluorescent", "FLU", CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT);

  companion object {
    fun fromKey(raw: String?): WhiteBalancePreset =
      entries.firstOrNull { it.key == raw } ?: AUTO
  }
}

/**
 * Genuine manual photography capabilities queried from Camera2 characteristics of the currently
 * bound camera. Unsupported controls are hidden or disabled honestly rather than simulated.
 */
data class ManualCameraCapabilities(
  val supportedWhiteBalancePresets: List<WhiteBalancePreset> = listOf(WhiteBalancePreset.AUTO),
  val supportsManualAe: Boolean = false,
  val isoRange: Range<Int>? = null,
  val exposureTimeRangeNs: Range<Long>? = null,
  val isFocusMeteringSupported: Boolean = true,
) {
  val supportsManualWhiteBalance: Boolean
    get() = supportedWhiteBalancePresets.any { it != WhiteBalancePreset.AUTO }

  val supportsManualIso: Boolean
    get() =
      supportsManualAe &&
        isoRange != null &&
        isoRange.lower > 0 &&
        isoRange.upper > isoRange.lower

  val supportsManualShutter: Boolean
    get() =
      supportsManualAe &&
        exposureTimeRangeNs != null &&
        exposureTimeRangeNs.lower > 0L &&
        exposureTimeRangeNs.upper > exposureTimeRangeNs.lower

  val supportsAnyManualExposure: Boolean
    get() = supportsManualIso || supportsManualShutter

  val supportsAnyManualControl: Boolean
    get() = supportsManualWhiteBalance || supportsAnyManualExposure
}

/**
 * Active physical sensor overrides. `null` ISO or shutter speed indicates automatic exposure.
 * Always defaults to fully Auto so casual shooting stays effortless.
 */
data class ManualCameraSettings(
  val whiteBalance: WhiteBalancePreset = WhiteBalancePreset.AUTO,
  val iso: Int? = null,
  val shutterSpeedNs: Long? = null,
) {
  val isManualExposureActive: Boolean
    get() = iso != null || shutterSpeedNs != null

  val isAnyManualActive: Boolean
    get() = whiteBalance != WhiteBalancePreset.AUTO || isManualExposureActive
}

object ManualCameraCapabilitiesResolver {
  fun fromCamera2(
    availableAwbModes: IntArray?,
    availableAeModes: IntArray?,
    availableCapabilities: IntArray?,
    sensitivityRange: Range<Int>?,
    exposureTimeRangeNs: Range<Long>?,
    maxRegionsAf: Int? = null,
    maxRegionsAe: Int? = null,
  ): ManualCameraCapabilities {
    val awbSet = availableAwbModes?.toSet().orEmpty()
    val supportedWb =
      if (awbSet.isEmpty()) {
        listOf(WhiteBalancePreset.AUTO)
      } else {
        WhiteBalancePreset.entries
          .filter { it.camera2AwbMode in awbSet }
          .ifEmpty { listOf(WhiteBalancePreset.AUTO) }
      }

    val hasAeOffMode =
      availableAeModes?.contains(CaptureRequest.CONTROL_AE_MODE_OFF) == true
    val hasManualSensorCap =
      availableCapabilities?.contains(
        CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR,
      ) == true
    val validIso = sensitivityRange?.takeIf { it.lower > 0 && it.upper > it.lower }
    val validShutter = exposureTimeRangeNs?.takeIf { it.lower > 0L && it.upper > it.lower }
    val supportsManualAe =
      hasAeOffMode && hasManualSensorCap && (validIso != null || validShutter != null)

    val focusSupported =
      (maxRegionsAf == null && maxRegionsAe == null) ||
        ((maxRegionsAf ?: 0) > 0 || (maxRegionsAe ?: 0) > 0)

    return ManualCameraCapabilities(
      supportedWhiteBalancePresets = supportedWb,
      supportsManualAe = supportsManualAe,
      isoRange = if (supportsManualAe) validIso else null,
      exposureTimeRangeNs = if (supportsManualAe) validShutter else null,
      isFocusMeteringSupported = focusSupported,
    )
  }
}

object ManualExposureMath {
  private val STANDARD_ISO_STOPS =
    listOf(50, 100, 200, 400, 800, 1600, 3200, 6400, 12800)

  private val STANDARD_SHUTTER_STOPS_NS =
    listOf(
      250_000L, // 1/4000s
      500_000L, // 1/2000s
      1_000_000L, // 1/1000s
      2_000_000L, // 1/500s
      4_000_000L, // 1/250s
      8_000_000L, // 1/125s
      16_666_667L, // 1/60s
      33_333_333L, // 1/30s
      66_666_667L, // 1/15s
      125_000_000L, // 1/8s
      250_000_000L, // 1/4s
      500_000_000L, // 1/2s
      1_000_000_000L, // 1s
      2_000_000_000L, // 2s
      4_000_000_000L, // 4s
    )

  const val DEFAULT_FALLBACK_ISO = 200
  const val DEFAULT_FALLBACK_SHUTTER_NS = 16_666_667L // ~1/60s

  fun clampIso(iso: Int, capabilities: ManualCameraCapabilities): Int? {
    if (!capabilities.supportsManualIso) return null
    val range = capabilities.isoRange ?: return null
    return iso.coerceIn(range.lower, range.upper)
  }

  fun clampShutterNs(shutterNs: Long, capabilities: ManualCameraCapabilities): Long? {
    if (!capabilities.supportsManualShutter) return null
    val range = capabilities.exposureTimeRangeNs ?: return null
    return shutterNs.coerceIn(range.lower, range.upper)
  }

  /**
   * Re-validates active [ManualCameraSettings] against a newly bound camera's capabilities so
   * unsupported WB presets or out-of-range ISO/shutter values never leak across lens switches.
   */
  fun sanitize(
    settings: ManualCameraSettings,
    capabilities: ManualCameraCapabilities,
  ): ManualCameraSettings {
    val safeWb =
      if (settings.whiteBalance in capabilities.supportedWhiteBalancePresets) {
        settings.whiteBalance
      } else {
        WhiteBalancePreset.AUTO
      }
    val safeIso = settings.iso?.let { clampIso(it, capabilities) }
    val safeShutter = settings.shutterSpeedNs?.let { clampShutterNs(it, capabilities) }
    return ManualCameraSettings(
      whiteBalance = safeWb,
      iso = safeIso,
      shutterSpeedNs = safeShutter,
    )
  }

  /**
   * Resolves concrete Camera2 `SENSOR_SENSITIVITY` and `SENSOR_EXPOSURE_TIME` values when manual
   * AE (`CONTROL_AE_MODE_OFF`) is active, filling in a safe clamped companion value if only one
   * of ISO or shutter speed was explicitly chosen by the user.
   */
  fun resolveManualAePair(
    settings: ManualCameraSettings,
    capabilities: ManualCameraCapabilities,
  ): Pair<Int?, Long?>? {
    if (!capabilities.supportsManualAe || !settings.isManualExposureActive) return null
    val iso =
      when {
        !capabilities.supportsManualIso -> null
        settings.iso != null -> clampIso(settings.iso, capabilities)
        else -> clampIso(DEFAULT_FALLBACK_ISO, capabilities)
      }
    val shutterNs =
      when {
        !capabilities.supportsManualShutter -> null
        settings.shutterSpeedNs != null -> clampShutterNs(settings.shutterSpeedNs, capabilities)
        else -> clampShutterNs(DEFAULT_FALLBACK_SHUTTER_NS, capabilities)
      }
    if (iso == null && shutterNs == null) return null
    return iso to shutterNs
  }

  fun isoStops(range: Range<Int>?): List<Int> {
    if (range == null || range.lower <= 0 || range.upper <= range.lower) return emptyList()
    val inRange = STANDARD_ISO_STOPS.filter { it in range.lower..range.upper }.toMutableList()
    if (inRange.isEmpty()) {
      inRange.add(range.lower)
      inRange.add(range.upper)
    } else {
      if (range.lower < inRange.first()) inRange.add(0, range.lower)
      if (range.upper > inRange.last()) inRange.add(range.upper)
    }
    return inRange.distinct().sorted()
  }

  fun shutterStopsNs(range: Range<Long>?): List<Long> {
    if (range == null || range.lower <= 0L || range.upper <= range.lower) return emptyList()
    val inRange = STANDARD_SHUTTER_STOPS_NS.filter { it in range.lower..range.upper }.toMutableList()
    if (inRange.isEmpty()) {
      inRange.add(range.lower)
      inRange.add(range.upper)
    }
    return inRange.distinct().sorted()
  }

  fun formatShutterSpeed(exposureTimeNs: Long): String {
    if (exposureTimeNs <= 0L) return "AUTO"
    val seconds = exposureTimeNs / 1_000_000_000.0
    return if (seconds >= 0.3) {
      String.format(Locale.US, "%.1fs", seconds)
    } else {
      val denom = (1.0 / seconds).roundToInt().coerceAtLeast(1)
      "1/${denom}s"
    }
  }
}
