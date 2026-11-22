package com.example.assistant.records

import kotlinx.serialization.Serializable

/** 字段类型（备份 JSON 中使用大写枚举名）。 */
@Serializable
enum class RecordFieldType {
  DATE,
  TEXT,
  ENUM,
  MONEY,
}

/**
 * 工作记录字段定义；`extras` 的自定义字段也用它描述。
 *
 * 内置七项由 [RecordFields.BUILT_IN] 提供。**自定义字段功能已取消**：`builtIn=false` 仅为
 * 兼容旧备份 JSON 的读取保留，不再提供新增/编辑入口，也不要实现自定义字段 UI。
 */
@Serializable
data class RecordFieldDefinition(
  val id: String,
  val label: String,
  val type: RecordFieldType,
  /** 兼容旧备份：内置项为 true；自定义字段已取消，不再产生 false 项。 */
  val builtIn: Boolean = true,
  val options: List<String> = emptyList(),
)

/** 工作记录内置字段的稳定 id / 标签 / 类型。 */
object RecordFields {
  const val DATE = "date"
  const val COMPANY = "company"
  const val LOCATION = "location"
  const val CATEGORY = "category"
  const val REASON = "reason"
  const val FEE_CENTS = "feeCents"
  const val NOTE = "note"

  val BUILT_IN: List<RecordFieldDefinition> =
    listOf(
      RecordFieldDefinition(DATE, "日期", RecordFieldType.DATE),
      RecordFieldDefinition(COMPANY, "企业名称", RecordFieldType.TEXT),
      RecordFieldDefinition(LOCATION, "地点", RecordFieldType.TEXT),
      RecordFieldDefinition(
        CATEGORY,
        "报告类别",
        RecordFieldType.ENUM,
        options = RecordCategory.BUILT_IN,
      ),
      RecordFieldDefinition(REASON, "事由", RecordFieldType.TEXT),
      RecordFieldDefinition(FEE_CENTS, "费用", RecordFieldType.MONEY),
      RecordFieldDefinition(NOTE, "备注", RecordFieldType.TEXT),
    )
}
