package com.example.assistant.reimbursement

import com.example.assistant.invoice.CateringKeywords

/**
 * 报销种类的内置三项与自动归类（README §4.11）。
 *
 * 内置项**不可删**；自定义项由后续 UI 追加，历史行原文保留。
 * [guess] 只按项目名做关键词匹配，交通优先于餐饮，都不中落 [OTHER]。
 */
object ReimbursementCategory {
  const val TRANSPORT = "交通运输"
  const val DINING = "餐饮"
  const val OTHER = "其他"

  /** 内置项，顺序固定；导出/下拉都以它为前缀。 */
  val BUILT_IN: List<String> = listOf(TRANSPORT, DINING, OTHER)

  /**
   * 交通运输关键词。覆盖 12306「车票：A-B」、滴滴/客运服务费、出租车与常见出行方式。
   * 必须整体先于 [DINING_KEYWORDS] 判断。
   */
  val TRANSPORT_KEYWORDS: List<String> =
    listOf(
      "车票",
      "铁路",
      "火车",
      "高铁",
      "动车",
      "客运",
      "交通",
      "出租",
      "网约车",
      "打车",
      "滴滴",
      "航空",
      "机票",
      "航班",
      "地铁",
      "公交",
      "过路",
      "通行费",
      "停车",
    )

  /**
   * 餐饮关键词。
   *
   * 直接引用 [CateringKeywords.KEYWORDS]：项目字段兜底与报销种类判定共用一份词表。
   * `配送` 覆盖「*生产生活服务*配送服务费」（外卖配送）；若将来出现物流配送票，
   * 由用户手动改种类，不在自动归类里再细分。
   */
  val DINING_KEYWORDS: List<String> = CateringKeywords.KEYWORDS

  /** 项目名做关键词匹配；交通优先，未命中返回 [OTHER]。 */
  fun guess(project: String?): String {
    val text = project?.trim().orEmpty()
    if (text.isEmpty()) return OTHER
    if (TRANSPORT_KEYWORDS.any { text.contains(it, ignoreCase = true) }) return TRANSPORT
    if (DINING_KEYWORDS.any { text.contains(it, ignoreCase = true) }) return DINING
    return OTHER
  }
}
