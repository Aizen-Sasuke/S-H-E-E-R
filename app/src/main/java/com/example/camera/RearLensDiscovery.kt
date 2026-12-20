package com.example.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import com.example.model.LensSwitchStrategy
import com.example.model.PhysicalLensClassifier
import com.example.model.PhysicalLensInfo
import com.example.model.PhysicalLensRole
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure snapshot of the Camera2 characteristics needed to decide whether a rear camera or logical
 * multi-camera physical sub-camera is a usable still-photography lens.
 */
internal data class CameraCharacteristicsSnapshot(
  val cameraId: String,
  val lensFacing: Int?,
  val capabilities: IntArray?,
  val hasJpegOutput: Boolean,
  val focalLengthMm: Float?,
  val sensorPhysicalWidthMm: Float?,
  val minFocusDistanceDiopters: Float?,
  val hasFlash: Boolean,
  val colorFilterArrangement: Int? = null,
  val physicalCameraIds: Set<String> = emptySet(),
  val zoomRange: Pair<Float, Float>? = null,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is CameraCharacteristicsSnapshot) return false
    return cameraId == other.cameraId &&
      lensFacing == other.lensFacing &&
      capabilities.contentEquals(other.capabilities) &&
      hasJpegOutput == other.hasJpegOutput &&
      focalLengthMm == other.focalLengthMm &&
      sensorPhysicalWidthMm == other.sensorPhysicalWidthMm &&
      minFocusDistanceDiopters == other.minFocusDistanceDiopters &&
      hasFlash == other.hasFlash &&
      colorFilterArrangement == other.colorFilterArrangement &&
      physicalCameraIds == other.physicalCameraIds &&
      zoomRange == other.zoomRange
  }

  override fun hashCode(): Int {
    var result = cameraId.hashCode()
    result = 31 * result + (lensFacing ?: 0)
    result = 31 * result + (capabilities?.contentHashCode() ?: 0)
    result = 31 * result + hasJpegOutput.hashCode()
    result = 31 * result + (focalLengthMm?.hashCode() ?: 0)
    result = 31 * result + (sensorPhysicalWidthMm?.hashCode() ?: 0)
    result = 31 * result + (minFocusDistanceDiopters?.hashCode() ?: 0)
    result = 31 * result + hasFlash.hashCode()
    result = 31 * result + (colorFilterArrangement ?: 0)
    result = 31 * result + physicalCameraIds.hashCode()
    result = 31 * result + (zoomRange?.hashCode() ?: 0)
    return result
  }
}

internal object RearLensDiscovery {

  private const val CAPABILITY_BACKWARD_COMPATIBLE =
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE
  private const val CAPABILITY_LOGICAL_MULTI_CAMERA =
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA // API 28 (11)
  private const val CAPABILITY_MONOCHROME =
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME // API 28 (12)
  private const val CFA_MONO =
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_MONO // API 29 (5)
  private const val CFA_NIR =
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_NIR // API 29 (6)

  fun hasBackwardCompatibleCapability(capabilities: IntArray?): Boolean =
    capabilities != null && CAPABILITY_BACKWARD_COMPATIBLE in capabilities

  fun hasLogicalMultiCameraCapability(
    capabilities: IntArray?,
    sdkInt: Int = Build.VERSION.SDK_INT,
  ): Boolean =
    sdkInt >= Build.VERSION_CODES.P &&
      capabilities != null &&
      CAPABILITY_LOGICAL_MULTI_CAMERA in capabilities

  fun isMonochromeOrIr(
    capabilities: IntArray?,
    colorFilterArrangement: Int?,
    sdkInt: Int = Build.VERSION.SDK_INT,
  ): Boolean {
    if (sdkInt >= Build.VERSION_CODES.P &&
      capabilities != null &&
      CAPABILITY_MONOCHROME in capabilities
    ) {
      return true
    }
    if (sdkInt >= Build.VERSION_CODES.Q && colorFilterArrangement != null) {
      if (colorFilterArrangement == CFA_MONO || colorFilterArrangement == CFA_NIR) {
        return true
      }
    }
    return false
  }

