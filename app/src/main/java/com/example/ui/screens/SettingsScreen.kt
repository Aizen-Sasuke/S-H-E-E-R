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
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.WbIncandescent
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
import com.example.model.AntiFlickerMode
import com.example.model.AspectRatioOption
import com.example.model.CaptureResolutionPreset
import com.example.model.CompositionGridMode
import com.example.model.GoldenSpiralOrientation
import com.example.model.PhotoSavingMode
import com.example.model.SheerResolutionResolver
import com.example.model.SheerSettings
import com.example.model.SupportedResolution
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
  onUpdateCompositionGrid: (CompositionGridMode) -> Unit = { mode -> onUpdateShowGrid(mode.isVisible) },
  onUpdateGoldenSpiralOrientation: (GoldenSpiralOrientation) -> Unit = {},
  onUpdatePreferredCaptureResolution: (String) -> Unit = {},
  supportedResolutions: List<SupportedResolution> = emptyList(),
  activeAspectRatio: AspectRatioOption = settings.defaultAspectRatio,
  onUpdateAntiFlickerMode: (AntiFlickerMode) -> Unit = {},
  onUpdatePhotoSavingMode: (PhotoSavingMode) -> Unit = {},
) {
  var showAspectSheet by remember { mutableStateOf(false) }
  var showGridSheet by remember { mutableStateOf(false) }
  var showSpiralSheet by remember { mutableStateOf(false) }
  var showResolutionSheet by remember { mutableStateOf(false) }
  var showAntiFlickerSheet by remember { mutableStateOf(false) }
  var showPhotoSavingSheet by remember { mutableStateOf(false) }

  val evaluatedPresets =
    remember(supportedResolutions, activeAspectRatio) {
      SheerResolutionResolver.evaluatePresets(supportedResolutions, activeAspectRatio)
    }
  val currentResolutionLabel =
    remember(settings.preferredCaptureResolution, supportedResolutions, activeAspectRatio) {
      val resolved =
        SheerResolutionResolver.resolvePreference(
          preferredKey = settings.preferredCaptureResolution,
          supportedSizes = supportedResolutions,
          targetAspectRatio = activeAspectRatio,
        )
      when {
        resolved.selected != null -> resolved.selected.displayLabel()
        else ->
          CaptureResolutionPreset.fromKey(settings.preferredCaptureResolution)?.label
            ?: CaptureResolutionPreset.AUTO.shortLabel
      }
    }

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
            subtitle = stringResource(R.string.settings_grid_selector_subtitle),
            icon = Icons.Outlined.GridOn,
            trailingValue = settings.compositionGrid.label,
            onClick = { showGridSheet = true },
            testTag = "settings_grid_row",
          )
          if (settings.compositionGrid == CompositionGridMode.GOLDEN_SPIRAL) {
            SheerSettingsRow(
              title = stringResource(R.string.settings_grid_spiral_orientation),
              subtitle = settings.goldenSpiralOrientation.label,
              icon = Icons.AutoMirrored.Outlined.RotateRight,
              trailingValue = settings.goldenSpiralOrientation.label,
              onClick = { showSpiralSheet = true },
              testTag = "settings_spiral_orientation_row",
            )
          }
          SheerSettingsRow(
            title = stringResource(R.string.settings_aspect_title),
            subtitle = stringResource(R.string.settings_aspect_subtitle),
            icon = Icons.Outlined.AspectRatio,
            trailingValue = settings.defaultAspectRatio.label,
            onClick = { showAspectSheet = true },
            testTag = "settings_aspect_row",
          )
          SheerSettingsRow(
            title = stringResource(R.string.settings_resolution_title),
            subtitle = stringResource(R.string.settings_resolution_subtitle),
            icon = Icons.Outlined.HighQuality,
            trailingValue = currentResolutionLabel,
            onClick = { showResolutionSheet = true },
            showDivider = false,
            testTag = "settings_resolution_row",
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
            testTag = "settings_blink_row",
          )
          SheerSettingsRow(
            title = stringResource(R.string.settings_antiflicker_title),
            subtitle = stringResource(R.string.settings_antiflicker_subtitle),
            icon = Icons.Outlined.WbIncandescent,
            trailingValue = settings.antiFlickerMode.label,
            onClick = { showAntiFlickerSheet = true },
            testTag = "settings_antiflicker_row",
          )
          SheerSettingsRow(
            title = stringResource(R.string.settings_photo_saving_title),
            subtitle = stringResource(R.string.settings_photo_saving_subtitle),
            icon = Icons.Outlined.Save,
            trailingValue =
              stringResource(
                if (settings.photoSavingMode == PhotoSavingMode.SAVE_BOTH) R.string.saving_mode_both_title
                else R.string.saving_mode_filtered_title,
              ),
            onClick = { showPhotoSavingSheet = true },
            showDivider = false,
            testTag = "settings_photo_saving_row",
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
            SheetOptionCard(
              title = option.label,
              selected = option == settings.defaultAspectRatio,
              testTag = "sheet_aspect_${option.name.lowercase()}",
              onClick = {
                onUpdateDefaultAspectRatio(option)
                showAspectSheet = false
              },
            )
          }
        }
      }
    }

    if (showGridSheet) {
      SheerBottomSheet(
        title = stringResource(R.string.settings_grid_title),
        onDismissRequest = { showGridSheet = false },
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8)) {
          CompositionGridMode.entries.forEach { mode ->
            SheetOptionCard(
              title = mode.label,
              subtitle = mode.description,
              selected = mode == settings.compositionGrid,
              testTag = "sheet_grid_${mode.key}",
              onClick = {
                onUpdateCompositionGrid(mode)
                showGridSheet = false
              },
            )
          }
        }
      }
    }

    if (showSpiralSheet) {
      SheerBottomSheet(
        title = stringResource(R.string.settings_grid_spiral_orientation),
        onDismissRequest = { showSpiralSheet = false },
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8)) {
          GoldenSpiralOrientation.entries.forEach { orientation ->
            SheetOptionCard(
              title = orientation.label,
              selected = orientation == settings.goldenSpiralOrientation,
              testTag = "sheet_spiral_${orientation.key}",
              onClick = {
                onUpdateGoldenSpiralOrientation(orientation)
                showSpiralSheet = false
              },
            )
          }
        }
      }
    }

    if (showResolutionSheet) {
      SheerBottomSheet(
        title = stringResource(R.string.settings_resolution_title),
        onDismissRequest = { showResolutionSheet = false },
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8)) {
          Text(
            text = stringResource(R.string.settings_resolution_unavailable_hint),
            style = SheerTheme.typography.metadata,
            color = SheerColors.MutedGrey,
          )
          if (supportedResolutions.isEmpty()) {
            Text(
              text = stringResource(R.string.resolution_no_sizes_yet),
              style = SheerTheme.typography.body,
              color = SheerColors.IvoryShade,
              modifier = Modifier.padding(vertical = SheerTheme.spacing.dp8),
            )
          }
          evaluatedPresets.forEach { option ->
            val enabled = option.isSupported
            val subtitle =
              when {
                option.matchedResolution != null -> option.matchedResolution.displayLabel()
                option.unavailableReason != null -> option.unavailableReason
                else -> null
              }
            SheetOptionCard(
              title = option.preset.label,
              subtitle = subtitle,
              selected = settings.preferredCaptureResolution == option.preset.key,
              enabled = enabled,
              testTag = "sheet_res_${option.preset.key}",
              onClick = {
                onUpdatePreferredCaptureResolution(option.preset.key)
                showResolutionSheet = false
              },
            )
          }
        }
      }
    }

    if (showAntiFlickerSheet) {
      SheerBottomSheet(
        title = stringResource(R.string.settings_antiflicker_title),
        onDismissRequest = { showAntiFlickerSheet = false },
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8)) {
          AntiFlickerMode.entries.forEach { mode ->
            SheetOptionCard(
              title = mode.label,
              subtitle = mode.description,
              selected = mode == settings.antiFlickerMode,
              testTag = "sheet_antiflicker_${mode.key}",
              onClick = {
                onUpdateAntiFlickerMode(mode)
                showAntiFlickerSheet = false
              },
            )
          }
        }
      }
    }

    if (showPhotoSavingSheet) {
      SheerBottomSheet(
        title = stringResource(R.string.settings_photo_saving_title),
        onDismissRequest = { showPhotoSavingSheet = false },
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8)) {
          Text(
            text = stringResource(R.string.settings_photo_saving_sheet_note),
            style = SheerTheme.typography.metadata,
            color = SheerColors.MutedGrey,
          )
          PhotoSavingMode.entries.forEach { mode ->
            val titleRes =
              if (mode == PhotoSavingMode.SAVE_BOTH) R.string.saving_mode_both_title
              else R.string.saving_mode_filtered_title
            val descRes =
              if (mode == PhotoSavingMode.SAVE_BOTH) R.string.saving_mode_both_desc
              else R.string.saving_mode_filtered_desc
            SheetOptionCard(
              title = stringResource(titleRes),
              subtitle = stringResource(descRes),
              selected = mode == settings.photoSavingMode,
              testTag = "sheet_saving_${mode.key}",
              onClick = {
                onUpdatePhotoSavingMode(mode)
                showPhotoSavingSheet = false
              },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SheetOptionCard(
  title: String,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
  subtitle: String? = null,
  enabled: Boolean = true,
) {
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = SheerTheme.radius.smallShape,
    color =
      when {
        !enabled -> SheerColors.DeepGraphite.copy(alpha = 0.55f)
        selected -> SheerColors.Champagne.copy(alpha = 0.16f)
        else -> SheerColors.DeepGraphite
      },
    border =
      BorderStroke(
        1.dp,
        when {
          !enabled -> SheerColors.Slate.copy(alpha = 0.45f)
          selected -> SheerColors.Champagne
          else -> SheerColors.Slate
        },
      ),
    modifier =
      Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .testTag(testTag),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = SheerTheme.typography.body,
          color =
            when {
              !enabled -> SheerColors.MutedGrey.copy(alpha = 0.6f)
              selected -> SheerColors.Champagne
              else -> SheerColors.WarmIvory
            },
        )
        if (subtitle != null) {
          Text(
            text = subtitle,
            style = SheerTheme.typography.metadata,
            color = if (enabled) SheerColors.MutedGrey else SheerColors.MutedGrey.copy(alpha = 0.55f),
          )
        }
      }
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

@Composable
private fun SettingsSectionLabel(text: String) {
  Text(
    text = text.uppercase(),
    style = SheerTheme.typography.metadata,
    color = SheerColors.Champagne,
    modifier = Modifier.padding(bottom = SheerTheme.spacing.dp8),
  )
}
