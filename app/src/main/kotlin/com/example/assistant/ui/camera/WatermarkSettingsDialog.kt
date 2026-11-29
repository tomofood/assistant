package com.example.assistant.ui.camera

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.assistant.camera.WatermarkBackdrop
import com.example.assistant.camera.WatermarkColor
import com.example.assistant.camera.WatermarkDateFormat
import com.example.assistant.camera.WatermarkDateMode
import com.example.assistant.camera.WatermarkFontSize
import com.example.assistant.camera.WatermarkPosition
import com.example.assistant.camera.WatermarkSettings
import com.example.assistant.ui.components.AppDatePickerDialog
import com.example.assistant.ui.theme.Dimens
import java.time.LocalDate

/**
 * 水印设置弹窗：显示项、标题/日期/地点、位置、字号、颜色、底色。
 *
 * 编辑的是本地草稿，点「完成」才写回并落盘；点「取消」/关闭不改原值。
 * 必填项为空时不阻止保存（否则关不掉弹窗），只在底部提示「拍照前需补全」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatermarkSettingsDialog(
  settings: WatermarkSettings,
  onDismiss: () -> Unit,
  onSave: (WatermarkSettings) -> Unit,
  today: LocalDate = LocalDate.now(),
) {
  var draft by remember(settings) { mutableStateOf(settings) }
  var pickingDate by remember { mutableStateOf(false) }
  val hint = draft.validate(today)

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Box(
      modifier = Modifier.fillMaxSize().padding(horizontal = Dimens.md, vertical = Dimens.lg),
      contentAlignment = Alignment.Center,
    ) {
      Surface(
        modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).heightIn(max = 640.dp),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 6.dp,
      ) {
        Column {
          Row(
            modifier = Modifier.fillMaxWidth().padding(start = Dimens.md, end = Dimens.xs, top = Dimens.sm),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("水印设置", style = MaterialTheme.typography.titleMedium)
              Text(
                "标题、地点显示时不能为空；经纬度取不到时自动隐藏",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            IconButton(onClick = onDismiss) {
              Icon(Icons.Filled.Close, contentDescription = "关闭")
            }
          }

          LazyColumn(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = Dimens.md, vertical = Dimens.xs),
            verticalArrangement = Arrangement.spacedBy(Dimens.xs),
          ) {
            item { SectionTitle("显示项") }
            item {
              SwitchRow("显示标题", draft.showTitle) {
                draft = draft.copy(showTitle = it)
              }
            }
            item {
              OutlinedTextField(
                value = draft.title,
                onValueChange = { draft = draft.copy(title = it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("标题（显示时必填）") },
                enabled = draft.showTitle,
                singleLine = true,
              )
            }
            item {
              SwitchRow("显示日期", draft.showDate) {
                draft = draft.copy(showDate = it)
              }
            }
            if (draft.showDate) {
              item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  WatermarkDateMode.entries.forEach { mode ->
                    FilterChip(
                      selected = draft.dateMode == mode,
                      onClick = { draft = draft.copy(dateMode = mode) },
                      label = { Text(mode.label) },
                      modifier = Modifier.padding(end = Dimens.xs),
                    )
                  }
                  Spacer(Modifier.weight(1f))
                  if (draft.dateMode == WatermarkDateMode.FIXED) {
                    TextButton(onClick = { pickingDate = true }) {
                      Text(draft.fixedDate?.toString() ?: "选择日期")
                    }
                  }
                }
              }
              item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.xs)) {
                  WatermarkDateFormat.entries.forEach { format ->
                    FilterChip(
                      selected = draft.dateFormat == format,
                      onClick = { draft = draft.copy(dateFormat = format) },
                      label = { Text(format.label) },
                    )
                  }
                }
              }
            }
            item {
              SwitchRow("显示地点", draft.showLocation) {
                draft = draft.copy(showLocation = it)
              }
            }
            item {
              OutlinedTextField(
                value = draft.location,
                onValueChange = { draft = draft.copy(location = it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("地点（显示时必填）") },
                enabled = draft.showLocation,
                singleLine = true,
              )
            }
            item {
              SwitchRow("显示经纬度", draft.showCoordinates) {
                draft = draft.copy(showCoordinates = it)
              }
            }

            item { HorizontalDivider() }
            item { SectionTitle("布局") }
            item {
              Column(verticalArrangement = Arrangement.spacedBy(Dimens.xs)) {
                WatermarkPosition.entries.chunked(3).forEach { row ->
                  Row(horizontalArrangement = Arrangement.spacedBy(Dimens.xs)) {
                    row.forEach { position ->
                      FilterChip(
                        selected = draft.position == position,
                        onClick = { draft = draft.copy(position = position) },
                        label = { Text(position.label) },
                      )
                    }
                  }
                }
              }
            }
            item {
              Text("字号", style = MaterialTheme.typography.labelLarge)
              FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.xs)) {
                WatermarkFontSize.entries.forEach { size ->
                  FilterChip(
                    selected = draft.fontSize == size,
                    onClick = { draft = draft.copy(fontSize = size) },
                    label = { Text(size.label) },
                  )
                }
              }
            }
            item {
              Text("颜色", style = MaterialTheme.typography.labelLarge)
              FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.xs)) {
                WatermarkColor.entries.forEach { color ->
                  FilterChip(
                    selected = draft.color == color,
                    onClick = { draft = draft.copy(color = color) },
                    label = { Text(color.label) },
                  )
                }
              }
            }
            item {
              Text("底色", style = MaterialTheme.typography.labelLarge)
              FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.xs)) {
                WatermarkBackdrop.entries.forEach { backdrop ->
                  FilterChip(
                    selected = draft.backdrop == backdrop,
                    onClick = { draft = draft.copy(backdrop = backdrop) },
                    label = { Text(backdrop.label) },
                  )
                }
              }
            }
            if (hint != null) {
              item {
                Text(
                  "拍照前需补全：$hint",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.error,
                )
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = Dimens.xs),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            TextButton(onClick = onDismiss) { Text("取消") }
            Spacer(Modifier.width(Dimens.xs))
            Button(onClick = { onSave(draft) }) { Text("完成") }
          }
        }
      }
    }
  }

  if (pickingDate) {
    AppDatePickerDialog(
      initial = draft.fixedDate ?: today,
      onDismiss = { pickingDate = false },
      onConfirm = { picked ->
        draft = draft.copy(dateMode = WatermarkDateMode.FIXED, fixedDate = picked)
        pickingDate = false
      },
      title = "水印日期",
    )
  }
}

@Composable
private fun SectionTitle(text: String) {
  Text(text, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Switch(checked = checked, onCheckedChange = onChange)
  }
}
