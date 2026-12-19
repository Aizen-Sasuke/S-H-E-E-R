package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

/**
 * Editorial bottom sheet styled with SHEER tokens and 20dp top corner radius.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheerBottomSheet(
  title: String,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(
    onDismissRequest = onDismissRequest,
    sheetState = sheetState,
    containerColor = SheerTheme.palette.surface,
    contentColor = SheerTheme.palette.onSurface,
    shape = RoundedCornerShape(topStart = SheerTheme.radius.large, topEnd = SheerTheme.radius.large),
    dragHandle = {
      Box(
        modifier =
          Modifier
            .padding(vertical = SheerTheme.spacing.dp12)
            .width(36.dp)
            .height(4.dp)
            .clip(SheerTheme.radius.circleShape)
            .background(SheerTheme.palette.border),
      )
    },
    modifier = modifier.testTag("sheer_bottom_sheet"),
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = SheerTheme.spacing.screenHorizontal)
          .padding(bottom = SheerTheme.spacing.dp32),
    ) {
      Text(
        text = title,
        style = SheerTheme.typography.title,
        color = SheerTheme.palette.onSurface,
      )
      Spacer(modifier = Modifier.height(SheerTheme.spacing.dp16))
      content()
    }
  }
}

/**
 * Editorial settings row supporting toggle, value disclosure, or action states.
 * Maintains >= 48dp touch target.
 */
@Composable
fun SheerSettingsRow(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  icon: ImageVector? = null,
  trailingValue: String? = null,
  checked: Boolean? = null,
  enabled: Boolean = true,
  showDivider: Boolean = true,
  testTag: String = "sheer_settings_row",
  onCheckedChange: ((Boolean) -> Unit)? = null,
  onClick: (() -> Unit)? = null,
) {
  val isToggle = checked != null && onCheckedChange != null
  val rowClickable =
    if (isToggle) {
      Modifier.toggleable(
        value = checked,
        enabled = enabled,
        role = Role.Switch,
        onValueChange = onCheckedChange,
      )
    } else if (onClick != null) {
      Modifier.clickable(
        enabled = enabled,
        role = Role.Button,
        onClick = onClick,
      )
    } else {
      Modifier
    }

  Column(modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f)) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .then(rowClickable)
          .padding(vertical = SheerTheme.spacing.dp12)
          .testTag(testTag),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (icon != null) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = SheerTheme.palette.accent,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(SheerTheme.spacing.dp16))
      }

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = SheerTheme.typography.body,
          color = SheerTheme.palette.onSurface,
        )
        if (subtitle != null) {
          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp4))
          Text(
            text = subtitle,
            style = SheerTheme.typography.label,
            color = SheerTheme.palette.onSurfaceSecondary,
          )
        }
      }

      if (isToggle) {
        Spacer(modifier = Modifier.width(SheerTheme.spacing.dp12))
        Switch(
          checked = checked,
          onCheckedChange = null,
          enabled = enabled,
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = SheerColors.DeepGraphite,
              checkedTrackColor = SheerColors.Champagne,
              uncheckedThumbColor = SheerColors.MutedGrey,
              uncheckedTrackColor = SheerTheme.palette.surfaceElevated,
              uncheckedBorderColor = SheerTheme.palette.border,
            ),
        )
      } else {
        if (trailingValue != null) {
          Spacer(modifier = Modifier.width(SheerTheme.spacing.dp12))
          Text(
            text = trailingValue,
            style = SheerTheme.typography.label,
            color = SheerTheme.palette.accent,
          )
        }
        if (onClick != null) {
          Spacer(modifier = Modifier.width(SheerTheme.spacing.dp4))
          Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = SheerTheme.palette.onSurfaceSecondary,
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }
    if (showDivider) {
      HorizontalDivider(
        thickness = 0.5.dp,
        color = SheerTheme.palette.border.copy(alpha = 0.7f),
      )
    }
  }
}

/**
 * Editorial confirmation prompt dialog.
 */
@Composable
fun SheerConfirmationDialog(
  title: String,
  message: String,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  dismissLabel: String = stringResource(R.string.action_cancel),
  isDestructive: Boolean = false,
) {
  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = SheerTheme.radius.mediumShape,
      color = SheerTheme.palette.surface,
      border = BorderStroke(1.dp, SheerTheme.palette.border),
      modifier = modifier.fillMaxWidth().testTag("sheer_confirmation_dialog"),
    ) {
      Column(
        modifier = Modifier.padding(SheerTheme.spacing.dp24),
      ) {
        Text(
          text = title,
          style = SheerTheme.typography.title,
          color = SheerTheme.palette.onSurface,
        )
        Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))
        Text(
          text = message,
          style = SheerTheme.typography.body,
          color = SheerTheme.palette.onSurfaceSecondary,
        )
        Spacer(modifier = Modifier.height(SheerTheme.spacing.dp24))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("dialog_cancel_button"),
          ) {
            Text(
              text = dismissLabel,
              style = SheerTheme.typography.label,
              color = SheerTheme.palette.onSurfaceSecondary,
            )
          }
          Spacer(modifier = Modifier.width(SheerTheme.spacing.dp8))
          Surface(
            onClick = onConfirm,
            shape = SheerTheme.radius.smallShape,
            color = if (isDestructive) SheerColors.Error else SheerColors.Champagne,
            modifier = Modifier.testTag("dialog_confirm_button"),
          ) {
            Text(
              text = confirmLabel,
              style = SheerTheme.typography.label,
              color = SheerColors.DeepGraphite,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
          }
        }
      }
    }
  }
}
