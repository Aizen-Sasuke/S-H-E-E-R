package com.example.feedback

import android.content.Context
import android.hardware.Camera
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaActionSound
import android.media.SoundPool
import android.os.Build
import com.example.R
import com.example.model.SheerPresets

enum class ShutterSoundProfile {
  JUNE,
  MABEL,
  FRANKIE,
  MONO;

  companion object {
    fun forPresetId(presetId: String): ShutterSoundProfile =
      when (SheerPresets.normalizePresetId(presetId)) {
        "nokia", "mabel", "pocket_c", "quick_400", "square_600" -> MABEL
        "frankie", "amber_30", "moody_x" -> FRANKIE
        "sh_02", "street_28", "toy_120" -> MONO
        else -> JUNE
      }
  }
}

enum class ShutterSoundResult {
  PLAYED_CUSTOM,
  PLAYED_SYSTEM_MANDATORY,
  SKIPPED_DISABLED,
  SKIPPED_SILENT,
  SKIPPED_COOLDOWN,
  SKIPPED_MISSING_RESOURCE,
  SKIPPED_ERROR,
}

internal interface DeviceShutterPolicy {
  val isSystemShutterSoundMandatory: Boolean
  val isRingerNormal: Boolean
}

internal interface ShutterSoundBackend {
  fun preload(profiles: Iterable<ShutterSoundProfile>)

  fun playCustom(profile: ShutterSoundProfile): Boolean

  fun playSystemMandatory(): Boolean

  fun stopAll()

  fun release()
}

/**
 * Queries Android's OS-enforced shutter sound requirement and current ringer mode.
 * Never attempts to mute, override, or bypass mandatory system shutter sounds.
 */
class AndroidDeviceShutterPolicy(
  context: Context,
) : DeviceShutterPolicy {

  private val appContext = context.applicationContext

  override val isSystemShutterSoundMandatory: Boolean
    get() = queryMandatoryShutterSound()

  override val isRingerNormal: Boolean
    get() =
      runCatching {
          val audioManager =
            appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
          audioManager?.ringerMode == AudioManager.RINGER_MODE_NORMAL
        }
        .getOrDefault(false)

  companion object {
    @Suppress("DEPRECATION")
    internal fun queryMandatoryShutterSound(): Boolean {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return runCatching { MediaActionSound.mustPlayShutterSound() }.getOrDefault(false)
      }
      return runCatching {
          val count = Camera.getNumberOfCameras()
          val info = Camera.CameraInfo()
          var forced = false
          for (i in 0 until count) {
            Camera.getCameraInfo(i, info)
            if (!info.canDisableShutterSound) {
              forced = true
              break
            }
          }
          forced
        }
        .getOrDefault(false)
    }
  }
}

/**
 * Lightweight SoundPool-backed audio backend for SHEER's original local shutter assets.
 * Enforces single-stream non-overlapping playback and gracefully tolerates missing resources.
 */
