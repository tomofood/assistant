package com.example.assistant.invoice

/**
 * 餐饮票关键词（README §4.5.3）。
 *
 * **唯一词表**：报销统计的种类自动归类（`ReimbursementCategory.DINING_KEYWORDS`）与
 * 项目字段兜底（[InvoiceSummaryParser.resolveProject]）都引用这里，避免两处口径漂移。
 *
 * 词表偏保守：只收能明确指向餐饮/食品的词，不用「服务」「消费」这类通用词。
 */
object CateringKeywords {
  val KEYWORDS: List<String> = listOf("餐饮", "餐费", "食品", "外卖", "配送")

  /**
   * 任一文本命中关键词即视为餐饮票；空串与 null 直接跳过。
   *
   * 项目字段为空时用销售方与文件名判定——此时项目名本身没有内容可匹配。
   */
  fun matches(vararg texts: String?): Boolean =
    texts.any { text ->
      !text.isNullOrBlank() && KEYWORDS.any { keyword -> text.contains(keyword, ignoreCase = true) }
    }
}
