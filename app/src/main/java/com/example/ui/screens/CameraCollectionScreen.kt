package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CameraCategory
import com.example.model.CameraPreset
import com.example.model.PlannedCameraEntry
import com.example.model.SheerCameraCatalog
import com.example.model.VirtualCamera
import com.example.ui.components.SheerMonogramIcon
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

@Composable
fun CameraCollectionScreen(
  selectedPresetId: String,
  onSelectPreset: (CameraPreset) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  favoriteCameraIds: Set<String> = emptySet(),
  onToggleFavoriteCamera: (String) -> Unit = {},
) {
  var activeCategory by rememberSaveable { mutableStateOf(CameraCategory.ALL) }
  var previewCameraId by rememberSaveable(selectedPresetId) { mutableStateOf(selectedPresetId) }
  var searchQuery by rememberSaveable { mutableStateOf("") }
  var showOriginalSample by rememberSaveable { mutableStateOf(false) }

  val filteredCameras =
    remember(activeCategory, favoriteCameraIds, searchQuery) {
      SheerCameraCatalog.camerasForCategory(activeCategory, favoriteCameraIds, searchQuery)
    }
  val filteredPlanned =
    remember(activeCategory, searchQuery) {
      SheerCameraCatalog.plannedForCategory(activeCategory, searchQuery)
    }

  val featuredCamera =
    remember(filteredCameras, previewCameraId, selectedPresetId) {
      filteredCameras.firstOrNull { it.id == previewCameraId }
        ?: filteredCameras.firstOrNull { it.id == selectedPresetId }
        ?: filteredCameras.firstOrNull()
    }

  val isSearching = searchQuery.isNotBlank()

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
            vertical = SheerTheme.spacing.dp8,
          ),
        verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp12),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        item(key = "subtitle") {
          Text(
            text =
              stringResource(
                R.string.collection_subtitle,
                SheerCameraCatalog.cameras.size,
                SheerCameraCatalog.plannedEntries.size,
              ),
            style = SheerTheme.typography.body,
            color = SheerTheme.palette.onSurfaceSecondary,
            modifier =
              Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .padding(horizontal = SheerTheme.spacing.screenHorizontal),
          )
        }

        item(key = "search") {
          CollectionSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            modifier =
              Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .padding(horizontal = SheerTheme.spacing.screenHorizontal),
          )
        }

        item(key = "categories") {
          CategoryFilterStrip(
            activeCategory = activeCategory,
            favoriteCameraIds = favoriteCameraIds,
            onSelectCategory = { next ->
              activeCategory = next
              showOriginalSample = false
            },
          )
        }

        if (featuredCamera != null) {
          item(key = "featured_${featuredCamera.id}") {
            FeaturedCameraHeroCard(
              camera = featuredCamera,
              isActiveInCamera = featuredCamera.presetId == selectedPresetId,
              isFavorite = featuredCamera.id in favoriteCameraIds,
              showOriginalSample = showOriginalSample,
              onToggleSampleOriginal = { showOriginalSample = !showOriginalSample },
              onToggleFavorite = { onToggleFavoriteCamera(featuredCamera.id) },
              onUseCamera = { onSelectPreset(featuredCamera.preset) },
              modifier =
                Modifier
                  .fillMaxWidth()
                  .widthIn(max = 640.dp)
                  .padding(horizontal = SheerTheme.spacing.screenHorizontal),
            )
          }

          item(key = "shelf_header") {
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .widthIn(max = 640.dp)
                  .padding(horizontal = SheerTheme.spacing.screenHorizontal),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "${activeCategory.title.uppercase()} · ${stringResource(R.string.collection_available_badge)}",
                style = SheerTheme.typography.metadata,
                color = SheerColors.Champagne,
              )
              Text(
                text = "${filteredCameras.size} active",
                style = SheerTheme.typography.metadata,
                color = SheerColors.MutedGrey,
              )
            }
          }

          items(filteredCameras, key = { it.id }) { camera ->
            CameraShelfCard(
              camera = camera,
              isActiveInCamera = camera.presetId == selectedPresetId,
              isFocused = camera.id == featuredCamera.id,
              isFavorite = camera.id in favoriteCameraIds,
              onInspect = {
                previewCameraId = camera.id
                showOriginalSample = false
              },
              onUseCamera = { onSelectPreset(camera.preset) },
              onToggleFavorite = { onToggleFavoriteCamera(camera.id) },
              modifier =
                Modifier
                  .fillMaxWidth()
                  .widthIn(max = 640.dp)
                  .padding(horizontal = SheerTheme.spacing.screenHorizontal),
            )
          }
        } else if (isSearching && filteredPlanned.isEmpty()) {
          item(key = "empty_search") {
            EmptyCollectionState(
              title = stringResource(R.string.collection_no_search_results_title),
              body = stringResource(R.string.collection_no_search_results_body),
              testTag = "collection_empty_search",
              modifier =
                Modifier
                  .fillMaxWidth()
                  .widthIn(max = 640.dp)
                  .padding(horizontal = SheerTheme.spacing.screenHorizontal),
            )
          }
        } else if (activeCategory == CameraCategory.FAVORITES) {
          item(key = "empty_favorites") {
            EmptyCollectionState(
              title = stringResource(R.string.collection_empty_favorites_title),
              body = stringResource(R.string.collection_empty_favorites_body),
              testTag = "collection_empty_favorites",
              modifier =
                Modifier
                  .fillMaxWidth()
                  .widthIn(max = 640.dp)
                  .padding(horizontal = SheerTheme.spacing.screenHorizontal),
            )
          }
        } else if (activeCategory.isFuture) {
          item(key = "future_category_notice") {
            EmptyCollectionState(
              title = stringResource(R.string.collection_future_category_title),
              body = stringResource(R.string.collection_future_category_body),
              testTag = "collection_future_category_state",
              modifier =
                Modifier
                  .fillMaxWidth()
                  .widthIn(max = 640.dp)
                  .padding(horizontal = SheerTheme.spacing.screenHorizontal),
            )
          }
        }

        if (filteredPlanned.isNotEmpty()) {
          item(key = "planned_header") {
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .widthIn(max = 640.dp)
                  .padding(horizontal = SheerTheme.spacing.screenHorizontal)
                  .testTag("collection_roadmap_section"),
              verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp4),
            ) {
              HorizontalDivider(thickness = 0.5.dp, color = SheerColors.Slate.copy(alpha = 0.65f))
              Spacer(modifier = Modifier.height(SheerTheme.spacing.dp4))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = stringResource(R.string.collection_planned_heading).uppercase(),
                  style = SheerTheme.typography.metadata,
                  color = SheerColors.MutedGrey,
                )
                Text(
                  text = "${filteredPlanned.size} planned",
                  style = SheerTheme.typography.metadata,
                  color = SheerColors.MutedGrey,
                )
              }
              Text(
                text = stringResource(R.string.collection_planned_disclaimer),
                style = SheerTheme.typography.metadata,
                color = SheerColors.MutedGrey.copy(alpha = 0.78f),
              )
            }
          }

          items(filteredPlanned, key = { it.id }) { entry ->
            PlannedCameraCard(
              entry = entry,
              modifier =
                Modifier
                  .fillMaxWidth()
                  .widthIn(max = 640.dp)
                  .padding(horizontal = SheerTheme.spacing.screenHorizontal),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CollectionSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  OutlinedTextField(
    value = query,
    onValueChange = onQueryChange,
    singleLine = true,
    textStyle = SheerTheme.typography.body,
    placeholder = {
      Text(
        text = stringResource(R.string.collection_search_placeholder),
        style = SheerTheme.typography.body,
        color = SheerColors.MutedGrey,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    },
    leadingIcon = {
      Icon(
        imageVector = Icons.Outlined.Search,
        contentDescription = null,
        tint = SheerColors.MutedGrey,
      )
    },
    trailingIcon = {
      if (query.isNotEmpty()) {
        IconButton(
          onClick = { onQueryChange("") },
          modifier = Modifier.testTag("collection_search_clear"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = stringResource(R.string.collection_search_clear),
            tint = SheerColors.IvoryShade,
          )
        }
      }
    },
    shape = SheerTheme.radius.smallShape,
    colors =
      OutlinedTextFieldDefaults.colors(
        focusedContainerColor = SheerColors.PrimaryGraphite,
        unfocusedContainerColor = SheerColors.PrimaryGraphite,
        focusedBorderColor = SheerColors.Champagne,
        unfocusedBorderColor = SheerColors.Slate,
        focusedTextColor = SheerColors.WarmIvory,
        unfocusedTextColor = SheerColors.WarmIvory,
        cursorColor = SheerColors.Champagne,
      ),
    modifier = modifier.testTag("collection_search_input"),
  )
}

@Composable
private fun CategoryFilterStrip(
  activeCategory: CameraCategory,
  favoriteCameraIds: Set<String>,
  onSelectCategory: (CameraCategory) -> Unit,
) {
  LazyRow(
    contentPadding = PaddingValues(horizontal = SheerTheme.spacing.screenHorizontal),
    horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
    modifier = Modifier.fillMaxWidth().testTag("collection_category_strip"),
  ) {
    items(CameraCategory.browsingOrder, key = { it.id }) { category ->
      val selected = category == activeCategory
      val activeCount = SheerCameraCatalog.activeCountForCategory(category, favoriteCameraIds)
      val chipBg by animateColorAsState(
        targetValue = if (selected) SheerColors.Champagne else SheerColors.PrimaryGraphite,
        animationSpec = tween(140),
        label = "category_chip_bg",
      )
      val chipBorder by animateColorAsState(
        targetValue =
          if (selected) SheerColors.Champagne
          else if (category.isFuture) SheerColors.Slate.copy(alpha = 0.5f)
          else SheerColors.Slate,
        animationSpec = tween(140),
        label = "category_chip_border",
      )
      val chipText =
        if (selected) SheerColors.DeepGraphite
        else if (category.isFuture) SheerColors.MutedGrey
        else SheerColors.IvoryShade

      Surface(
        onClick = { onSelectCategory(category) },
        shape = CircleShape,
        color = chipBg,
        border = BorderStroke(0.75.dp, chipBorder),
        modifier =
          Modifier
            .minimumInteractiveComponentSize()
            .semantics {
              this.selected = selected
              this.role = Role.Tab
            }
            .testTag("collection_category_${category.id}"),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = category.title,
            style = SheerTheme.typography.label,
            color = chipText,
            maxLines = 1,
          )
          val countText =
            when {
              category.isFuture -> "Soon"
              activeCount > 0 -> activeCount.toString()
              else -> null
            }
          if (countText != null) {
            Text(
              text = countText,
              style = SheerTheme.typography.metadata,
              color =
                if (selected) SheerColors.DeepGraphite.copy(alpha = 0.72f)
                else SheerColors.MutedGrey,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun FeaturedCameraHeroCard(
  camera: VirtualCamera,
  isActiveInCamera: Boolean,
  isFavorite: Boolean,
  showOriginalSample: Boolean,
  onToggleSampleOriginal: () -> Unit,
  onToggleFavorite: () -> Unit,
  onUseCamera: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = SheerTheme.radius.mediumShape,
    color = SheerColors.PrimaryGraphite,
    border =
      BorderStroke(
        width = 1.dp,
        color = if (isActiveInCamera) SheerColors.Champagne else SheerColors.Slate,
      ),
    modifier = modifier.testTag("collection_featured_card_${camera.id}"),
  ) {
    Column(modifier = Modifier.padding(SheerTheme.spacing.dp16)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = camera.category.title.uppercase(),
            style = SheerTheme.typography.metadata,
            color = SheerColors.Champagne,
          )
          if (camera.isFlagship) {
            Surface(
              shape = SheerTheme.radius.smallShape,
              color = SheerColors.Champagne.copy(alpha = 0.16f),
              border = BorderStroke(0.5.dp, SheerColors.Champagne.copy(alpha = 0.65f)),
              modifier = Modifier.testTag("collection_flagship_badge_${camera.id}"),
            ) {
              Text(
                text = stringResource(R.string.collection_flagship_badge),
                style = SheerTheme.typography.metadata,
                color = SheerColors.Champagne,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
              )
            }
          }
          Surface(
            shape = SheerTheme.radius.smallShape,
            color =
              if (isActiveInCamera) SheerColors.Champagne.copy(alpha = 0.18f)
              else SheerColors.Success.copy(alpha = 0.16f),
          ) {
            Text(
              text =
                stringResource(
                  if (isActiveInCamera) R.string.collection_active_badge
                  else R.string.collection_available_badge,
                ),
              style = SheerTheme.typography.metadata,
              color = if (isActiveInCamera) SheerColors.Champagne else SheerColors.Success,
              modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            )
          }
        }

        val favoriteCd =
          stringResource(
            if (isFavorite) R.string.cd_unfavorite_camera else R.string.cd_favorite_camera,
          )
        IconButton(
          onClick = onToggleFavorite,
          modifier = Modifier.testTag("collection_hero_favorite_${camera.id}"),
        ) {
          Icon(
            imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = favoriteCd,
            tint = if (isFavorite) SheerColors.Champagne else SheerColors.IvoryShade,
          )
        }
      }

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))

      BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackVertically = maxWidth < 340.dp
        if (stackVertically) {
          Column(verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp12)) {
            Box(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .aspectRatio(1.4f)
                  .clip(SheerTheme.radius.smallShape)
                  .background(SheerColors.DeepGraphite)
                  .border(0.75.dp, SheerColors.Slate, SheerTheme.radius.smallShape)
                  .padding(8.dp),
              contentAlignment = Alignment.Center,
            ) {
              Image(
                painter = painterResource(id = camera.cameraBodyRes),
                contentDescription = stringResource(R.string.cd_camera_body_image, camera.displayName),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
              )
            }
            SampleFramePreview(
              camera = camera,
              showOriginal = showOriginalSample,
              onToggle = onToggleSampleOriginal,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        } else {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp12),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(
              modifier =
                Modifier
                  .weight(0.42f)
                  .aspectRatio(1f)
                  .clip(SheerTheme.radius.smallShape)
                  .background(SheerColors.DeepGraphite)
                  .border(0.75.dp, SheerColors.Slate, SheerTheme.radius.smallShape)
                  .padding(6.dp),
              contentAlignment = Alignment.Center,
            ) {
              Image(
                painter = painterResource(id = camera.cameraBodyRes),
                contentDescription = stringResource(R.string.cd_camera_body_image, camera.displayName),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
              )
            }
            SampleFramePreview(
              camera = camera,
              showOriginal = showOriginalSample,
              onToggle = onToggleSampleOriginal,
              modifier = Modifier.weight(0.58f),
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))

      Text(
        text = stringResource(R.string.collection_sample_caption),
        style = SheerTheme.typography.metadata,
        color = SheerColors.MutedGrey,
      )

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp12))

      Text(
        text = camera.displayName,
        style = SheerTheme.typography.headline,
        color = SheerColors.WarmIvory,
      )
      Text(
        text = "${camera.shortSubtitle} · Ref: ${camera.referenceLabel}",
        style = SheerTheme.typography.label,
        color = SheerColors.Champagne,
      )

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))

      Text(
        text = camera.personalityNote,
        style = SheerTheme.typography.body,
        color = SheerColors.IvoryShade,
      )

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp12))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
      ) {
        CameraSpecPill(text = camera.capabilities.sensorSummary)
        CameraSpecPill(text = camera.capabilities.flashCapability.label)
      }

      camera.capabilities.limitationNote?.let { note ->
        Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))
        Text(
          text = note,
          style = SheerTheme.typography.metadata,
          color = SheerColors.MutedGrey,
        )
      }

      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp16))

      Button(
        onClick = onUseCamera,
        shape = SheerTheme.radius.smallShape,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = if (isActiveInCamera) SheerColors.Slate else SheerColors.Champagne,
            contentColor = if (isActiveInCamera) SheerColors.WarmIvory else SheerColors.DeepGraphite,
          ),
        modifier =
          Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("collection_use_camera_button"),
      ) {
        Text(
          text =
            stringResource(
              if (isActiveInCamera) R.string.collection_active_action
              else R.string.collection_select_action,
            ),
          style = SheerTheme.typography.label,
        )
      }
    }
  }
}

