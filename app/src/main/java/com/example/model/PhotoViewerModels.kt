package com.example.model

import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

enum class PhotoComparisonVersion {
  SHEER,
  ORIGINAL,
}

data class PhotoCaptureInfo(
  val photoId: Long,
  val profileName: String? = null,
  val dateTakenSeconds: Long? = null,
  val width: Int = 0,
  val height: Int = 0,
  val aspectRatioLabel: String? = null,
  val sizeBytes: Long = 0L,
  val hasOriginalBackup: Boolean = false,
  val originalBackupUri: Uri? = null,
)

data class PhotoViewerUiState(
  val photoId: Long? = null,
  val isLoadingInfo: Boolean = false,
  val captureInfo: PhotoCaptureInfo? = null,
  val selectedVersion: PhotoComparisonVersion = PhotoComparisonVersion.SHEER,
  val originalLoadFailed: Boolean = false,
)

object SheerPhotoMetadataFormatter {

  private val STANDARD_RATIOS: List<Pair<Float, String>> =
    listOf(
      1f to "1:1",
      (4f / 3f) to "4:3",
      (3f / 4f) to "3:4",
      (16f / 9f) to "16:9",
      (9f / 16f) to "9:16",
      (3f / 2f) to "3:2",
      (2f / 3f) to "2:3",
      (5f / 4f) to "5:4",
      (4f / 5f) to "4:5",
    )

  private val PROFILE_DESCRIPTION_TOKEN_REGEX =
    Regex(
      "\\b(SH-?0[1-3]|SH0[1-3]|NOKIA|JUNE|MABEL|FRANKIE|MONO\\s*400|PICO-?04|PKT-?C|POCKET\\s*C|STR-?28|STREET\\s*28|QCK-?400|QUICK\\s*400|AMB-?30|AMBER\\s*30|MDY-?X|MOODY\\s*X|SQ-?600|SQUARE\\s*600|TOY-?120)\\b",
      RegexOption.IGNORE_CASE,
    )

  fun resolveProfileDisplayName(
    profileCode: String?,
    imageDescription: String? = null,
  ): String? {
    val fromCode = resolveKnownProfileOrKeep(profileCode)
    if (fromCode != null) return fromCode

    val desc = imageDescription?.trim().orEmpty()
    if (desc.isEmpty()) return null

    val match = PROFILE_DESCRIPTION_TOKEN_REGEX.find(desc)?.value
    if (match != null) {
      return resolveKnownProfileOrKeep(match)
    }

    return null
  }

  private fun resolveKnownProfileOrKeep(raw: String?): String? {
    val cleaned = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val key = cleaned.lowercase(Locale.US).replace("-", "").replace("_", "").replace(" ", "")
    return when (key) {
      "nokia" -> SheerPresets.findById("nokia").name
      "june", "sh01" -> SheerPresets.findById("june").name
      "mabel" -> SheerPresets.findById("mabel").name
      "frankie", "sh03" -> SheerPresets.findById("frankie").name
      "sh02", "mono400" -> SheerPresets.findById("sh_02").name
      "pico04" -> SheerPresets.findById("pico_04").name
      "pktc", "pocketc" -> SheerPresets.findById("pocket_c").name
      "str28", "street28" -> SheerPresets.findById("street_28").name
      "qck400", "quick400" -> SheerPresets.findById("quick_400").name
      "amb30", "amber30" -> SheerPresets.findById("amber_30").name
      "mdyx", "moodyx" -> SheerPresets.findById("moody_x").name
      "sq600", "square600" -> SheerPresets.findById("square_600").name
      "toy120" -> SheerPresets.findById("toy_120").name
      else -> cleaned
    }
  }

  fun formatAspectRatio(width: Int, height: Int, locale: Locale = Locale.US): String? {
    if (width <= 0 || height <= 0) return null
    val ratio = width.toFloat() / height.toFloat()
    val standardMatch =
      STANDARD_RATIOS.firstOrNull { (target, _) ->
        abs(ratio - target) / target <= 0.025f
      }
    if (standardMatch != null) return standardMatch.second

    val divisor = gcd(width, height)
    val rw = width / divisor
    val rh = height / divisor
    if (rw <= 20 && rh <= 20) return "$rw:$rh"

    return if (ratio >= 1f) {
      String.format(locale, "%.2f:1", ratio)
    } else {
      String.format(locale, "1:%.2f", 1f / ratio)
    }
  }

  fun formatDateTime(
    epochSeconds: Long?,
    timeZone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
  ): String? {
    if (epochSeconds == null || epochSeconds <= 0L) return null
    return SimpleDateFormat("MMM d, yyyy • HH:mm", locale)
      .apply { this.timeZone = timeZone }
      .format(Date(epochSeconds * 1000L))
  }

  fun formatFileSize(sizeBytes: Long, locale: Locale = Locale.US): String? {
    if (sizeBytes <= 0L) return null
    return if (sizeBytes >= 1024L * 1024L) {
      String.format(locale, "%.1f MB", sizeBytes / (1024f * 1024f))
    } else {
      "${(sizeBytes / 1024L).coerceAtLeast(1L)} KB"
    }
  }

  fun parseExifDateTimeSeconds(
    rawDateTime: String?,
    timeZone: TimeZone = TimeZone.getDefault(),
  ): Long? {
    val value = rawDateTime?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching {
        val parsed =
          SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
            .apply {
              this.timeZone = timeZone
              isLenient = false
            }
            .parse(value)
        parsed?.time?.div(1000L)?.takeIf { it > 0L }
      }
      .getOrNull()
  }

  private fun gcd(a: Int, b: Int): Int {
    var x = a
    var y = b
    while (y != 0) {
      val t = x % y
      x = y
      y = t
    }
    return x.coerceAtLeast(1)
  }
}
