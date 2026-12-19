package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.model.PhotoCaptureInfo
import com.example.model.PhotoComparisonVersion
import com.example.model.SheerPhoto
import com.example.model.SheerPhotoMetadataFormatter
import com.example.ui.components.SheerConfirmationDialog
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme
import kotlinx.coroutines.CancellationException

@Composable
fun PhotoViewerScreen(
  photo: SheerPhoto?,
  ivorySurface: Boolean,
  onDeletePhoto: (SheerPhoto) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  isFavorite: Boolean = false,
  onToggleFavorite: (SheerPhoto) -> Unit = {},
  errorMessage: String? = null,
  onDismissError: () -> Unit = {},
  captureInfo: PhotoCaptureInfo? = null,
  selectedVersion: PhotoComparisonVersion = PhotoComparisonVersion.SHEER,
  onSelectVersion: (PhotoComparisonVersion) -> Unit = {},
  onOriginalLoadFailed: (Long) -> Unit = {},
  comparisonErrorMessage: String? = null,
  onDismissComparisonError: () -> Unit = {},
) {
  val context = LocalContext.current
  val density = LocalDensity.current
  var showDeleteDialog by remember { mutableStateOf(false) }
  var isInfoExpanded by remember(photo?.id) { mutableStateOf(false) }

  // Guard metadata strictly to the active photo so rapid navigation never displays stale details.
  val scopedInfo =
    remember(photo?.id, captureInfo) {
      captureInfo?.takeIf { photo != null && it.photoId == photo.id }
    }
  val originalUri = scopedInfo?.originalBackupUri?.takeIf { scopedInfo.hasOriginalBackup }
  val canCompare = originalUri != null
  val activeVersion =
    if (selectedVersion == PhotoComparisonVersion.ORIGINAL && canCompare) {
      PhotoComparisonVersion.ORIGINAL
    } else {
      PhotoComparisonVersion.SHEER
    }
  val activeImageUri =
    if (activeVersion == PhotoComparisonVersion.ORIGINAL && originalUri != null) {
      originalUri
    } else {
      photo?.uri
    }

  // Zoom & pan persist while comparing versions of the same photo, and reset on photo change.
  var scale by remember(photo?.id) { mutableFloatStateOf(1f) }
  var offset by remember(photo?.id) { mutableStateOf(Offset.Zero) }

  val displayedNotice = errorMessage ?: comparisonErrorMessage
  val shareChooserTitle = stringResource(R.string.cd_share_photo)
  val onDismissDisplayedNotice = {
    if (errorMessage != null) onDismissError()
    else onDismissComparisonError()
  }

  SheerTheme(ivorySurface = ivorySurface) {
    Scaffold(
      modifier = modifier.fillMaxSize().testTag("photo_viewer_screen"),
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
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
          ) {
            IconButton(
              onClick = onNavigateBack,
              modifier = Modifier.testTag("viewer_back_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.cd_back),
                tint = SheerTheme.palette.onSurface,
              )
            }
            Spacer(modifier = Modifier.width(SheerTheme.spacing.dp4))
            Text(
              text = photo?.displayName ?: stringResource(R.string.screen_photo_viewer),
              style = SheerTheme.typography.title,
              color = SheerTheme.palette.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          if (photo != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(
                onClick = { onToggleFavorite(photo) },
                modifier = Modifier.testTag("viewer_favorite_button"),
              ) {
                Icon(
                  imageVector =
                    if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                  contentDescription =
                    stringResource(
                      if (isFavorite) R.string.cd_unfavorite_photo else R.string.cd_favorite_photo,
                    ),
                  tint =
                    if (isFavorite) {
                      if (ivorySurface) SheerColors.PrimaryGraphite else SheerColors.Champagne
                    } else {
                      SheerTheme.palette.onSurface
                    },
                )
              }
              IconButton(
                onClick = {
                  val shareIntent =
                    Intent(Intent.ACTION_SEND).apply {
                      type = "image/jpeg"
                      putExtra(Intent.EXTRA_STREAM, photo.uri)
                      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                  context.startActivity(
                    Intent.createChooser(shareIntent, shareChooserTitle),
                  )
                },
                modifier = Modifier.testTag("viewer_share_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Share,
                  contentDescription = stringResource(R.string.cd_share_photo),
                  tint = SheerTheme.palette.onSurface,
                )
              }
              IconButton(
                onClick = { showDeleteDialog = true },
                modifier = Modifier.testTag("viewer_delete_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.DeleteOutline,
                  contentDescription = stringResource(R.string.cd_delete_photo),
                  tint = SheerTheme.palette.error,
                )
              }
            }
          }
        }
      },
      bottomBar = {
        if (photo != null) {
          Column(modifier = Modifier.fillMaxWidth()) {
            if (canCompare) {
              Box(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .padding(bottom = SheerTheme.spacing.dp8),
                contentAlignment = Alignment.Center,
              ) {
                PhotoComparisonToggle(
                  selectedVersion = activeVersion,
                  ivorySurface = ivorySurface,
                  onSelectVersion = onSelectVersion,
                )
              }
            }
            PhotoMetadataFooter(
              photo = photo,
              captureInfo = scopedInfo,
              isExpanded = isInfoExpanded,
              onToggleExpanded = { isInfoExpanded = !isInfoExpanded },
            )
          }
        }
      },
    ) { innerPadding ->
      BoxWithConstraints(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(SheerTheme.spacing.screenHorizontal),
        contentAlignment = Alignment.Center,
      ) {
        val maxWidthPx = with(density) { maxWidth.roundToPx().coerceAtLeast(1) }
        val maxHeightPx = with(density) { maxHeight.roundToPx().coerceAtLeast(1) }
        // Bound decode dimensions to the viewer viewport (with modest headroom for zoom).
        val targetWidthPx = (maxWidthPx * 1.5f).toInt().coerceIn(512, 2048)
        val targetHeightPx = (maxHeightPx * 1.5f).toInt().coerceIn(512, 2048)

        val transformState =
          rememberTransformableState { zoomChange, panChange, _ ->
            val nextScale = (scale * zoomChange).coerceIn(1f, 4f)
            val maxOffsetX = (maxWidthPx * (nextScale - 1f)) / 2f
            val maxOffsetY = (maxHeightPx * (nextScale - 1f)) / 2f
            scale = nextScale
            offset =
              if (nextScale <= 1.01f) {
                Offset.Zero
              } else {
                Offset(
                  x = (offset.x + panChange.x).coerceIn(-maxOffsetX, maxOffsetX),
                  y = (offset.y + panChange.y).coerceIn(-maxOffsetY, maxOffsetY),
                )
              }
          }

        if (photo != null && activeImageUri != null) {
          val request =
            remember(activeImageUri, targetWidthPx, targetHeightPx) {
              ImageRequest.Builder(context)
                .data(activeImageUri)
                .size(targetWidthPx, targetHeightPx)
                .crossfade(120)
                .build()
            }
          val imageDescription =
            if (activeVersion == PhotoComparisonVersion.ORIGINAL) {
              "${photo.displayName} (${stringResource(R.string.viewer_version_original)})"
            } else {
              photo.displayName
            }

          Box(
            modifier =
              Modifier
                .fillMaxSize()
                .clip(SheerTheme.radius.smallShape)
                .pointerInput(photo.id) {
                  detectTapGestures(
                    onDoubleTap = {
                      if (scale > 1.05f) {
                        scale = 1f
                        offset = Offset.Zero
                      } else {
                        scale = 2f
                      }
                    },
                  )
                }
                .transformable(
                  state = transformState,
                  canPan = { scale > 1.01f },
                  enabled = true,
                ),
            contentAlignment = Alignment.Center,
          ) {
            AsyncImage(
              model = request,
              contentDescription = imageDescription,
              contentScale = ContentScale.Fit,
              onError = { state ->
                val isCancelled = state.result.throwable is CancellationException
                if (!isCancelled &&
                  activeVersion == PhotoComparisonVersion.ORIGINAL &&
                  activeImageUri == originalUri
                ) {
                  onOriginalLoadFailed(photo.id)
                }
              },
              modifier =
                Modifier
                  .fillMaxSize()
                  .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                  }
                  .testTag("viewer_image"),
            )
          }

          if (canCompare) {
            val badgeText =
              if (activeVersion == PhotoComparisonVersion.ORIGINAL) {
                stringResource(R.string.viewer_badge_original)
              } else {
                stringResource(R.string.viewer_badge_sheer)
              }
            Surface(
              color =
                if (activeVersion == PhotoComparisonVersion.ORIGINAL) {
                  SheerColors.WarmIvory.copy(alpha = 0.92f)
                } else {
                  SheerColors.DeepGraphite.copy(alpha = 0.72f)
                },
              shape = SheerTheme.radius.smallShape,
              border =
                BorderStroke(
                  width = 0.5.dp,
                  color =
                    if (activeVersion == PhotoComparisonVersion.ORIGINAL) {
                      SheerColors.Champagne
                    } else {
                      SheerColors.WarmIvory.copy(alpha = 0.25f)
                    },
                ),
              modifier =
                Modifier
                  .align(Alignment.TopStart)
                  .padding(top = if (displayedNotice != null) 60.dp else 0.dp)
                  .testTag("viewer_version_badge"),
            ) {
              Text(
                text = badgeText,
                style = SheerTheme.typography.metadata,
                color =
                  if (activeVersion == PhotoComparisonVersion.ORIGINAL) {
                    SheerColors.DeepGraphite
                  } else {
                    SheerColors.WarmIvory
                  },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
          }
        }

        if (displayedNotice != null) {
          Surface(
            color = SheerTheme.palette.surfaceElevated,
            border = BorderStroke(0.5.dp, SheerTheme.palette.border),
            shape = SheerTheme.radius.smallShape,
            modifier =
              Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .testTag("viewer_error_banner"),
          ) {
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .padding(start = SheerTheme.spacing.dp12, end = SheerTheme.spacing.dp4),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = displayedNotice,
                style = SheerTheme.typography.body,
                color = SheerTheme.palette.onSurface,
                modifier = Modifier.weight(1f).padding(vertical = SheerTheme.spacing.dp12),
              )
              IconButton(
                onClick = onDismissDisplayedNotice,
                modifier = Modifier.testTag("viewer_dismiss_error_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Close,
                  contentDescription = stringResource(R.string.cd_dismiss_notice),
                  tint = SheerTheme.palette.onSurfaceSecondary,
                )
              }
            }
          }
        }
      }
    }

    if (showDeleteDialog && photo != null) {
      SheerConfirmationDialog(
        title = stringResource(R.string.viewer_delete_title),
        message = stringResource(R.string.viewer_delete_message),
        confirmLabel = stringResource(R.string.action_delete),
        isDestructive = true,
        onConfirm = {
          showDeleteDialog = false
          onDeletePhoto(photo)
        },
        onDismiss = { showDeleteDialog = false },
      )
    }
  }
}