@Composable
private fun SampleFramePreview(
  camera: VirtualCamera,
  showOriginal: Boolean,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val imageRes = if (showOriginal) SheerCameraCatalog.sampleOriginalRes else camera.samplePhotoRes
  val cd =
    if (showOriginal) stringResource(R.string.cd_camera_original_image)
    else stringResource(R.string.cd_camera_sample_image, camera.displayName)
  val pillLabel =
    stringResource(
      if (showOriginal) R.string.collection_sample_original
      else R.string.collection_sample_profile,
    )

  Box(
    modifier =
      modifier
        .aspectRatio(4f / 3f)
        .clip(SheerTheme.radius.smallShape)
        .border(0.75.dp, SheerColors.Slate, SheerTheme.radius.smallShape)
        .clickable(onClick = onToggle)
        .testTag("collection_sample_toggle_${camera.id}"),
  ) {
    Image(
      painter = painterResource(id = imageRes),
      contentDescription = cd,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
    )

    Surface(
      shape = CircleShape,
      color = SheerColors.DeepGraphite.copy(alpha = 0.84f),
      border = BorderStroke(0.5.dp, SheerColors.Champagne.copy(alpha = 0.65f)),
      modifier =
        Modifier
          .align(Alignment.BottomEnd)
          .padding(8.dp),
    ) {
      Text(
        text = "$pillLabel ⇄",
        style = SheerTheme.typography.metadata,
        color = SheerColors.WarmIvory,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
      )
    }
  }
}

