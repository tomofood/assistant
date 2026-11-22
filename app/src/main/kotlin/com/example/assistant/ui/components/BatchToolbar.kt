package com.example.assistant.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.assistant.ui.theme.Dimens

/**
 * 批量选择工具栏：已选数量 / 全选 / 全不选 / 导出所选 / 删除所选。
 *
 * 报销统计与工作记录共用；[message] 是操作后的提示，[exporting] / [deleting] 控制忙碌态。
 */
@Composable
fun BatchToolbar(
  selectedCount: Int,
  exporting: Boolean,
  deleting: Boolean,
  message: String?,
  onSelectAll: () -> Unit,
  onClear: () -> Unit,
  onExport: () -> Unit,
  onDelete: () -> Unit,
) {
  val canAct = selectedCount > 0
  Surface(tonalElevation = 2.dp) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.rowHorizontal, vertical = 2.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          "已选 $selectedCount 条",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.titleSmall,
        )
        TextButton(onClick = onSelectAll) { Text("全选") }
        TextButton(onClick = onClear) { Text("全不选") }
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onExport, enabled = canAct && !exporting) {
          ButtonIcon(Icons.Outlined.KeyboardArrowDown)
          Text(if (exporting) "导出中…" else "导出所选")
        }
        TextButton(onClick = onDelete, enabled = canAct && !deleting) {
          ButtonIcon(Icons.Outlined.Delete, tint = MaterialTheme.colorScheme.error)
          Text("删除所选", color = MaterialTheme.colorScheme.error)
        }
      }
      message?.let { text ->
        Text(
          text,
          modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}
