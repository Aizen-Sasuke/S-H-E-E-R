package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CameraPreset
import com.example.model.SheerPresets
import com.example.ui.components.SheerMonogramIcon
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

@Composable
fun CameraCollectionScreen(
  selectedPresetId: String,
  onSelectPreset: (CameraPreset) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  SheerTheme(ivorySurface = false) {
    Scaffold(
      modifier = modifier.fillMaxSize().testTag("camera_collection_screen"),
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
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = onNavigateBack,
              modifier = Modifier.testTag("collection_back_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.cd_back),
                tint = SheerTheme.palette.onSurface,
              )
            }
            Spacer(modifier = Modifier.width(SheerTheme.spacing.dp4))
            Text(
              text = stringResource(R.string.collection_title),
              style = SheerTheme.typography.headline,
              color = SheerTheme.palette.onSurface,
            )
          }

          SheerMonogramIcon(
            size = 36.dp,
            modifier = Modifier.padding(end = SheerTheme.spacing.dp12),
          )
        }
      },
    ) { innerPadding ->
      LazyColumn(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .testTag("collection_preset_list"),
        contentPadding =
          PaddingValues(
            horizontal = SheerTheme.spacing.screenHorizontal,
            vertical = SheerTheme.spacing.dp16,
          ),
        verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp12),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        item {
          Text(
            text = stringResource(R.string.collection_subtitle),
            style = SheerTheme.typography.body,
            color = SheerTheme.palette.onSurfaceSecondary,
            modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
          )
          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))
        }

        items(SheerPresets.all, key = { it.id }) { preset ->
          val isSelected = preset.id == selectedPresetId
          PresetEditorialCard(
            preset = preset,
            selected = isSelected,
            onClick = { onSelectPreset(preset) },
            modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun PresetEditorialCard(
  preset: CameraPreset,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    shape = SheerTheme.radius.mediumShape,
    color =
      if (selected) SheerColors.PrimaryGraphite else SheerColors.PrimaryGraphite.copy(alpha = 0.72f),
    border =
      BorderStroke(
        width = 1.dp,
        color = if (selected) SheerColors.Champagne else SheerColors.Slate,
      ),
    modifier = modifier.testTag("collection_preset_card_${preset.id}"),
  ) {
    Column(modifier = Modifier.padding(SheerTheme.spacing.dp16)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val badgeCode =
          if (preset.code.equals(preset.name, ignoreCase = true)) preset.toneLabel.uppercase()
          else preset.code
        Text(
          text = badgeCode,
          style = SheerTheme.typography.metadata,
          color = if (selected) SheerColors.Champagne else SheerColors.MutedGrey,
        )
        if (selected) {
          Surface(
            shape = SheerTheme.radius.smallShape,
            color = SheerColors.Champagne.copy(alpha = 0.18f),
          ) {
            Text(
              text = stringResource(R.string.collection_active_badge),
              style = SheerTheme.typography.metadata,
              color = SheerColors.Champagne,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))

      Text(
        text = preset.name,
        style = SheerTheme.typography.title,
        color = SheerColors.WarmIvory,
      )
      Text(
        text = preset.subtitle,
        style = SheerTheme.typography.label,
        color = SheerColors.Champagne,
      )

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))

      Text(
        text = preset.filmNote,
        style = SheerTheme.typography.body,
        color = SheerColors.IvoryShade,
      )

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp12))

      Row(horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8)) {
        PresetSpecPill(text = preset.recommendedAspect.label)
        PresetSpecPill(text = preset.toneLabel)
        PresetSpecPill(text = "Grain: ${preset.grainLabel}")
      }
    }
  }
}

@Composable
private fun PresetSpecPill(text: String) {
  Surface(
    shape = SheerTheme.radius.smallShape,
    color = SheerColors.DeepGraphite,
    border = BorderStroke(0.5.dp, SheerColors.Slate),
  ) {
    Text(
      text = text,
      style = SheerTheme.typography.metadata,
      color = SheerColors.MutedGrey,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}
