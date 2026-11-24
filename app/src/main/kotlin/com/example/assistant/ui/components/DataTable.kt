package com.example.assistant.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.assistant.ui.theme.Dimens

/** 列式列表的一列：标题、固定宽度、对齐方式；表头与数据行共用同一组。 */
data class TableColumn(
  val title: String,
  val width: Dp,
  val align: TextAlign = TextAlign.Start,
)

/**
 * 列式表头。整行横向滑动，[leading] 放勾选框等固定列（表头一般留同宽空位）。
 *
 * 表头与 [TableDataRow] 必须传入同一个 [scrollState]，否则滑动后列会错位。
 */
@Composable
fun TableHeader(
  columns: List<TableColumn>,
  scrollState: ScrollState = rememberScrollState(),
  modifier: Modifier = Modifier,
  leading: @Composable RowScope.() -> Unit = {},
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .heightIn(min = 36.dp)
        .padding(horizontal = Dimens.rowHorizontal, vertical = Dimens.xs),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    leading()
    Row(
      modifier = Modifier.weight(1f).horizontalScroll(scrollState),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      columns.forEach { column ->
        Text(
          column.title,
          modifier = Modifier.width(column.width).padding(end = Dimens.sm),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = column.align,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
  HorizontalDivider()
}

/**
 * 列式数据行。[values] 必须与 [columns] 等长且顺序一致；
 * 单元格单行显示，超出省略，点整行触发 [onClick]。
 */
@Composable
fun TableDataRow(
  columns: List<TableColumn>,
  values: List<String>,
  scrollState: ScrollState,
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
  leading: @Composable RowScope.() -> Unit = {},
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .heightIn(min = Dimens.tableRowHeight)
        .clickable(enabled = onClick != null) { onClick?.invoke() }
        .padding(horizontal = Dimens.rowHorizontal, vertical = Dimens.rowVertical),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    leading()
    Row(
      modifier = Modifier.weight(1f).horizontalScroll(scrollState),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      columns.forEachIndexed { index, column ->
        Text(
          values.getOrElse(index) { "" },
          modifier = Modifier.width(column.width).padding(end = Dimens.sm),
          style = MaterialTheme.typography.bodyMedium,
          textAlign = column.align,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
  HorizontalDivider()
}