  /**
   * Returns true only for rear-facing, backward-compatible, JPEG-capable color still cameras.
   * Excludes depth-only, IR, monochrome-only, and non-imaging descriptors.
   */
  fun isUsableRearPhotographyCamera(
    snapshot: CameraCharacteristicsSnapshot,
    sdkInt: Int = Build.VERSION.SDK_INT,
  ): Boolean {
    if (snapshot.lensFacing != CameraCharacteristics.LENS_FACING_BACK) return false
    if (!hasBackwardCompatibleCapability(snapshot.capabilities)) return false
    if (!snapshot.hasJpegOutput) return false
    if (isMonochromeOrIr(snapshot.capabilities, snapshot.colorFilterArrangement, sdkInt)) {
      return false
    }
    return true
  }

  fun snapshotFromCameraCharacteristics(
    cameraId: String,
    characteristics: CameraCharacteristics,
    zoomRange: Pair<Float, Float>? = null,
    sdkInt: Int = Build.VERSION.SDK_INT,
  ): CameraCharacteristicsSnapshot? =
    runCatching {
      val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
      val capabilities =
        characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
      val streamMap =
        characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
      val hasNormalJpeg =
        runCatching { !streamMap?.getOutputSizes(ImageFormat.JPEG).isNullOrEmpty() }
          .getOrDefault(false)
      val hasHighResJpeg =
        if (sdkInt >= Build.VERSION_CODES.M) {
          runCatching {
            !streamMap?.getHighResolutionOutputSizes(ImageFormat.JPEG).isNullOrEmpty()
          }.getOrDefault(false)
        } else {
          false
        }
      val focal =
        characteristics
          .get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
          ?.firstOrNull()
          ?.takeIf { it > 0f && it.isFinite() }
      val sensorSize = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
      val sensorWidth = sensorSize?.width?.takeIf { it > 0f && it.isFinite() }
      val minFocus =
        characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
      val hasFlash =
        characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
      val cfa =
        if (sdkInt >= Build.VERSION_CODES.Q) {
          runCatching {
            characteristics.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)
          }.getOrNull()
        } else {
          null
        }
      val physicalIds =
        if (sdkInt >= Build.VERSION_CODES.P && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          runCatching { characteristics.physicalCameraIds }.getOrDefault(emptySet())
        } else {
          emptySet()
        }

