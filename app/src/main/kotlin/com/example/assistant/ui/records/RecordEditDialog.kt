package com.example.assistant.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.automirrored.outlined.List
import com.example.assistant.ui.components.AppDatePickerDialog
import com.example.assistant.ui.components.AppEditDialog
import com.example.assistant.ui.format.dateLabel
import com.example.assistant.ui.theme.Dimens
import com.example.assistant.records.LocationSuggestion

/** 下拉候选；[badge] 非空时在名称右侧显示（地点用「该企业」）。 */
private data class Suggestion(val value: String, val badge: String? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecordEditDialog(
  draft: RecordDraft,
  categoryOptions: List<String>,
  companyOptions: List<String>,
  locationOptions: List<LocationSuggestion>,
  reasonOptions: List<String>,
  onDraft: ((RecordDraft) -> RecordDraft) -> Unit,
  onDismiss: () -> Unit,
  onSave: () -> Unit,
) {
  var showDatePicker by remember { mutableStateOf(false) }
  var showCustomReason by remember { mutableStateOf(false) }

  AppEditDialog(
    onDismiss = onDismiss,
    header = {
      Text(
        if (draft.id == null) "新增工作记录" else "编辑工作记录",
        style = MaterialTheme.typography.titleMedium,
      )
    },
  ) {
        DropdownField(
          label = "日期",
          value = dateLabel(draft.date),
          options = emptyList(),
          onSelect = {},
          onClickOverride = { showDatePicker = true },
        )

        AutocompleteField(
          label = "企业名称",
          value = draft.company,
          options = companyOptions.map { Suggestion(it) },
          onChange = { value -> onDraft { it.copy(company = value) } },
        )

        AutocompleteField(
          label = "地点",
          value = draft.location,
          options =
            locationOptions.map { Suggestion(it.value, if (it.fromCompany) "该企业" else null) },
          onChange = { value -> onDraft { it.copy(location = value) } },
        )

        DropdownField(
          label = "报告类别",
          value = draft.category,
          options = categoryOptions,
          onSelect = { value -> onDraft { it.copy(category = value) } },
        )

        DropdownField(
          label = "事由",
          value = draft.reason,
          options = reasonOptions,
          onSelect = { value -> onDraft { it.copy(reason = value) } },
          customEntry = { showCustomReason = true },
        )

        OutlinedTextField(
          value = draft.feeText,
          onValueChange = { value -> onDraft { it.copy(feeText = value, error = null) } },
          singleLine = true,
          prefix = { Text("¥") },
          placeholder = { Text("0") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
          value = draft.note,
          onValueChange = { value -> onDraft { it.copy(note = value) } },
          singleLine = true,
          placeholder = { Text("备注") },
          modifier = Modifier.fillMaxWidth(),
        )

        draft.error?.let { error ->
          Text(
            error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(onClick = onDismiss) { Text("取消") }
          Spacer(Modifier.width(Dimens.xs))
          Button(onClick = onSave) { Text("保存") }
        }
  }

  if (showDatePicker) {
    AppDatePickerDialog(
      initial = draft.date,
      onDismiss = { showDatePicker = false },
      onConfirm = { date ->
        onDraft { it.copy(date = date) }
        showDatePicker = false
      },
    )
  }

  if (showCustomReason) {
    CustomReasonDialog(
      onDismiss = { showCustomReason = false },
      onConfirm = { reason ->
        onDraft { it.copy(reason = reason) }
        showCustomReason = false
      },
    )
  }
}

/**
 * 只读下拉框：外形与 [AutocompleteField] 完全一致（OutlinedTextField + 浮动标签 + 尾部箭头）。
 *
 * [onClickOverride] 用于日期这种改走日期选择器的字段；[customEntry] 在列表末尾追加「自定义…」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DropdownField(
  label: String,
  value: String,
  options: List<String>,
  onSelect: (String) -> Unit,
  onClickOverride: (() -> Unit)? = null,
  customEntry: (() -> Unit)? = null,
) {
  var expanded by remember { mutableStateOf(false) }
  ExposedDropdownMenuBox(
    expanded = expanded,
    onExpandedChange = { next ->
      if (onClickOverride != null) onClickOverride() else expanded = next
    },
  ) {
    OutlinedTextField(
      value = value,
      onValueChange = {},
      readOnly = true,
      singleLine = true,
      label = { Text(label) },
      trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
      modifier =
        Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().heightIn(min = 56.dp),
    )
    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      options.forEach { option ->
        DropdownMenuItem(
          text = { Text(option) },
          onClick = {
            onSelect(option)
            expanded = false
          },
        )
      }
      if (customEntry != null) {
        HorizontalDivider()
        DropdownMenuItem(
          text = { Text("自定义…") },
          onClick = {
            expanded = false
            customEntry()
          },
        )
      }
    }
  }
}

/**
 * 文本输入 + 候选下拉：打字即时过滤（忽略大小写），点候选回填。
 *
 * 企业名称与地点共用这一个实现；地点候选带「该企业」徽章（由 [Suggestion.badge] 传入）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutocompleteField(
  label: String,
  value: String,
  options: List<Suggestion>,
  onChange: (String) -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  val query = value.trim()
  val filtered =
    remember(query, options) {
      options
        .filter { query.isEmpty() || it.value.contains(query, ignoreCase = true) }
        .distinctBy { it.value.lowercase() }
        .take(8)
    }

  ExposedDropdownMenuBox(
    expanded = expanded && filtered.isNotEmpty(),
    onExpandedChange = { expanded = it },
  ) {
    OutlinedTextField(
      value = value,
      onValueChange = {
        onChange(it)
        expanded = true
      },
      label = { Text(label) },
      singleLine = true,
      trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
      modifier =
        Modifier.menuAnchor(MenuAnchorType.PrimaryEditable).fillMaxWidth().heightIn(min = 56.dp),
    )
    ExposedDropdownMenu(
      expanded = expanded && filtered.isNotEmpty(),
      onDismissRequest = { expanded = false },
    ) {
      filtered.forEach { option ->
        DropdownMenuItem(
          text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(
                option.value,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              option.badge?.let { badge ->
                Spacer(Modifier.width(Dimens.xs))
                Text(
                  badge,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
            }
          },
          onClick = {
            onChange(option.value)
            expanded = false
          },
        )
      }
    }
  }
}

@Composable
private fun CustomReasonDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
  var text by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("自定义事由") },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        placeholder = { Text("事由名称") },
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) {
        Text("确定")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  )
}