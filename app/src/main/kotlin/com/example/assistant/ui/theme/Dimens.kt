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

  /** 表头与数据行统一行高；单元格单行省略。 */
  val tableRowHeight = 44.dp

  // 列式列表的固定列宽：整行一起横向滑动，表头与数据行共用同一组数值。
  // 单元格右侧留 12dp 列间距，所以列宽 = 文本需要的宽度 + 12。
  val columnDate = 120.dp
  val columnCompany = 156.dp
  val columnLocation = 112.dp
  val columnCategory = 84.dp
  val columnReason = 88.dp
  val columnProject = 168.dp
  val columnKind = 100.dp
  val columnNote = 168.dp
  val columnNoteShort = 116.dp
}