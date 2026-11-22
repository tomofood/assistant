package com.example.assistant.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.assistant.ui.theme.Dimens

/**
 * 报销 / 工作记录 / 发票列表共用的行：勾选框 + 日期 88dp + 中间内容 + 金额 88dp。
 *
 * 行内边距统一 12/8；[content] 负责可变高度的多行内容（工作记录的备注就是走这里）。
 */
@Composable
fun RecordRow(
  date: String,
  amountText: String,
  selected: Boolean,
  batchMode: Boolean,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier,
  rowClick: (() -> Unit)? = null,
  dateWidth: Dp = Dimens.dateColumn,
  amountWidth: Dp = Dimens.amountColumn,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .clickable(enabled = rowClick != null) { rowClick?.invoke() }
          .padding(horizontal = Dimens.rowHorizontal, vertical = Dimens.rowVertical),
      verticalAlignment = Alignment.Top,
    ) {
      if (batchMode) {
        Checkbox(checked = selected, onCheckedChange = { onToggle() })
        Spacer(Modifier.width(4.dp))
      }
      Text(
        date,
        modifier = Modifier.width(dateWidth),
        style = MaterialTheme.typography.bodySmall,
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        content()
      }
      Spacer(Modifier.width(Dimens.xs))
      Text(
        amountText,
        modifier = Modifier.width(amountWidth),
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.End,
      )
    }
    HorizontalDivider()
  }
}
