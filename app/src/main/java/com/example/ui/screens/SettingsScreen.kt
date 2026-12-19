package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AspectRatioOption
import com.example.model.SheerSettings
import com.example.ui.components.SheerBottomSheet
import com.example.ui.components.SheerMonogramIcon
import com.example.ui.components.SheerSettingsRow
import com.example.ui.components.SheerWordmark
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

@Composable
fun SettingsScreen(
  settings: SheerSettings,
  onUpdateShowGrid: (Boolean) -> Unit,
  onUpdateTactileHaptics: (Boolean) -> Unit,
  onUpdateShutterBlink: (Boolean) -> Unit,
  onUpdateDefaultAspectRatio: (AspectRatioOption) -> Unit,
  onUpdateIvoryGallerySurface: (Boolean) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  onUpdateShutterSound: (Boolean) -> Unit = {},
  isSystemShutterSoundMandatory: Boolean = false,
) {
  var showAspectSheet by remember { mutableStateOf(false) }

  SheerTheme(ivorySurface = false) {
    Scaffold(
      modifier = modifier.fillMaxSize().testTag("settings_screen"),
      containerColor = SheerTheme.palette.background,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(
                horizontal = SheerTheme.spacing.dp8,
                vertical = SheerTheme.spacing.dp12,
              ),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = onNavigateBack,
            modifier = Modifier.testTag("settings_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
              contentDescription = stringResource(R.string.cd_back),
              tint = SheerTheme.palette.onSurface,
            )
          }
          Spacer(modifier = Modifier.width(SheerTheme.spacing.dp4))
          Text(
            text = stringResource(R.string.settings_title),
            style = SheerTheme.typography.headline,
            color = SheerTheme.palette.onSurface,
          )
        }
      },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SheerTheme.spacing.screenHorizontal)
            .padding(bottom = SheerTheme.spacing.dp32),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Column(modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp)) {
          SettingsSectionLabel(stringResource(R.string.settings_section_viewfinder))
          SheerSettingsRow(
            title = stringResource(R.string.settings_grid_title),
            subtitle = stringResource(R.string.settings_grid_subtitle),
            icon = Icons.Outlined.GridOn,
            checked = settings.showGrid,
            onCheckedChange = onUpdateShowGrid,
            testTag = "settings_grid_row",
          )
          SheerSettingsRow(
            title = stringResource(R.string.settings_aspect_title),
            subtitle = stringResource(R.string.settings_aspect_subtitle),
            icon = Icons.Outlined.AspectRatio,
            trailingValue = settings.defaultAspectRatio.label,
            onClick = { showAspectSheet = true },
            showDivider = false,
            testTag = "settings_aspect_row",
          )

          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp24))

          SettingsSectionLabel(stringResource(R.string.settings_section_capture))
          SheerSettingsRow(
            title = stringResource(R.string.settings_haptics_title),
            subtitle = stringResource(R.string.settings_haptics_subtitle),
            icon = Icons.Outlined.Vibration,
            checked = settings.tactileHaptics,
            onCheckedChange = onUpdateTactileHaptics,
            testTag = "settings_haptics_row",
          )
          val soundEnabled = if (isSystemShutterSoundMandatory) true else settings.shutterSound
          val soundSubtitle =
            stringResource(
              if (isSystemShutterSoundMandatory) R.string.settings_shutter_sound_mandatory_subtitle
              else R.string.settings_shutter_sound_subtitle,
            )
          SheerSettingsRow(
            title = stringResource(R.string.settings_shutter_sound_title),
            subtitle = soundSubtitle,
            icon =
              if (soundEnabled) Icons.AutoMirrored.Outlined.VolumeUp
              else Icons.AutoMirrored.Outlined.VolumeOff,
            checked = soundEnabled,
            enabled = !isSystemShutterSoundMandatory,
            onCheckedChange = onUpdateShutterSound,
            testTag = "settings_shutter_sound_row",
          )
          SheerSettingsRow(
            title = stringResource(R.string.settings_shutter_flash_title),
            subtitle = stringResource(R.string.settings_shutter_flash_subtitle),
            icon = Icons.Outlined.FlashOn,
            checked = settings.shutterBlink,
            onCheckedChange = onUpdateShutterBlink,
            showDivider = false,
            testTag = "settings_blink_row",
          )

          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp24))

          SettingsSectionLabel(stringResource(R.string.settings_section_gallery))
          SheerSettingsRow(
            title = stringResource(R.string.settings_ivory_gallery_title),
            subtitle = stringResource(R.string.settings_ivory_gallery_subtitle),
            icon = Icons.Outlined.PhotoLibrary,
            checked = settings.ivoryGallerySurface,
            onCheckedChange = onUpdateIvoryGallerySurface,
            showDivider = false,
            testTag = "settings_ivory_row",
          )

          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp24))

          SettingsSectionLabel(stringResource(R.string.settings_section_about))
          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))
          Surface(
            shape = SheerTheme.radius.mediumShape,
            color = SheerColors.PrimaryGraphite,
            border = BorderStroke(1.dp, SheerColors.Slate),
            modifier = Modifier.fillMaxWidth().testTag("settings_about_card"),
          ) {
            Row(
              modifier = Modifier.padding(SheerTheme.spacing.dp16),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              SheerMonogramIcon(size = 48.dp)
              Spacer(modifier = Modifier.width(SheerTheme.spacing.dp16))
              Column {
                SheerWordmark(showTagline = true)
                Spacer(modifier = Modifier.height(SheerTheme.spacing.dp4))
                Text(
                  text = stringResource(R.string.settings_about_version),
                  style = SheerTheme.typography.metadata,
                  color = SheerColors.Champagne,
                )
              }
            }
          }
        }
      }
    }

    if (showAspectSheet) {
      SheerBottomSheet(
        title = stringResource(R.string.settings_aspect_title),
        onDismissRequest = { showAspectSheet = false },
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8)) {
          AspectRatioOption.entries.forEach { option ->
            val selected = option == settings.defaultAspectRatio
            Surface(
              onClick = {
                onUpdateDefaultAspectRatio(option)
                showAspectSheet = false
              },
              shape = SheerTheme.radius.smallShape,
              color =
                if (selected) SheerColors.Champagne.copy(alpha = 0.16f)
                else SheerColors.DeepGraphite,
              border =
                BorderStroke(
                  1.dp,
                  if (selected) SheerColors.Champagne else SheerColors.Slate,
                ),
              modifier =
                Modifier
                  .fillMaxWidth()
                  .minimumInteractiveComponentSize()
                  .testTag("sheet_aspect_${option.name.lowercase()}"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = option.label,
                  style = SheerTheme.typography.body,
                  color = if (selected) SheerColors.Champagne else SheerColors.WarmIvory,
                )
                if (selected) {
                  Text(
                    text = stringResource(R.string.collection_active_badge),
                    style = SheerTheme.typography.metadata,
                    color = SheerColors.Champagne,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SettingsSectionLabel(text: String) {
  Text(
    text = text.uppercase(),
    style = SheerTheme.typography.metadata,
    color = SheerColors.Champagne,
    modifier = Modifier.padding(bottom = SheerTheme.spacing.dp8),
  )
}
