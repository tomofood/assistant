package com.example.assistant.ui.reimbursement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.assistant.reimbursement.ReimbursementRecord
import androidx.compose.material.icons.automirrored.outlined.List
import com.example.assistant.ui.components.AppEditDialog
import com.example.assistant.ui.components.CloudBackupDialog
import com.example.assistant.ui.format.amountLabel
import com.example.assistant.ui.format.dateLabel
import com.example.assistant.ui.theme.Dimens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReimbursementEditDialog(
  record: ReimbursementRecord,
  categoryOptions: List<String>,
  onDismiss: () -> Unit,
  onAddCategory: (String) -> String?,
  onSave: (category: String, note: String) -> Unit,
) {
  var category by remember(record.key) { mutableStateOf(record.category) }
  var note by remember(record.key) { mutableStateOf(record.note) }
  var menuExpanded by remember { mutableStateOf(false) }
  var showCustom by remember { mutableStateOf(false) }

  AppEditDialog(
    onDismiss = onDismiss,
    header = { Text("编辑报销信息", style = MaterialTheme.typography.titleMedium) },
  ) {
        ReadOnlyField("日期", dateLabel(record.date))
        ReadOnlyField("项目", record.project ?: "未识别")
        ReadOnlyField("金额", amountLabel(record.amountCents))

        ExposedDropdownMenuBox(
          expanded = menuExpanded,
          onExpandedChange = { menuExpanded = it },
        ) {
          OutlinedTextField(
            value = category,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("种类") },
            textStyle = MaterialTheme.typography.bodyMedium,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuExpanded) },
            modifier =
              Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().heightIn(min = 56.dp),
          )
          ExposedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
          ) {
            categoryOptions.forEach { option ->
              DropdownMenuItem(
                text = { Text(option) },
                onClick = {
                  category = option
                  menuExpanded = false
                },
              )
            }
            HorizontalDivider()
            DropdownMenuItem(
              text = { Text("自定义…") },
              onClick = {
                menuExpanded = false
                showCustom = true
              },
            )
          }
        }

        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          singleLine = true,
          label = { Text("备注") },
          textStyle = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(onClick = onDismiss) { Text("取消") }
          Spacer(Modifier.width(Dimens.xs))
          Button(onClick = { onSave(category, note) }) { Text("保存") }
        }
  }

  if (showCustom) {
    CustomCategoryDialog(
      onDismiss = { showCustom = false },
      onConfirm = { name ->
        val added = onAddCategory(name)
        if (added != null) category = added
        showCustom = false
      },
    )
  }
}

@Composable
private fun ReadOnlyField(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      modifier = Modifier.width(56.dp),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(value, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
  }
}

/** 自定义种类的小输入框；新增后自动选中，无删除入口。 */
@Composable
private fun CustomCategoryDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
  var text by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("自定义种类") },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        placeholder = { Text("种类名称") },
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("确定") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  )
}

// ------------------------------------------------------------------ 列表

// ------------------------------------------------------------------ 云备份

@Composable
internal fun BackupDialog(
  state: ReimbursementListUiState,
  onBackup: () -> Unit,
  onRestore: () -> Unit,
  onDismiss: () -> Unit,
) {
  CloudBackupDialog(
    configured = state.backupConfigured,
    countLine = "本地共 ${state.records.size} 条报销记录。",
    unconfiguredText = "未配置 OSS。请先在「工作记录」模块填写 Endpoint / Bucket / ID / Secret。",
    busy = state.backupBusy,
    message = state.backupMessage,
    onBackup = onBackup,
    onRestore = onRestore,
    onDismiss = onDismiss,
  )
}