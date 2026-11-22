package com.example.assistant.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.assistant.ui.theme.Dimens

/**
 * 底部合计条：左侧合计原文，右侧可选状态（金额未识别 / 已筛选）。
 *
 * 报销统计、工作记录与发票首页共用，保证底部条外观一致。
 */
@Composable
fun TotalBar(
  text: String,
  trailing: String? = null,
  trailingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  Surface(tonalElevation = 3.dp) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = Dimens.sm),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text,
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.titleSmall,
      )
      if (trailing != null) {
        Text(
          trailing,
          style = MaterialTheme.typography.labelMedium,
          color = trailingColor,
        )
      }
    }
  }
}
