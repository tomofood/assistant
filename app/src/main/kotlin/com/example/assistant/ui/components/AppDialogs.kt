package com.example.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.assistant.ui.theme.Dimens

/** 统一编辑弹窗：大圆角 + tonalElevation 6 + 16dp 内边距 + 12dp 字段间距。 */
@Composable
fun AppEditDialog(
  onDismiss: () -> Unit,
  header: @Composable RowScope.() -> Unit,
  properties: DialogProperties = DialogProperties(),
  content: @Composable ColumnScope.() -> Unit,
) {
  Dialog(onDismissRequest = onDismiss, properties = properties) {
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .padding(Dimens.md)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Dimens.sm),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, content = header)
        content()
      }
    }
  }
}

/** 统一确认弹窗；[destructive] 为删除/覆盖类操作。 */
@Composable
fun AppConfirmDialog(
  title: String,
  text: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  confirmText: String = "确定",
  dismissText: String = "取消",
  destructive: Boolean = false,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = MaterialTheme.shapes.large,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = {
      TextButton(onClick = onConfirm) {
        Text(
          confirmText,
          color =
            if (destructive) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.primary,
        )
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(dismissText) } },
  )
}

/** 全宽主操作按钮；忙碌时保留宽度并换成 [loadingText]。 */
@Composable
fun LoadingButton(
  text: String,
  loadingText: String,
  loading: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  Button(
    onClick = onClick,
    enabled = enabled && !loading,
    modifier = modifier.fillMaxWidth(),
  ) {
    if (loading) {
      CircularProgressIndicator(
        modifier = Modifier.size(18.dp),
        strokeWidth = 2.dp,
        color = LocalContentColor.current,
      )
      Spacer(Modifier.width(Dimens.xs))
      Text(loadingText)
    } else {
      Text(text)
    }
  }
}

/** 危险操作文字按钮（删除等）。 */
@Composable
fun DestructiveTextButton(
  text: String,
  onClick: () -> Unit,
  enabled: Boolean = true,
) {
  TextButton(onClick = onClick, enabled = enabled) {
    Text(text, color = MaterialTheme.colorScheme.error)
  }
}
