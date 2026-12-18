package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.SheerPhoto
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

/**
 * Latest photo thumbnail control with loading, empty, and loaded states.
 */
@Composable
fun SheerPhotoThumbnail(
  photoUri: Uri?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isLoading: Boolean = false,
  enabled: Boolean = true,
) {
  val cdGallery = stringResource(R.string.cd_gallery_thumbnail)
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = SheerTheme.radius.smallShape,
    color = SheerTheme.palette.surface,
    border =
      BorderStroke(
        width = 1.dp,
        color = if (photoUri != null) SheerColors.Champagne.copy(alpha = 0.7f) else SheerColors.Slate,
      ),
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .size(48.dp)
        .semantics { contentDescription = cdGallery }
        .testTag("photo_thumbnail_button"),
  ) {
    Box(
      modifier = Modifier.fillMaxSize(),
      contentAlignment = Alignment.Center,
    ) {
      when {
        isLoading -> {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 1.5.dp,
            color = SheerColors.Champagne,
          )
        }
        photoUri != null -> {
          AsyncImage(
            model = photoUri,
            contentDescription = cdGallery,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(SheerTheme.radius.smallShape),
          )
        }
        else -> {
          Icon(
            imageVector = Icons.Outlined.PhotoLibrary,
            contentDescription = null,
            tint = SheerColors.MutedGrey,
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }
  }
}

/**
 * Editorial gallery photo grid with 4dp/8dp gutters and 6dp corner radius.
 */
@Composable
fun SheerGalleryPhotoGrid(
  photos: List<SheerPhoto>,
  onPhotoClick: (SheerPhoto) -> Unit,
  modifier: Modifier = Modifier,
  isLoading: Boolean = false,
  emptyContent: @Composable () -> Unit = {},
) {
  when {
    isLoading -> {
      Box(
        modifier = modifier.fillMaxSize().testTag("gallery_loading"),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator(
          color = SheerTheme.palette.accent,
          strokeWidth = 2.dp,
        )
      }
    }
    photos.isEmpty() -> {
      Box(
        modifier = modifier.fillMaxSize().testTag("gallery_empty"),
        contentAlignment = Alignment.Center,
      ) {
        emptyContent()
      }
    }
    else -> {
      LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 112.dp),
        modifier = modifier.fillMaxSize().testTag("gallery_photo_grid"),
        contentPadding =
          PaddingValues(
            horizontal = SheerTheme.spacing.screenHorizontal,
            vertical = SheerTheme.spacing.dp16,
          ),
        horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
        verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
      ) {
        items(photos, key = { it.id }) { photo ->
          Surface(
            shape = SheerTheme.radius.smallShape,
            color = SheerTheme.palette.surfaceElevated,
            border = BorderStroke(0.5.dp, SheerTheme.palette.border),
            modifier =
              Modifier
                .aspectRatio(1f)
                .clip(SheerTheme.radius.smallShape)
                .clickable(
                  role = Role.Image,
                  onClick = { onPhotoClick(photo) },
                )
                .testTag("gallery_item_${photo.id}"),
          ) {
            Box(modifier = Modifier.fillMaxSize()) {
              AsyncImage(
                model = photo.uri,
                contentDescription = photo.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
              )
              Box(
                modifier =
                  Modifier
                    .align(Alignment.BottomStart)
                    .padding(SheerTheme.spacing.dp4)
                    .clip(SheerTheme.radius.smallShape)
                    .background(SheerColors.DeepGraphite.copy(alpha = 0.68f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
              ) {
                Text(
                  text = "${photo.width}×${photo.height}",
                  style = SheerTheme.typography.metadata,
                  color = SheerColors.WarmIvory,
                )
              }
            }
          }
        }
      }
    }
  }
}
