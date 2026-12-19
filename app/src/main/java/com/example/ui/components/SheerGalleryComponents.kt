package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.example.model.GalleryDateSection
import com.example.model.SheerGalleryGrouper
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
 * Editorial date-grouped gallery photo grid with 8dp gutters, 6dp corner radius,
 * subtle favorite markers, and multi-select overlays.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SheerGalleryPhotoGrid(
  photos: List<SheerPhoto>,
  onPhotoClick: (SheerPhoto) -> Unit,
  modifier: Modifier = Modifier,
  isLoading: Boolean = false,
  favoritePhotoUris: Set<String> = emptySet(),
  selectedPhotoIds: Set<Long> = emptySet(),
  isSelectionMode: Boolean = selectedPhotoIds.isNotEmpty(),
  onPhotoLongClick: (SheerPhoto) -> Unit = {},
  nowMillis: Long = System.currentTimeMillis(),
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
      val todayLabel = stringResource(R.string.gallery_date_today)
      val yesterdayLabel = stringResource(R.string.gallery_date_yesterday)
      val sections =
        remember(photos, todayLabel, yesterdayLabel, nowMillis) {
          SheerGalleryGrouper.groupByDate(
            photos = photos,
            todayLabel = todayLabel,
            yesterdayLabel = yesterdayLabel,
            nowMillis = nowMillis,
          )
        }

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
        sections.forEachIndexed { index, section ->
          item(
            key = "header_${section.key}",
            span = { GridItemSpan(maxLineSpan) },
          ) {
            GalleryDateSectionHeader(
              section = section,
              modifier =
                Modifier
                  .padding(top = if (index == 0) 0.dp else SheerTheme.spacing.dp16)
                  .testTag("gallery_date_header_${section.key}"),
            )
          }

          items(section.photos, key = { it.id }) { photo ->
            val isFavorite = photo.uri.toString() in favoritePhotoUris
            val isSelected = photo.id in selectedPhotoIds

            Surface(
              shape = SheerTheme.radius.smallShape,
              color = SheerTheme.palette.surfaceElevated,
              border =
                if (isSelected) {
                  BorderStroke(2.dp, SheerColors.Champagne)
                } else {
                  BorderStroke(0.5.dp, SheerTheme.palette.border)
                },
              modifier =
                Modifier
                  .aspectRatio(1f)
                  .clip(SheerTheme.radius.smallShape)
                  .combinedClickable(
                    role = Role.Image,
                    onClick = { onPhotoClick(photo) },
                    onLongClick = { onPhotoLongClick(photo) },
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

                if (isSelectionMode && !isSelected) {
                  Box(
                    modifier =
                      Modifier
                        .fillMaxSize()
                        .background(SheerColors.DeepGraphite.copy(alpha = 0.24f)),
                  )
                }

                if (isSelectionMode) {
                  Box(
                    modifier =
                      Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .then(
                          if (isSelected) {
                            Modifier.background(SheerColors.Champagne)
                          } else {
                            Modifier
                              .background(SheerColors.DeepGraphite.copy(alpha = 0.45f))
                              .border(1.5.dp, SheerColors.WarmIvory.copy(alpha = 0.85f), CircleShape)
                          },
                        )
                        .let { mod ->
                          if (isSelected) mod.testTag("gallery_selected_badge_${photo.id}")
                          else mod
                        },
                    contentAlignment = Alignment.Center,
                  ) {
                    if (isSelected) {
                      Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = stringResource(R.string.cd_photo_selected),
                        tint = SheerColors.DeepGraphite,
                        modifier = Modifier.size(14.dp),
                      )
                    }
                  }
                }

                if (isFavorite) {
                  Box(
                    modifier =
                      Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(SheerColors.DeepGraphite.copy(alpha = 0.72f))
                        .padding(4.dp)
                        .testTag("gallery_favorite_badge_${photo.id}"),
                  ) {
                    Icon(
                      imageVector = Icons.Filled.Favorite,
                      contentDescription = stringResource(R.string.cd_photo_favorited),
                      tint = SheerColors.Champagne,
                      modifier = Modifier.size(12.dp),
                    )
                  }
                }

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
}

@Composable
private fun GalleryDateSectionHeader(
  section: GalleryDateSection,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxWidth().padding(bottom = SheerTheme.spacing.dp4),
    verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = section.title,
        style = SheerTheme.typography.label,
        color = SheerTheme.palette.onSurface,
      )
      val countLabel =
        if (section.photos.size == 1) stringResource(R.string.gallery_count_singular)
        else stringResource(R.string.gallery_count_plural, section.photos.size)
      Text(
        text = countLabel,
        style = SheerTheme.typography.metadata,
        color = SheerTheme.palette.onSurfaceSecondary,
      )
    }
    HorizontalDivider(
      thickness = 0.5.dp,
      color = SheerTheme.palette.border.copy(alpha = 0.65f),
    )
  }
}