      CameraCharacteristicsSnapshot(
        cameraId = cameraId,
        lensFacing = facing,
        capabilities = capabilities,
        hasJpegOutput = hasNormalJpeg || hasHighResJpeg,
        focalLengthMm = focal,
        sensorPhysicalWidthMm = sensorWidth,
        minFocusDistanceDiopters = minFocus,
        hasFlash = hasFlash,
        colorFilterArrangement = cfa,
        physicalCameraIds = physicalIds,
        zoomRange = zoomRange,
      )
    }.getOrNull()

  fun readSnapshotFromCameraManager(
    cameraManager: CameraManager?,
    cameraId: String,
    zoomRange: Pair<Float, Float>? = null,
    sdkInt: Int = Build.VERSION.SDK_INT,
  ): CameraCharacteristicsSnapshot? {
    if (cameraManager == null) return null
    val chars =
      runCatching { cameraManager.getCameraCharacteristics(cameraId) }.getOrNull() ?: return null
    return snapshotFromCameraCharacteristics(
      cameraId = cameraId,
      characteristics = chars,
      zoomRange = zoomRange,
      sdkInt = sdkInt,
    )
  }

  /**
   * Discovers selectable rear cameras from CameraX-exposed standalone/logical snapshots and an
   * optional lookup for API 28+ logical physical sub-camera characteristics.
   *
   * Unlike the previous implementation, this does NOT require `rawLenses.size == 1`: devices
   * exposing both a logical multi-camera AND standalone rear cameras (e.g., macro/aux) keep both
   * their valid logical sub-cameras and usable standalone cameras.
   */
  fun discoverFromSnapshots(
    standaloneSnapshots: List<CameraCharacteristicsSnapshot>,
    lookupPhysicalCharacteristics: (String) -> CameraCharacteristicsSnapshot? = { null },
    sdkInt: Int = Build.VERSION.SDK_INT,
  ): List<PhysicalLensInfo> {
    if (standaloneSnapshots.isEmpty()) return emptyList()

    data class RawLens(
      val id: String,
      val focalMm: Float?,
      val eqFocalMm: Float?,
      val minFocusDiopters: Float?,
      val hasFlash: Boolean,
      val strategy: LensSwitchStrategy,
      val parentLogicalCameraId: String?,
      val parentZoomRange: Pair<Float, Float>?,
    )

    val usableStandalones =
      standaloneSnapshots
        .distinctBy { it.cameraId }
        .filter { isUsableRearPhotographyCamera(it, sdkInt) }
    if (usableStandalones.isEmpty()) return emptyList()

    val standaloneIds = usableStandalones.mapTo(mutableSetOf()) { it.cameraId }
    val rawLenses = mutableListOf<RawLens>()
    val seenEntries = mutableSetOf<String>()

    fun addRaw(raw: RawLens) {
      val key = "${raw.strategy.name}:${raw.parentLogicalCameraId}:${raw.id}"
      if (seenEntries.add(key)) {
        rawLenses.add(raw)
      }
    }

    for (camera in usableStandalones) {
      val isLogical =
        hasLogicalMultiCameraCapability(camera.capabilities, sdkInt) &&
          camera.physicalCameraIds.size >= 2
      val zoomRange = camera.zoomRange
      val validZoomRange = zoomRange == null || zoomRange.first <= zoomRange.second

      val expandedPhysicals =
        if (isLogical && validZoomRange) {
          camera.physicalCameraIds.mapNotNull { physId ->
            // Skip physical IDs that are already independently exposed as usable standalone cameras
            // so we prefer direct CameraSelector switching without duplicating the sensor.
            if (physId in standaloneIds) return@mapNotNull null
            val physSnapshot =
              runCatching { lookupPhysicalCharacteristics(physId) }.getOrNull()
                ?: return@mapNotNull null
            if (!isUsableRearPhotographyCamera(physSnapshot, sdkInt)) {
              return@mapNotNull null
            }
            val eq =
              PhysicalLensClassifier.equivalentFocalLengthMm(
                physSnapshot.focalLengthMm,
                physSnapshot.sensorPhysicalWidthMm,
              )
            if (eq == null && physSnapshot.focalLengthMm == null) {
              return@mapNotNull null
            }
            RawLens(
              id = physId,
              focalMm = physSnapshot.focalLengthMm,
              eqFocalMm = eq,
              minFocusDiopters = physSnapshot.minFocusDistanceDiopters,
              hasFlash = physSnapshot.hasFlash || camera.hasFlash,
              strategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET,
              parentLogicalCameraId = camera.cameraId,
              parentZoomRange = zoomRange,
            )
          }
        } else {
          emptyList()
        }

      // Count how many usable physical sub-cameras belong to this logical camera (including any
      // standalone cameras that matched a physical ID).
      val shadowedStandaloneCount =
        if (isLogical && validZoomRange) {
          camera.physicalCameraIds.count { it in standaloneIds }
        } else {
          0
        }

      if (expandedPhysicals.size + shadowedStandaloneCount >= 2 && expandedPhysicals.isNotEmpty()) {
        expandedPhysicals.forEach(::addRaw)
      } else {
        // Keep the camera itself as a selectable standalone/logical CameraSelector entry.
        val eq =
          PhysicalLensClassifier.equivalentFocalLengthMm(
            camera.focalLengthMm,
            camera.sensorPhysicalWidthMm,
          )
        addRaw(
          RawLens(
            id = camera.cameraId,
            focalMm = camera.focalLengthMm,
            eqFocalMm = eq,
            minFocusDiopters = camera.minFocusDistanceDiopters,
            hasFlash = camera.hasFlash,
            strategy = LensSwitchStrategy.CAMERA_SELECTOR,
            parentLogicalCameraId = camera.cameraId,
            parentZoomRange = zoomRange,
          ),
        )
      }
    }

    if (rawLenses.isEmpty()) return emptyList()

    val wideCandidates = rawLenses.filter { it.eqFocalMm != null && it.eqFocalMm in 22f..35f }
    val primaryWideLens =
      wideCandidates.minWithOrNull(
        compareBy<RawLens> { if (it.eqFocalMm != null && it.eqFocalMm in 22f..29f) 0 else 1 }
          .thenBy { if ((it.minFocusDiopters ?: 0f) < 15f) 0 else 1 }
          .thenBy { if (it.hasFlash) 0 else 1 }
          .thenBy { abs((it.eqFocalMm ?: 26f) - 26f) },
      ) ?: rawLenses.filter { it.eqFocalMm != null }.minByOrNull { abs((it.eqFocalMm ?: 26f) - 26f) }

    val wideBaselineEq = primaryWideLens?.eqFocalMm

    val classified =
      rawLenses
        .map { raw ->
          val isPrimaryWide = raw === primaryWideLens
          val role =
            PhysicalLensClassifier.classifyRearLens(
              focalLengthMm = raw.focalMm,
              equivalentFocalLengthMm = raw.eqFocalMm,
              baseWideEquivalentMm = wideBaselineEq,
              minFocusDistanceDiopters = raw.minFocusDiopters,
              isDedicatedMacroCandidate =
                !isPrimaryWide &&
                  rawLenses.size >= 3 &&
                  raw.eqFocalMm != null &&
                  raw.eqFocalMm in 22f..40f,
              isPrimaryWideLens = isPrimaryWide,
            )
          val rawHint =
            if (raw.eqFocalMm != null && wideBaselineEq != null && wideBaselineEq > 0f) {
              (raw.eqFocalMm / wideBaselineEq).coerceIn(0.4f, 10.0f)
            } else {
              1.0f
            }
          val range = raw.parentZoomRange
          val clampedHint =
            if (range != null && range.first <= range.second && range.second > 0f) {
              rawHint.coerceIn(range.first, range.second)
            } else {
              rawHint
            }
          val roundedHint = (clampedHint * 10f).roundToInt() / 10f
          val label =
            if (role == PhysicalLensRole.MACRO) {
              role.shortLabel
            } else {
              PhysicalLensClassifier.formatZoomHint(clampedHint)
            }
          PhysicalLensInfo(
            cameraId = raw.id,
            role = role,
            label = label,
            zoomHint = roundedHint,
            focalLengthMm = raw.focalMm,
            equivalentFocalLengthMm = raw.eqFocalMm,
            hasFlash = raw.hasFlash,
            switchStrategy = raw.strategy,
            parentLogicalCameraId = raw.parentLogicalCameraId,
          )
        }
        .sortedWith(
          compareBy<PhysicalLensInfo> { it.role.sortOrder }
            .thenBy { it.zoomHint }
            .thenBy { if (it.switchStrategy == LensSwitchStrategy.CAMERA_SELECTOR) 0 else 1 }
            .thenBy { if (it.hasFlash) 0 else 1 }
            .thenBy { if (it.equivalentFocalLengthMm != null) 0 else 1 },
        )

    // Deduplicate identical roles with nearly identical zoom hints while preserving the preferred
    // entry (direct CameraSelector > logical zoom target, flash-capable > no flash).
    val result = mutableListOf<PhysicalLensInfo>()
    for (lens in classified) {
      if (result.none { it.role == lens.role && abs(it.zoomHint - lens.zoomHint) < 0.15f }) {
        result.add(lens)
      }
    }
    return result
  }
}
