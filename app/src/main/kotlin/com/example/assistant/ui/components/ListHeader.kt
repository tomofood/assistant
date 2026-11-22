package com.example.assistant.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.assistant.ui.theme.Dimens

/**
 * 列表表头：日期 / 中间列 / 金额。列宽与字号由调用方决定，默认 88dp 与 labelMedium。
 */
@Composable
fun ListHeader(
  middleTitle: String,
  dateTitle: String = "日期",
  amountTitle: String = "金额",
  dateWidth: Dp = Dimens.dateColumn,
  amountWidth: Dp = Dimens.amountColumn,
) {
  Row(modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.rowHorizontal, vertical = Dimens.rowVertical)) {
    Text(
      dateTitle,
      modifier = Modifier.width(dateWidth),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      middleTitle,
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      amountTitle,
      modifier = Modifier.width(amountWidth),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.End,
    )
  }
  HorizontalDivider()
}
