package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.SheerPhoto
import com.example.ui.components.SheerConfirmationDialog
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
) {
  val context = LocalContext.current
  var showDeleteDialog by remember { mutableStateOf(false) }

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
                    Intent.createChooser(shareIntent, context.getString(R.string.cd_share_photo)),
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
          PhotoMetadataFooter(photo = photo)
        }
      },
    ) { innerPadding ->
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(SheerTheme.spacing.screenHorizontal),
        contentAlignment = Alignment.Center,
      ) {
        if (photo != null) {
          AsyncImage(
            model = photo.uri,
            contentDescription = photo.displayName,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().testTag("viewer_image"),
          )
        }

        if (errorMessage != null) {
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
                text = errorMessage,
                style = SheerTheme.typography.body,
                color = SheerTheme.palette.onSurface,
                modifier = Modifier.weight(1f).padding(vertical = SheerTheme.spacing.dp12),
              )
              IconButton(
                onClick = onDismissError,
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
private fun PhotoMetadataFooter(photo: SheerPhoto) {
  val dateFormatted =
    remember(photo.dateAddedSeconds) {
      SimpleDateFormat("MMM dd, yyyy • HH:mm", Locale.US)
        .format(Date(photo.dateAddedSeconds * 1000L))
    }
  val sizeText =
    if (photo.sizeBytes > 1024L * 1024L) {
      String.format(Locale.US, "%.1f MB", photo.sizeBytes / (1024f * 1024f))
    } else {
      "${(photo.sizeBytes / 1024L).coerceAtLeast(1L)} KB"
    }

  Surface(
    color = SheerTheme.palette.surface,
    border = BorderStroke(0.5.dp, SheerTheme.palette.border),
    modifier = Modifier.fillMaxWidth().testTag("viewer_metadata_footer"),
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(
            horizontal = SheerTheme.spacing.screenHorizontal,
            vertical = SheerTheme.spacing.dp16,
          ),
      verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp4),
    ) {
      Text(
        text = dateFormatted,
        style = SheerTheme.typography.metadata,
        color = SheerTheme.palette.onSurfaceSecondary,
      )
      val profileSuffix = photo.profileCode?.let { " • $it" }.orEmpty()
      Text(
        text = "${photo.width} × ${photo.height} px • $sizeText$profileSuffix",
        style = SheerTheme.typography.metadata,
        color = SheerTheme.palette.onSurface,
      )
    }
  }
}
