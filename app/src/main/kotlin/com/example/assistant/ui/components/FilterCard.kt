package com.example.assistant.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.assistant.ui.theme.Dimens

/**
 * 可折叠筛选卡：头部显示筛选状态与摘要，点整行展开/收起；筛选内容由 [content] 提供。
 *
 * 报销统计与工作记录共用，外观与原内联实现一致（12/8 外边距、16/14 头部内边距）。
 */
@Composable
fun FilterCard(
  filterActive: Boolean,
  summary: String,
  expanded: Boolean,
  onToggle: () -> Unit,
  onReset: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.rowHorizontal, vertical = Dimens.rowVertical)) {
    Column {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = Dimens.md, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.xs),
      ) {
        Text(
          if (filterActive) "筛选中" else "全部",
          style = MaterialTheme.typography.titleSmall,
          color =
            if (filterActive) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
        )
        Text(
          summary,
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (filterActive && onReset != null) {
          TextButton(onClick = onReset) { Text("清除筛选") }
        }
        Text(
          if (expanded) "收起" else "展开",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }

      AnimatedVisibility(visible = expanded) {
        Column(
          modifier =
            Modifier.heightIn(max = 360.dp)
              .verticalScroll(rememberScrollState())
              .padding(start = Dimens.md, end = Dimens.md, bottom = Dimens.sm),
          verticalArrangement = Arrangement.spacedBy(Dimens.xs),
          content = content,
        )
      }
    }
  }
}
