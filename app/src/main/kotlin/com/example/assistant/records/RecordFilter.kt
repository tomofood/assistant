package com.example.assistant.records

import java.time.LocalDate
import java.time.YearMonth

/** 工作记录的日期筛选模式（README §4.10）。 */
enum class RecordDateMode {
  ALL,
  THIS_MONTH,
  LAST_MONTH,
  THIS_YEAR,
  LAST_YEAR,
  RANGE,
}

/**
 * 工作记录列表筛选（纯 Kotlin）。
 *
 * - 日期区间两端包含，比较前都是 [LocalDate]，天然按天；「上月」在 1 月归一到上一年 12 月；
 * - 企业 / 地点是子串匹配、忽略大小写；trim 后为空表示不过滤；
 * - 类别 / 事由空集合表示全部；
 * - date 为 null 的行只在 [RecordDateMode.ALL] 下显示，不参与任何日期区间。
 */
data class RecordFilter(
  val dateMode: RecordDateMode = RecordDateMode.ALL,
  val dateFrom: LocalDate? = null,
  val dateTo: LocalDate? = null,
  val companyQuery: String = "",
  val locationQuery: String = "",
  val categories: Set<String> = emptySet(),
  val reasons: Set<String> = emptySet(),
) {
  val isActive: Boolean
    get() = dateMode != RecordDateMode.ALL ||
      companyQuery.isNotBlank() ||
      locationQuery.isNotBlank() ||
      categories.isNotEmpty() ||
      reasons.isNotEmpty()

  fun apply(records: List<WorkRecord>, today: LocalDate): List<WorkRecord> {
    val bounds = dateBounds(today)
    val company = companyQuery.trim()
    val location = locationQuery.trim()
    return records.filter { record ->
      val date = record.date
      val dateOk =
        bounds == null ||
          (date != null && !date.isBefore(bounds.first) && !date.isAfter(bounds.second))
      val companyOk = company.isEmpty() || record.company.contains(company, ignoreCase = true)
      val locationOk = location.isEmpty() || record.location.contains(location, ignoreCase = true)
      val categoryOk = categories.isEmpty() || record.category in categories
      val reasonOk = reasons.isEmpty() || record.reason in reasons
      dateOk && companyOk && locationOk && categoryOk && reasonOk
    }
  }

  /** 筛选栏摘要；无筛选时为「全部」。 */
  fun summary(today: LocalDate): String {
    val parts = mutableListOf<String>()
    when (dateMode) {
      RecordDateMode.ALL -> Unit
      RecordDateMode.THIS_MONTH -> parts += "本月"
      RecordDateMode.LAST_MONTH -> parts += "上月"
      RecordDateMode.THIS_YEAR -> parts += "本年"
      RecordDateMode.LAST_YEAR -> parts += "上年"
      RecordDateMode.RANGE -> {
        val from = dateFrom
        val to = dateTo
        if (from != null && to != null && !from.isAfter(to)) parts += "$from ~ $to"
      }
    }
    if (companyQuery.isNotBlank()) parts += "企业「${companyQuery.trim()}」"
    if (locationQuery.isNotBlank()) parts += "地点「${locationQuery.trim()}」"
    if (categories.isNotEmpty()) parts += "类别：" + categories.sorted().joinToString("、")
    if (reasons.isNotEmpty()) parts += "事由：" + reasons.sorted().joinToString("、")
    return if (parts.isEmpty()) "全部" else parts.joinToString(" · ")
  }

  /** 起止日期边界；ALL 或区间不完整/倒置时为 null。 */
  fun dateBounds(today: LocalDate): Pair<LocalDate, LocalDate>? =
    when (dateMode) {
      RecordDateMode.ALL -> null
      RecordDateMode.THIS_MONTH -> YearMonth.from(today).let { it.atDay(1) to it.atEndOfMonth() }
      RecordDateMode.LAST_MONTH ->
        YearMonth.from(today).minusMonths(1).let { it.atDay(1) to it.atEndOfMonth() }
      RecordDateMode.THIS_YEAR ->
        LocalDate.of(today.year, 1, 1) to LocalDate.of(today.year, 12, 31)
      RecordDateMode.LAST_YEAR -> {
        val year = today.year - 1
        LocalDate.of(year, 1, 1) to LocalDate.of(year, 12, 31)
      }
      RecordDateMode.RANGE -> {
        val from = dateFrom
        val to = dateTo
        if (from == null || to == null || from.isAfter(to)) null else from to to
      }
    }
}

/** 底部合计：条数与费用合计（分）。费用永不为 null，所以没有「未识别」分支。 */
data class RecordTotals(val count: Int, val feeCents: Long) {
  companion object {
    fun of(records: List<WorkRecord>): RecordTotals =
      RecordTotals(count = records.size, feeCents = records.sumOf { it.feeCents.toLong() })
  }
}