@Composable
private fun PhotoComparisonToggle(
  selectedVersion: PhotoComparisonVersion,
  ivorySurface: Boolean,
  onSelectVersion: (PhotoComparisonVersion) -> Unit,
) {
  val sheerLabel = stringResource(R.string.viewer_version_sheer)
  val originalLabel = stringResource(R.string.viewer_version_original)
  val sheerCd = stringResource(R.string.cd_viewer_compare_sheer)
  val originalCd = stringResource(R.string.cd_viewer_compare_original)

  Surface(
    color = SheerTheme.palette.surfaceElevated,
    border = BorderStroke(0.5.dp, SheerTheme.palette.border),
    shape = SheerTheme.radius.smallShape,
    modifier = Modifier.testTag("viewer_compare_toggle"),
  ) {
    Row(
      modifier = Modifier.padding(2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      ComparisonSegmentButton(
        label = sheerLabel,
        contentDescription = sheerCd,
        isSelected = selectedVersion == PhotoComparisonVersion.SHEER,
        ivorySurface = ivorySurface,
        onClick = { onSelectVersion(PhotoComparisonVersion.SHEER) },
        testTag = "viewer_compare_sheer",
      )
      ComparisonSegmentButton(
        label = originalLabel,
        contentDescription = originalCd,
        isSelected = selectedVersion == PhotoComparisonVersion.ORIGINAL,
        ivorySurface = ivorySurface,
        onClick = { onSelectVersion(PhotoComparisonVersion.ORIGINAL) },
        testTag = "viewer_compare_original",
      )
    }
  }
}

@Composable
private fun ComparisonSegmentButton(
  label: String,
  contentDescription: String,
  isSelected: Boolean,
  ivorySurface: Boolean,
  onClick: () -> Unit,
  testTag: String,
) {
  val activeContainer = if (ivorySurface) SheerColors.PrimaryGraphite else SheerColors.Champagne
  val activeContent = if (ivorySurface) SheerColors.WarmIvory else SheerColors.DeepGraphite

  Surface(
    onClick = onClick,
    shape = SheerTheme.radius.smallShape,
    color = if (isSelected) activeContainer else SheerTheme.palette.surfaceElevated,
    modifier =
      Modifier
        .minimumInteractiveComponentSize()
        .semantics {
          this.contentDescription = contentDescription
          this.selected = isSelected
        }
        .testTag(testTag),
  ) {
    Text(
      text = label,
      style = SheerTheme.typography.label,
      color = if (isSelected) activeContent else SheerTheme.palette.onSurfaceSecondary,
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
    )
  }
}

@Composable
private fun PhotoMetadataFooter(
  photo: SheerPhoto,
  captureInfo: PhotoCaptureInfo?,
  isExpanded: Boolean,
  onToggleExpanded: () -> Unit,
) {
  val unavailableText = stringResource(R.string.viewer_meta_unavailable)
  val locale = LocalLocale.current.platformLocale

  val resolvedDateSeconds =
    captureInfo?.dateTakenSeconds ?: photo.dateAddedSeconds.takeIf { it > 0L }
  val dateFormatted =
    remember(resolvedDateSeconds, locale) {
      SheerPhotoMetadataFormatter.formatDateTime(resolvedDateSeconds, locale = locale)
    }

  val width = captureInfo?.width ?: photo.width
  val height = captureInfo?.height ?: photo.height
  val dimensionsText = if (width > 0 && height > 0) "$width × $height px" else null
  val megapixelsText =
    remember(width, height) {
      com.example.model.SheerResolutionResolver.formatMegapixelsDetailed(width, height)
    }

  val aspectRatioText =
    captureInfo?.aspectRatioLabel
      ?: remember(width, height) { SheerPhotoMetadataFormatter.formatAspectRatio(width, height) }

  val sizeBytes = captureInfo?.sizeBytes ?: photo.sizeBytes
  val sizeText =
    remember(sizeBytes) {
      SheerPhotoMetadataFormatter.formatFileSize(sizeBytes)
    }

  val profileName =
    captureInfo?.profileName
      ?: remember(photo.profileCode) {
        SheerPhotoMetadataFormatter.resolveProfileDisplayName(photo.profileCode)
      }

  val summaryParts =
    remember(dimensionsText, megapixelsText, sizeText, profileName) {
      listOfNotNull(dimensionsText, megapixelsText, sizeText, profileName)
    }

  Surface(
    color = SheerTheme.palette.surface,
    border = BorderStroke(0.5.dp, SheerTheme.palette.border),
    modifier = Modifier.fillMaxWidth().testTag("viewer_metadata_footer"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(
              start = SheerTheme.spacing.screenHorizontal,
              end = SheerTheme.spacing.dp8,
              top = SheerTheme.spacing.dp8,
              bottom = SheerTheme.spacing.dp8,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp4),
        ) {
          if (dateFormatted != null) {
            Text(
              text = dateFormatted,
              style = SheerTheme.typography.metadata,
              color = SheerTheme.palette.onSurfaceSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (summaryParts.isNotEmpty()) {
            Text(
              text = summaryParts.joinToString(" • "),
              style = SheerTheme.typography.metadata,
              color = SheerTheme.palette.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        IconButton(
          onClick = onToggleExpanded,
          modifier = Modifier.testTag("viewer_info_toggle"),
        ) {
          Icon(
            imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.Info,
            contentDescription =
              stringResource(
                if (isExpanded) R.string.cd_viewer_info_collapse
                else R.string.cd_viewer_info_expand,
              ),
            tint = SheerTheme.palette.onSurfaceSecondary,
            modifier = Modifier.size(20.dp),
          )
        }
      }

      AnimatedVisibility(
        visible = isExpanded,
        enter = expandVertically(tween(180)) + fadeIn(tween(160)),
        exit = shrinkVertically(tween(150)) + fadeOut(tween(120)),
      ) {
        val backupStatus =
          if (captureInfo?.hasOriginalBackup == true) {
            stringResource(R.string.viewer_meta_available)
          } else {
            stringResource(R.string.viewer_meta_not_available)
          }

        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(horizontal = SheerTheme.spacing.screenHorizontal)
              .padding(bottom = SheerTheme.spacing.dp16)
              .testTag("viewer_info_panel"),
          verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
        ) {
          HorizontalDivider(
            thickness = 0.5.dp,
            color = SheerTheme.palette.border.copy(alpha = 0.65f),
          )
          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp4))
          MetadataDetailRow(
            label = stringResource(R.string.viewer_meta_profile),
            value = profileName ?: unavailableText,
            valueTestTag = "viewer_info_profile",
          )
          MetadataDetailRow(
            label = stringResource(R.string.viewer_meta_date),
            value = dateFormatted ?: unavailableText,
            valueTestTag = "viewer_info_date",
          )
          MetadataDetailRow(
            label = stringResource(R.string.viewer_meta_dimensions),
            value = dimensionsText ?: unavailableText,
            valueTestTag = "viewer_info_dimensions",
          )
          MetadataDetailRow(
            label = stringResource(R.string.viewer_meta_aspect_ratio),
            value = aspectRatioText ?: unavailableText,
            valueTestTag = "viewer_info_aspect_ratio",
          )
          MetadataDetailRow(
            label = stringResource(R.string.viewer_meta_file_size),
            value = sizeText ?: unavailableText,
            valueTestTag = "viewer_info_file_size",
          )
          MetadataDetailRow(
            label = stringResource(R.string.viewer_meta_original_backup),
            value = backupStatus,
            valueTestTag = "viewer_info_backup",
          )
        }
      }
    }
  }
}

@Composable
private fun MetadataDetailRow(
  label: String,
  value: String,
  valueTestTag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = SheerTheme.typography.label,
      color = SheerTheme.palette.onSurfaceSecondary,
    )
    Text(
      text = value,
      style = SheerTheme.typography.metadata,
      color = SheerTheme.palette.onSurface,
      modifier = Modifier.testTag(valueTestTag),
    )
  }
}
