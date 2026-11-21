package com.example.assistant.reimbursement

import java.time.LocalDate

/** 报销列表的日期筛选模式。 */
enum class ReimbursementDateMode {
  ALL,
  CURRENT_YEAR,
  LAST_YEAR,
  RANGE,
}

/**
 * 报销列表筛选条件（纯 Kotlin）。
 *
 * 空项目关键词表示不过滤；[categories] 为空表示全部种类。
 * 日期过滤时 `date == null` 的行不参与「本年/上年/起止日期」，只在 [ReimbursementDateMode.ALL] 下显示。
 */
data class ReimbursementFilter(
  val dateMode: ReimbursementDateMode = ReimbursementDateMode.ALL,
  val dateFrom: LocalDate? = null,
  val dateTo: LocalDate? = null,
  val projectQuery: String = "",
  val categories: Set<String> = emptySet(),
) {
  val isActive: Boolean
    get() = dateMode != ReimbursementDateMode.ALL ||
      projectQuery.isNotBlank() ||
      categories.isNotEmpty()

  fun apply(records: List<ReimbursementRecord>, today: LocalDate): List<ReimbursementRecord> {
    val bounds = dateBounds(today)
    val query = projectQuery.trim()
    return records.filter { record ->
      val dateOk =
        bounds == null ||
          (record.date != null &&
            !record.date.isBefore(bounds.first) &&
            !record.date.isAfter(bounds.second))
      val projectOk =
        query.isEmpty() || record.project?.contains(query, ignoreCase = true) == true
      val categoryOk = categories.isEmpty() || record.category in categories
      dateOk && projectOk && categoryOk
    }
  }

  /** 折叠头部的摘要；无筛选时为「全部」。 */
  fun summary(today: LocalDate): String {
    val parts = mutableListOf<String>()
    when (dateMode) {
      ReimbursementDateMode.ALL -> Unit
      ReimbursementDateMode.CURRENT_YEAR -> parts += "本年"
      ReimbursementDateMode.LAST_YEAR -> parts += "上年"
      ReimbursementDateMode.RANGE -> {
        val from = dateFrom
        val to = dateTo
        if (from != null && to != null && !from.isAfter(to)) parts += "$from ~ $to"
      }
    }
    val query = projectQuery.trim()
    if (query.isNotEmpty()) parts += "项目「$query」"
    if (categories.isNotEmpty()) parts += "种类：" + categories.sorted().joinToString("、")
    return if (parts.isEmpty()) "全部" else parts.joinToString(" · ")
  }

  /** 起止日期的有效边界；ALL 或区间不完整/倒置时为 null。 */
  fun dateBounds(today: LocalDate): Pair<LocalDate, LocalDate>? =
    when (dateMode) {
      ReimbursementDateMode.ALL -> null
      ReimbursementDateMode.CURRENT_YEAR ->
        LocalDate.of(today.year, 1, 1) to LocalDate.of(today.year, 12, 31)
      ReimbursementDateMode.LAST_YEAR -> {
        val year = today.year - 1
        LocalDate.of(year, 1, 1) to LocalDate.of(year, 12, 31)
      }
      ReimbursementDateMode.RANGE -> {
        val from = dateFrom
        val to = dateTo
        if (from == null || to == null || from.isAfter(to)) null else from to to
      }
    }
}

/** 列表底部的合计。金额为 null 的票不计入 [totalCents]，单独用 [missingAmountCount] 标注。 */
data class ReimbursementTotals(
  val count: Int,
  val totalCents: Long,
  val missingAmountCount: Int,
) {
  companion object {
    fun of(records: List<ReimbursementRecord>): ReimbursementTotals =
      ReimbursementTotals(
        count = records.size,
        totalCents = records.sumOf { it.amountCents?.toLong() ?: 0L },
        missingAmountCount = records.count { it.amountCents == null },
      )
  }
}
