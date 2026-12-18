package com.example.assistant.ui.invoice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

/** 本地发票导入过程中的全部弹窗；发送中不可关闭，发送完成前不写列表也不写数据库。 */
@Composable
internal fun LocalInvoiceImportDialog(
  state: LocalImportState,
  onConfirm: () -> Unit,
  onCancel: () -> Unit,
  onDismiss: () -> Unit,
  onRetry: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  when (state) {
    LocalImportState.Idle -> Unit
    is LocalImportState.Preparing -> PreparingDialog(state.message)
    is LocalImportState.NeedsAccount ->
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("需要先配置邮箱") },
        text = { Text(state.message) },
        confirmButton = { TextButton(onClick = onOpenSettings) { Text("去设置") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
      )
    is LocalImportState.Problem ->
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("无法导入") },
        text = {
          Column(
            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(state.message)
            NoticeLines(state.details)
          }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
      )
    is LocalImportState.Confirm ->
      AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("发送到我的 QQ 邮箱") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("发往：${state.recipient}", style = MaterialTheme.typography.bodyMedium)
            Text(
              "共 ${state.items.size} 张发票，附件合计 ${formatBytes(state.totalBytes)}",
              style = MaterialTheme.typography.bodyMedium,
            )
            HorizontalDivider()
            Column(
              modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              state.items.forEach { item -> ConfirmItem(item) }
              if (state.notices.isNotEmpty()) {
                HorizontalDivider()
                Text(
                  "提示",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                NoticeLines(state.notices)
              }
            }
          }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("发送 ${state.items.size} 张") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("取消") } },
      )
    is LocalImportState.Sending ->
      AlertDialog(
        onDismissRequest = {},
        title = { Text("正在发送") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("正在发送：${state.currentFile}", style = MaterialTheme.typography.bodyMedium)
            if (state.total > 0) {
              LinearProgressIndicator(
                progress = { state.done.toFloat() / state.total },
                modifier = Modifier.fillMaxWidth(),
              )
            } else {
              LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Text(
              "已完成 ${state.done}/${state.total}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        confirmButton = {},
      )
    is LocalImportState.Result ->
      AlertDialog(
        onDismissRequest = onDismiss,
        title = {
          Text(if (state.failures.isEmpty()) "发送完成" else "部分发票未确认发送")
        },
        text = {
          Column(
            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text("已发送 ${state.sentCount}/${state.total} 张。")
            if (state.sentCount > 0) {
              Text(
                "发送成功后不会直接加入当前列表，请重新扫描 QQ 邮箱收取。",
                style = MaterialTheme.typography.bodyMedium,
              )
            }
            state.failures.forEach { failure ->
              val label =
                when (failure.kind) {
                  LocalImportFailureKind.RETRYABLE -> "未发送"
                  LocalImportFailureKind.PERMANENT -> "无法发送"
                  LocalImportFailureKind.UNKNOWN -> "结果未知"
                }
              Text(
                "${failure.fileName}：$label — ${failure.message}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
        },
        confirmButton = {
          if (state.canRetry) {
            TextButton(onClick = onRetry) { Text("重试未发送") }
          } else {
            TextButton(onClick = onDismiss) { Text("完成") }
          }
        },
        dismissButton = {
          if (state.canRetry) {
            TextButton(onClick = onDismiss) { Text("完成") }
          }
        },
      )
  }
}

@Composable
private fun PreparingDialog(message: String) {
  AlertDialog(
    onDismissRequest = {},
    title = { Text("正在准备导入") },
    text = {
      Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(message)
      }
    },
    confirmButton = {},
  )
}

@Composable
private fun ConfirmItem(item: LocalImportItemView) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(item.fileName, style = MaterialTheme.typography.bodyMedium)
    val fields =
      listOfNotNull(
          item.invoiceNumber?.let { "号码 $it" },
          item.amountCents?.let { "金额 ${formatYuan(it)}" },
          item.displayDate?.let { "日期 $it" },
        )
        .joinToString(" · ")
    if (fields.isNotEmpty()) {
      Text(
        fields,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Text(
      "附件：${item.attachmentNames.joinToString("、")}（${formatBytes(item.sizeBytes)}）",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun NoticeLines(lines: List<String>) {
  lines.take(8).forEach { line ->
    Text(
      "· $line",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.error,
    )
  }
  if (lines.size > 8) {
    Text(
      "另有 ${lines.size - 8} 条提示",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

private fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
  }

private fun formatYuan(cents: Int): String = String.format(Locale.US, "%.2f 元", cents / 100.0)
