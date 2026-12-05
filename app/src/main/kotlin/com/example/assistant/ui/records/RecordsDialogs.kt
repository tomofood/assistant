package com.example.assistant.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.automirrored.outlined.List
import com.example.assistant.ui.components.CloudBackupDialog
import com.example.assistant.ui.theme.Dimens
import com.example.assistant.records.ExportTemplate

@Composable
internal fun TemplatePickerDialog(
  templates: List<ExportTemplate>,
  onSelect: (ExportTemplate) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("选择导出模板") },
    text = {
      Column(
        modifier =
          Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        templates.forEachIndexed { index, template ->
          TextButton(
            onClick = { onSelect(template) },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = Dimens.xs),
          ) {
            Text(
              "${index + 1}. ${template.name}（${template.columns.size} 列）",
              modifier = Modifier.weight(1f),
              textAlign = TextAlign.Start,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  )
}

@Composable
internal fun RecordsBackupDialog(
  state: RecordsUiState,
  onBackup: () -> Unit,
  onRestore: () -> Unit,
  onDismiss: () -> Unit,
) {
  CloudBackupDialog(
    configured = state.backupConfigured,
    countLine = "本地共 ${state.records.size} 条工作记录。",
    unconfiguredText = "未配置 OSS。请先在「设置」页填写 Endpoint / Bucket / ID / Secret。",
    busy = state.backupBusy,
    message = state.backupMessage,
    onBackup = onBackup,
    onRestore = onRestore,
    onDismiss = onDismiss,
  )
}