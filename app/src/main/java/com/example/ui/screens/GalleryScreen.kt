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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.SheerPhoto
import com.example.ui.components.SheerGalleryPhotoGrid
import com.example.ui.theme.SheerTheme

@Composable
fun GalleryScreen(
  photos: List<SheerPhoto>,
  isLoading: Boolean,
  ivorySurface: Boolean,
  onPhotoClick: (SheerPhoto) -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  SheerTheme(ivorySurface = ivorySurface) {
    Scaffold(
      modifier = modifier.fillMaxSize().testTag("gallery_screen"),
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
              modifier = Modifier.testTag("gallery_back_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.cd_back),
                tint = SheerTheme.palette.onSurface,
              )
            }
            Spacer(modifier = Modifier.width(SheerTheme.spacing.dp4))
            Text(
              text = stringResource(R.string.gallery_title),
              style = SheerTheme.typography.headline,
              color = SheerTheme.palette.onSurface,
            )
          }

          val countLabel =
            if (photos.size == 1) stringResource(R.string.gallery_count_singular)
            else stringResource(R.string.gallery_count_plural, photos.size)

          Text(
            text = countLabel,
            style = SheerTheme.typography.metadata,
            color = SheerTheme.palette.onSurfaceSecondary,
            modifier = Modifier.padding(end = SheerTheme.spacing.dp16),
          )
        }
      },
    ) { innerPadding ->
      SheerGalleryPhotoGrid(
        photos = photos,
        isLoading = isLoading,
        onPhotoClick = onPhotoClick,
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        emptyContent = {
          Column(
            modifier =
              Modifier
                .padding(SheerTheme.spacing.dp32)
                .widthIn(max = 340.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Icon(
              imageVector = Icons.Outlined.PhotoCamera,
              contentDescription = null,
              tint = SheerTheme.palette.onSurfaceSecondary,
              modifier = Modifier.size(32.dp),
            )
            Spacer(modifier = Modifier.height(SheerTheme.spacing.dp16))
            Text(
              text = stringResource(R.string.gallery_empty_title),
              style = SheerTheme.typography.title,
              color = SheerTheme.palette.onSurface,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))
            Text(
              text = stringResource(R.string.gallery_empty_body),
              style = SheerTheme.typography.body,
              color = SheerTheme.palette.onSurfaceSecondary,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(SheerTheme.spacing.dp24))
            Surface(
              onClick = onNavigateBack,
              shape = SheerTheme.radius.smallShape,
              color = SheerTheme.palette.surfaceElevated,
              border = BorderStroke(1.dp, SheerTheme.palette.border),
              modifier =
                Modifier
                  .minimumInteractiveComponentSize()
                  .testTag("gallery_return_camera_button"),
            ) {
              Text(
                text = stringResource(R.string.gallery_return_camera),
                style = SheerTheme.typography.label,
                color = SheerTheme.palette.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
              )
            }
          }
        },
      )
    }
  }
}
