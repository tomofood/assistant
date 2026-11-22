package com.example.assistant.records

import java.time.LocalDate

/**
 * 工作记录的一行（README §4.10）。
 *
 * 七个内置字段：日期 / 企业名称 / 地点 / 报告类别 / 事由 / 费用 / 备注。
 * [feeCents] 一律整数分；[extras] 仅为兼容旧备份保留，**自定义字段功能已取消**（不再提供 UI，也不要实现）。
 *
 * @property id Room 自增主键；0 表示还没入库。
 * @property date 读不出的坏日期为 null，**不填今天**。
 * @property category 内置「报告书 / 报告表」，默认 [RecordCategory.REPORT]。
 * @property reason 内置五项 + 自定义原文。
 */
data class WorkRecord(
  val id: Long = 0L,
  val date: LocalDate?,
  val company: String = "",
  val location: String = "",
  val category: String = RecordCategory.REPORT,
  val reason: String = RecordReason.PHOTO,
  val feeCents: Int = 0,
  val note: String = "",
  val extras: Map<String, String> = emptyMap(),
)

/** 报告类别的两个内置选项；顺序固定，不可增删。 */
object RecordCategory {
  const val BOOK = "报告书"
  const val REPORT = "报告表"

  val BUILT_IN: List<String> = listOf(BOOK, REPORT)

  /** 空值或未知值一律落回「报告表」，不新增类别。 */
  fun normalize(raw: String?): String {
    val value = raw?.trim().orEmpty()
    return if (value in BUILT_IN) value else REPORT
  }
}

/** 事由的内置选项；用户可另加自定义事由（原文保存，不在此列表里）。 */
object RecordReason {
  const val PHOTO = "拍照"

  val PRESETS: List<String> = listOf("拍照", "送审", "评审会", "审核", "审核通过")
}
