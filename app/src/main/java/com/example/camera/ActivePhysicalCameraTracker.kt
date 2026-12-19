package com.example.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import com.example.model.ActivePhysicalCameraState
import com.example.model.PhysicalSensorConfirmation
import java.util.concurrent.Executor

/**
 * Observes `CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` on API 29+ via CameraX's
 * `Camera2Interop.Extender.setSessionCaptureCallback` without blocking preview or capture.
 *
 * Lifecycle-safe: once [release] is called, late in-flight capture results are discarded and the
 * listener reference is cleared.
 */
internal class ActivePhysicalCameraTracker(
  private val isLogicalMultiCamera: Boolean,
  private val knownPhysicalLensIds: Set<String>,
  private val sdkInt: Int = Build.VERSION.SDK_INT,
  private val mainExecutor: Executor = Executor { it.run() },
) {
  @Volatile private var released: Boolean = false
  @Volatile private var listener: ((ActivePhysicalCameraState) -> Unit)? = null
  @Volatile private var lastState: ActivePhysicalCameraState = initialState()

  val isObservationSupported: Boolean
    get() = isLogicalMultiCamera && sdkInt >= Build.VERSION_CODES.Q

  val currentState: ActivePhysicalCameraState
    get() = lastState

  val captureCallback: CameraCaptureSession.CaptureCallback? =
    if (isObservationSupported) {
      object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
          session: CameraCaptureSession,
          request: CaptureRequest,
          result: TotalCaptureResult,
        ) {
          if (released) return
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val reportedId =
              runCatching {
                result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
              }.getOrNull()
            onPhysicalCameraIdReported(reportedId)
          }
        }
      }
    } else {
      null
    }

  private fun initialState(): ActivePhysicalCameraState =
    if (isObservationSupported) {
      ActivePhysicalCameraState(
        confirmation = PhysicalSensorConfirmation.UNKNOWN,
        reportedPhysicalCameraId = null,
        matchedLensId = null,
      )
    } else {
      ActivePhysicalCameraState(
        confirmation = PhysicalSensorConfirmation.UNAVAILABLE,
        reportedPhysicalCameraId = null,
        matchedLensId = null,
      )
    }

  fun setListener(onChanged: (ActivePhysicalCameraState) -> Unit) {
    if (released) return
    listener = onChanged
    val snapshot = lastState
    mainExecutor.execute {
      if (!released) {
        onChanged(snapshot)
      }
    }
  }

  /**
   * Maps a reported physical camera ID (or null/blank) to an honest [ActivePhysicalCameraState]
   * without inferring identity from zoom ratio. Deduplicates unchanged states.
   */
  fun onPhysicalCameraIdReported(rawPhysicalCameraId: String?) {
    if (released) return
    val next =
      if (!isObservationSupported) {
        ActivePhysicalCameraState(
          confirmation = PhysicalSensorConfirmation.UNAVAILABLE,
          reportedPhysicalCameraId = null,
          matchedLensId = null,
        )
      } else {
        val cleanId = rawPhysicalCameraId?.takeIf { it.isNotBlank() }
        if (cleanId == null) {
          ActivePhysicalCameraState(
            confirmation = PhysicalSensorConfirmation.UNKNOWN,
            reportedPhysicalCameraId = null,
            matchedLensId = null,
          )
        } else {
          val matched = if (cleanId in knownPhysicalLensIds) cleanId else null
          ActivePhysicalCameraState(
            confirmation =
              if (matched != null) PhysicalSensorConfirmation.CONFIRMED
              else PhysicalSensorConfirmation.UNKNOWN,
            reportedPhysicalCameraId = cleanId,
            matchedLensId = matched,
          )
        }
      }

    if (next == lastState) return
    lastState = next
    val target = listener ?: return
    mainExecutor.execute {
      if (!released) {
        target(next)
      }
    }
  }

  fun release() {
    released = true
    listener = null
  }
}
