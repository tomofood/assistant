package com.example.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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

/**
 * 云备份弹窗：报销统计与工作记录共用。
 *
 * 底部三个按钮固定一行（从云端恢复 / 关闭 / 立即备份）；未配置 OSS 时只留「关闭」。
 * 不展示对象键与写入方式，只显示本地条数、进行中状态与结果。
 */
@Composable
fun CloudBackupDialog(
  configured: Boolean?,
  countLine: String,
  unconfiguredText: String,
  busy: Boolean,
  message: String?,
  onBackup: () -> Unit,
  onRestore: () -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Box(
      modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md),
      contentAlignment = Alignment.Center,
    ) {
      Surface(
        modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 6.dp,
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(Dimens.md),
          verticalArrangement = Arrangement.spacedBy(Dimens.sm),
        ) {
          Text("云端备份", style = MaterialTheme.typography.titleMedium)
          when (configured) {
            null -> Text("正在读取 OSS 配置…")
            false -> Text(unconfiguredText)
            true -> Text(countLine)
          }
          if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
              Spacer(Modifier.width(Dimens.xs))
              Text("处理中…")
            }
          }
          message?.let {
            Text(
              it,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (configured == true) {
              TextButton(
                onClick = onRestore,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = Dimens.xs),
              ) {
                Text("从云端恢复", maxLines = 1)
              }
            }
            TextButton(
              onClick = onDismiss,
              contentPadding = PaddingValues(horizontal = Dimens.xs),
            ) {
              Text("关闭", maxLines = 1)
            }
            if (configured == true) {
              Button(
                onClick = onBackup,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = Dimens.sm),
              ) {
                Text("立即备份", maxLines = 1)
              }
            }
          }
        }
      }
    }
  }
}
