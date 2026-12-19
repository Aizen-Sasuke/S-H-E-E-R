package com.example.feedback

import android.content.Context
import android.os.Build
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Semantic tactile cues used across SHEER.
 * Continuous gestures (such as zooming or dragging sliders) intentionally emit no haptics.
 */
enum class SheerHapticCue(val minIntervalMs: Long) {
  SHUTTER_PRESS(minIntervalMs = 110L),
  CAPTURE_SUCCESS(minIntervalMs = 140L),
  CAPTURE_FAILURE(minIntervalMs = 140L),
  SELECTION_TICK(minIntervalMs = 45L),
  CAMERA_SWITCH(minIntervalMs = 140L),
  FAVORITE_TOGGLE(minIntervalMs = 80L),
  DESTRUCTIVE_CONFIRM(minIntervalMs = 160L),
}

internal interface HapticBackend {
  val hasVibrator: Boolean

  fun perform(cue: SheerHapticCue): Boolean
}

/**
 * Platform haptic backend using standard View.performHapticFeedback constants.
 * Avoids custom vibration waveforms, requires no VIBRATE permission, respects OS touch feedback,
 * and safely no-ops on devices without vibration hardware.
 */
internal class AndroidViewHapticBackend(
  private val context: Context,
  private val viewProvider: () -> View?,
) : HapticBackend {

  override val hasVibrator: Boolean
    get() = queryHasVibrator(context)

  override fun perform(cue: SheerHapticCue): Boolean {
    val view = viewProvider() ?: return false
    val constant = hapticConstantFor(cue)
    return runCatching { view.performHapticFeedback(constant) }.getOrDefault(false)
  }

  companion object {
    @Suppress("DEPRECATION")
    fun queryHasVibrator(context: Context): Boolean =
      runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager =
              context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator?.hasVibrator() == true
          } else {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            vibrator?.hasVibrator() == true
          }
        }
        .getOrDefault(false)

    fun hapticConstantFor(cue: SheerHapticCue): Int =
      when (cue) {
        SheerHapticCue.SHUTTER_PRESS -> HapticFeedbackConstants.CLOCK_TICK
        SheerHapticCue.CAPTURE_SUCCESS ->
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
          } else {
            HapticFeedbackConstants.CONTEXT_CLICK
          }
        SheerHapticCue.CAPTURE_FAILURE ->
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
          } else {
            HapticFeedbackConstants.LONG_PRESS
          }
        SheerHapticCue.SELECTION_TICK -> HapticFeedbackConstants.CLOCK_TICK
        SheerHapticCue.CAMERA_SWITCH -> HapticFeedbackConstants.CONTEXT_CLICK
        SheerHapticCue.FAVORITE_TOGGLE -> HapticFeedbackConstants.CLOCK_TICK
        SheerHapticCue.DESTRUCTIVE_CONFIRM ->
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
          } else {
            HapticFeedbackConstants.VIRTUAL_KEY
          }
      }
  }
}

/**
 * Coordinates restrained, preference-gated, debounced haptic cues.
 */
class SheerHapticFeedback internal constructor(
  private val backend: HapticBackend,
  private val clockMs: () -> Long = System::currentTimeMillis,
) {

  private val lastPlayedAt = mutableMapOf<SheerHapticCue, Long>()

  fun perform(cue: SheerHapticCue, enabled: Boolean): Boolean {
    if (!enabled) return false
    if (!backend.hasVibrator) return false
    val now = clockMs()
    val previous = lastPlayedAt[cue]
    if (previous != null && now - previous < cue.minIntervalMs) {
      return false
    }
    val performed = runCatching { backend.perform(cue) }.getOrDefault(false)
    if (performed) {
      lastPlayedAt[cue] = now
    }
    return performed
  }
}
