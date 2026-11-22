package com.example.assistant.ui.theme

import androidx.compose.ui.unit.dp

/** 统一间距与列表列宽；新代码只引用 token，不再散落 dp 字面量。 */
object Dimens {
  val xs = 8.dp
  val sm = 12.dp
  val md = 16.dp
  val lg = 24.dp

  /** 列表行内边距：左右 12、上下 8。 */
  val rowHorizontal = 12.dp
  val rowVertical = 8.dp

  /** 列表列宽：日期与金额统一 88dp。 */
  val dateColumn = 88.dp
  val amountColumn = 88.dp

  /** 勾选框占位（含 4dp 间隔）。 */
  val checkboxSlot = 48.dp
}