internal class AndroidSoundPoolBackend(
  context: Context,
  private val resourceProvider: (ShutterSoundProfile) -> Int = ::defaultRawResourceFor,
) : ShutterSoundBackend {

  private val appContext = context.applicationContext
  private val lock = Any()
  private var soundPool: SoundPool? = null
  private var mediaActionSound: MediaActionSound? = null
  private val sampleIds = mutableMapOf<ShutterSoundProfile, Int>()
  private val loadedSampleIds = mutableSetOf<Int>()
  private var lastStreamId: Int = 0
  private var released: Boolean = false

  private fun ensureSoundPoolLocked(): SoundPool? {
    if (released) return null
    soundPool?.let { return it }
    return runCatching {
        val attributes =
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        SoundPool.Builder()
          .setMaxStreams(1)
          .setAudioAttributes(attributes)
          .build()
          .apply {
            setOnLoadCompleteListener { _, sampleId, status ->
              synchronized(lock) {
                if (!released && status == 0) {
                  loadedSampleIds.add(sampleId)
                }
              }
            }
          }
      }
      .getOrNull()
      ?.also { soundPool = it }
  }

  override fun preload(profiles: Iterable<ShutterSoundProfile>) {
    synchronized(lock) {
      val pool = ensureSoundPoolLocked() ?: return
      for (profile in profiles) {
        if (profile in sampleIds) continue
        val resId = resourceProvider(profile)
        if (resId == 0) continue
        val sampleId = runCatching { pool.load(appContext, resId, 1) }.getOrDefault(0)
        if (sampleId != 0) {
          sampleIds[profile] = sampleId
        }
      }
    }
  }

  override fun playCustom(profile: ShutterSoundProfile): Boolean {
    synchronized(lock) {
      if (released) return false
      val pool = ensureSoundPoolLocked() ?: return false
      var sampleId = sampleIds[profile] ?: 0
      if (sampleId == 0) {
        val resId = resourceProvider(profile)
        if (resId == 0) return false
        sampleId = runCatching { pool.load(appContext, resId, 1) }.getOrDefault(0)
        if (sampleId == 0) return false
        sampleIds[profile] = sampleId
      }
      if (sampleId !in loadedSampleIds) {
        // SoundPool is still decoding; skip instead of blocking the UI or throwing.
        return false
      }
      if (lastStreamId != 0) {
        runCatching { pool.stop(lastStreamId) }
        lastStreamId = 0
      }
      val streamId =
        runCatching { pool.play(sampleId, 0.85f, 0.85f, 1, 0, 1.0f) }.getOrDefault(0)
      lastStreamId = streamId
      return streamId != 0
    }
  }

  override fun playSystemMandatory(): Boolean {
    synchronized(lock) {
      if (released) return false
      val actionSound =
        mediaActionSound
          ?: runCatching {
              MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }
            }
            .getOrNull()
            ?.also { mediaActionSound = it }
          ?: return false
      return runCatching {
          actionSound.play(MediaActionSound.SHUTTER_CLICK)
          true
        }
        .getOrDefault(false)
    }
  }

  override fun stopAll() {
    synchronized(lock) {
      if (lastStreamId != 0) {
        runCatching { soundPool?.stop(lastStreamId) }
        lastStreamId = 0
      }
    }
  }

  override fun release() {
    synchronized(lock) {
      if (released) return
      released = true
      if (lastStreamId != 0) {
        runCatching { soundPool?.stop(lastStreamId) }
        lastStreamId = 0
      }
      runCatching { soundPool?.release() }
      soundPool = null
      runCatching { mediaActionSound?.release() }
      mediaActionSound = null
      sampleIds.clear()
      loadedSampleIds.clear()
    }
  }

  companion object {
    fun defaultRawResourceFor(profile: ShutterSoundProfile): Int =
      when (profile) {
        ShutterSoundProfile.JUNE -> R.raw.shutter_june
        ShutterSoundProfile.MABEL -> R.raw.shutter_mabel
        ShutterSoundProfile.FRANKIE -> R.raw.shutter_frankie
        ShutterSoundProfile.MONO -> R.raw.shutter_mono
      }
  }
}

/**
 * Coordinates shutter audio playback with user preference, device ringer mode,
 * OS-enforced shutter sound rules, rapid-press cooldown, and safe cleanup.
 */
class SheerShutterSoundPlayer internal constructor(
  private val backend: ShutterSoundBackend,
  private val policy: DeviceShutterPolicy,
  private val minIntervalMs: Long = 120L,
  private val clockMs: () -> Long = System::currentTimeMillis,
) {

  constructor(context: Context) : this(
    backend = AndroidSoundPoolBackend(context.applicationContext),
    policy = AndroidDeviceShutterPolicy(context.applicationContext),
  )

  private val lock = Any()
  private var lastCustomPlayAtMs: Long = Long.MIN_VALUE
  private var released: Boolean = false

  val isSystemShutterSoundMandatory: Boolean
    get() = policy.isSystemShutterSoundMandatory

  fun preload() {
    synchronized(lock) {
      if (released) return
    }
    if (!policy.isSystemShutterSoundMandatory) {
      runCatching { backend.preload(ShutterSoundProfile.entries) }
    }
  }

  fun playCaptureShutter(
    presetId: String,
    userSoundEnabled: Boolean,
  ): ShutterSoundResult {
    synchronized(lock) {
      if (released) return ShutterSoundResult.SKIPPED_ERROR

      // Mandatory OS/region shutter sound always takes precedence and is never throttled by custom cooldown.
      if (policy.isSystemShutterSoundMandatory) {
        backend.stopAll()
        val played = runCatching { backend.playSystemMandatory() }.getOrDefault(false)
        return if (played) {
          ShutterSoundResult.PLAYED_SYSTEM_MANDATORY
        } else {
          ShutterSoundResult.SKIPPED_ERROR
        }
      }

      if (!userSoundEnabled) {
        return ShutterSoundResult.SKIPPED_DISABLED
      }

      if (!policy.isRingerNormal) {
        return ShutterSoundResult.SKIPPED_SILENT
      }

      val now = clockMs()
      if (lastCustomPlayAtMs != Long.MIN_VALUE && now - lastCustomPlayAtMs < minIntervalMs) {
        return ShutterSoundResult.SKIPPED_COOLDOWN
      }

      val profile = ShutterSoundProfile.forPresetId(presetId)
      backend.stopAll()
      val played = runCatching { backend.playCustom(profile) }.getOrDefault(false)
      if (!played) {
        return ShutterSoundResult.SKIPPED_MISSING_RESOURCE
      }
      lastCustomPlayAtMs = now
      return ShutterSoundResult.PLAYED_CUSTOM
    }
  }

  fun release() {
    synchronized(lock) {
      if (released) return
      released = true
    }
    runCatching { backend.release() }
  }
}