@Composable
private fun CameraShelfCard(
  camera: VirtualCamera,
  isActiveInCamera: Boolean,
  isFocused: Boolean,
  isFavorite: Boolean,
  onInspect: () -> Unit,
  onUseCamera: () -> Unit,
  onToggleFavorite: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val borderColor =
    when {
      isActiveInCamera -> SheerColors.Champagne
      isFocused -> SheerColors.IvoryShade.copy(alpha = 0.55f)
      else -> SheerColors.Slate
    }

  Surface(
    onClick = onUseCamera,
    shape = SheerTheme.radius.mediumShape,
    color =
      if (isActiveInCamera || isFocused) SheerColors.PrimaryGraphite
      else SheerColors.PrimaryGraphite.copy(alpha = 0.72f),
    border = BorderStroke(if (isActiveInCamera) 1.2.dp else 0.75.dp, borderColor),
    modifier = modifier.testTag("collection_preset_card_${camera.presetId}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      val previewSampleCd = stringResource(R.string.cd_preview_camera_sample, camera.displayName)
      Box(
        modifier =
          Modifier
            .size(width = 78.dp, height = 64.dp)
            .clickable(onClick = onInspect)
            .semantics {
              contentDescription = previewSampleCd
              role = Role.Button
            },
      ) {
        Box(
          modifier =
            Modifier
              .size(62.dp)
              .align(Alignment.CenterStart)
              .clip(RoundedCornerShape(8.dp))
              .background(SheerColors.DeepGraphite)
              .border(0.75.dp, SheerColors.Slate, RoundedCornerShape(8.dp))
              .padding(3.dp),
          contentAlignment = Alignment.Center,
        ) {
          Image(
            painter = painterResource(id = camera.cameraBodyRes),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
          )
        }
        Image(
          painter = painterResource(id = camera.samplePhotoRes),
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier =
            Modifier
              .size(width = 34.dp, height = 26.dp)
              .align(Alignment.BottomEnd)
              .clip(RoundedCornerShape(4.dp))
              .border(1.dp, SheerColors.DeepGraphite, RoundedCornerShape(4.dp)),
        )
      }

      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = camera.displayName,
            style = SheerTheme.typography.title,
            color = SheerColors.WarmIvory,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (camera.isFlagship) {
            Text(
              text = "• ${stringResource(R.string.collection_flagship_badge)}",
              style = SheerTheme.typography.metadata,
              color = SheerColors.Champagne,
            )
          }
          Text(
            text =
              if (isActiveInCamera) "• ${stringResource(R.string.collection_active_badge)}"
              else "• ${stringResource(R.string.collection_available_badge)}",
            style = SheerTheme.typography.metadata,
            color = if (isActiveInCamera) SheerColors.Champagne else SheerColors.Success,
          )
        }
        Text(
          text = camera.shortSubtitle,
          style = SheerTheme.typography.label,
          color = SheerColors.Champagne.copy(alpha = 0.88f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
          text = "${camera.capabilities.sensorSummary} · Ref: ${camera.referenceLabel}",
          style = SheerTheme.typography.metadata,
          color = SheerColors.MutedGrey,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      val favoriteCd =
        stringResource(
          if (isFavorite) R.string.cd_unfavorite_camera else R.string.cd_favorite_camera,
        )
      IconButton(
        onClick = onToggleFavorite,
        modifier = Modifier.testTag("collection_favorite_button_${camera.id}"),
      ) {
        Icon(
          imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
          contentDescription = favoriteCd,
          tint = if (isFavorite) SheerColors.Champagne else SheerColors.MutedGrey,
        )
      }
    }
  }
}

/**
 * Strictly non-interactive card representing a planned or out-of-scope reference entry.
 * Users can read its category and reason for being planned, but cannot select or shoot with it.
 */
@Composable
private fun PlannedCameraCard(
  entry: PlannedCameraEntry,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = SheerTheme.radius.smallShape,
    color = SheerColors.PrimaryGraphite.copy(alpha = 0.28f),
    border = BorderStroke(0.75.dp, SheerColors.Slate.copy(alpha = 0.45f)),
    modifier = modifier.testTag("collection_planned_card_${entry.id}"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = entry.workingTitle,
          style = SheerTheme.typography.label,
          color = SheerColors.IvoryShade.copy(alpha = 0.82f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        CameraSpecPill(text = entry.statusLabel)
      }
      Text(
        text = "${entry.shortSubtitle} · ${entry.category.title} · Ref: ${entry.referenceLabel}",
        style = SheerTheme.typography.metadata,
        color = SheerColors.Champagne.copy(alpha = 0.65f),
      )
      Text(
        text = entry.plannedReason,
        style = SheerTheme.typography.metadata,
        color = SheerColors.MutedGrey,
      )
    }
  }
}

@Composable
private fun EmptyCollectionState(
  title: String,
  body: String,
  testTag: String,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = SheerTheme.radius.mediumShape,
    color = SheerColors.PrimaryGraphite.copy(alpha = 0.65f),
    border = BorderStroke(0.75.dp, SheerColors.Slate),
    modifier = modifier.testTag(testTag),
  ) {
    Column(
      modifier = Modifier.padding(SheerTheme.spacing.dp24),
      verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
    ) {
      Text(
        text = title,
        style = SheerTheme.typography.title,
        color = SheerColors.WarmIvory,
      )
      Text(
        text = body,
        style = SheerTheme.typography.body,
        color = SheerColors.MutedGrey,
      )
    }
  }
}

@Composable
private fun CameraSpecPill(text: String) {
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
