package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ManualCameraCapabilities
import com.example.model.ManualCameraSettings
import com.example.model.ManualExposureMath
import com.example.model.WhiteBalancePreset
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

/**
 * Hardware-backed Camera2 sensor controls panel (White Balance, ISO, Shutter Speed).
 * Visually separated from virtual camera profiles so users never confuse real sensor overrides
 * with film/LUT looks. Unsupported capabilities are disabled or hidden honestly.
 */
@Composable
fun ManualSensorControlsPanel(
  capabilities: ManualCameraCapabilities,
  settings: ManualCameraSettings,
  enabled: Boolean,
  onSelectWhiteBalance: (WhiteBalancePreset) -> Unit,
  onSelectIso: (Int?) -> Unit,
  onSelectShutterSpeed: (Long?) -> Unit,
  onResetManualSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isoStops =
    remember(capabilities.isoRange) {
      if (capabilities.supportsManualIso) ManualExposureMath.isoStops(capabilities.isoRange)
      else emptyList()
    }
  val shutterStops =
    remember(capabilities.exposureTimeRangeNs) {
      if (capabilities.supportsManualShutter) {
        ManualExposureMath.shutterStopsNs(capabilities.exposureTimeRangeNs)
      } else {
        emptyList()
      }
    }

  Column(
    modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("manual_sensor_panel"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.Tune,
          contentDescription = null,
          tint = SheerColors.Champagne,
          modifier = Modifier.size(14.dp),
        )
        Column {
          Text(
            text = stringResource(R.string.manual_sensor_section),
            style = SheerTheme.typography.metadata,
            color = SheerColors.WarmIvory,
          )
          Text(
            text = stringResource(R.string.manual_sensor_note),
            style = SheerTheme.typography.metadata,
            color = SheerColors.MutedGrey,
          )
        }
      }
      if (settings.isAnyManualActive) {
        Surface(
          onClick = onResetManualSettings,
          enabled = enabled,
          shape = SheerTheme.radius.smallShape,
          color = SheerColors.Slate.copy(alpha = 0.6f),
          modifier = Modifier.minimumInteractiveComponentSize().testTag("manual_reset_button"),
        ) {
          Text(
            text = stringResource(R.string.manual_reset),
            style = SheerTheme.typography.metadata,
            color = SheerColors.WarmIvory,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
          )
        }
      }
    }

    HorizontalDivider(thickness = 0.5.dp, color = SheerColors.Slate.copy(alpha = 0.5f))

    // White balance presets strictly filtered by CONTROL_AWB_AVAILABLE_MODES
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        text = stringResource(R.string.manual_wb_label),
        style = SheerTheme.typography.metadata,
        color = SheerColors.MutedGrey,
        modifier = Modifier.width(56.dp),
      )
      if (capabilities.supportsManualWhiteBalance) {
        Row(
          modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          capabilities.supportedWhiteBalancePresets.forEach { preset ->
            ManualOptionPill(
              text = preset.label,
              selected = settings.whiteBalance == preset,
              enabled = enabled,
              onClick = { onSelectWhiteBalance(preset) },
              testTag = "manual_wb_${preset.key}",
            )
          }
        }
      } else {
        Text(
          text = stringResource(R.string.manual_wb_unsupported),
          style = SheerTheme.typography.metadata,
          color = SheerColors.MutedGrey.copy(alpha = 0.7f),
          modifier = Modifier.testTag("manual_wb_unsupported_notice"),
        )
      }
    }

    // Manual ISO & Shutter gated strictly behind CONTROL_AE_MODE_OFF + MANUAL_SENSOR capability
    if (capabilities.supportsAnyManualExposure) {
      if (capabilities.supportsManualIso) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = stringResource(R.string.manual_iso_label),
            style = SheerTheme.typography.metadata,
            color = SheerColors.MutedGrey,
            modifier = Modifier.width(56.dp),
          )
          Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            ManualOptionPill(
              text = stringResource(R.string.manual_auto),
              selected = settings.iso == null,
              enabled = enabled,
              onClick = { onSelectIso(null) },
              testTag = "manual_iso_auto",
            )
            isoStops.forEach { iso ->
              ManualOptionPill(
                text = iso.toString(),
                selected = settings.iso == iso,
                enabled = enabled,
                onClick = { onSelectIso(iso) },
                testTag = "manual_iso_$iso",
              )
            }
          }
        }
      }

      if (capabilities.supportsManualShutter) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = stringResource(R.string.manual_shutter_label),
            style = SheerTheme.typography.metadata,
            color = SheerColors.MutedGrey,
            modifier = Modifier.width(56.dp),
          )
          Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            ManualOptionPill(
              text = stringResource(R.string.manual_auto),
              selected = settings.shutterSpeedNs == null,
              enabled = enabled,
              onClick = { onSelectShutterSpeed(null) },
              testTag = "manual_shutter_auto",
            )
            shutterStops.forEach { ns ->
              val label = ManualExposureMath.formatShutterSpeed(ns)
              ManualOptionPill(
                text = label,
                selected = settings.shutterSpeedNs == ns,
                enabled = enabled,
                onClick = { onSelectShutterSpeed(ns) },
                testTag = "manual_shutter_${label.replace('/', '_')}",
              )
            }
          }
        }
      }
    } else {
      Text(
        text = stringResource(R.string.manual_ae_unsupported),
        style = SheerTheme.typography.metadata,
        color = SheerColors.MutedGrey.copy(alpha = 0.7f),
        modifier = Modifier.padding(top = 2.dp).testTag("manual_ae_unsupported_notice"),
      )
    }
  }
}

@Composable
private fun ManualOptionPill(
  text: String,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  testTag: String,
) {
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = SheerTheme.radius.smallShape,
    color =
      when {
        !enabled -> SheerColors.Slate.copy(alpha = 0.35f)
        selected -> SheerColors.Champagne
        else -> Color.Transparent
      },
    border =
      BorderStroke(
        width = 0.75.dp,
        color =
          when {
            !enabled -> SheerColors.Slate.copy(alpha = 0.45f)
            selected -> SheerColors.Champagne
            else -> SheerColors.Slate
          },
      ),
    modifier = Modifier.minimumInteractiveComponentSize().testTag(testTag),
  ) {
    Text(
      text = text,
      style = SheerTheme.typography.metadata,
      color =
        when {
          !enabled -> SheerColors.MutedGrey.copy(alpha = 0.5f)
          selected -> SheerColors.DeepGraphite
          else -> SheerColors.WarmIvory
        },
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
    )
  }
}
