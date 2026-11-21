package com.example.assistant.records

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordFilterTest {
  private val today = LocalDate.of(2026, 11, 21)

  private fun record(
    id: Long,
    date: LocalDate? = today,
    company: String = "甲公司",
    location: String = "现场",
    category: String = RecordCategory.REPORT,
    reason: String = RecordReason.PHOTO,
    feeCents: Int = 10000,
  ) = WorkRecord(
    id = id,
    date = date,
    company = company,
    location = location,
    category = category,
    reason = reason,
    feeCents = feeCents,
  )

  private val records =
    listOf(
      record(1, LocalDate.of(2026, 11, 20)),
      record(2, LocalDate.of(2026, 10, 31), category = RecordCategory.BOOK, reason = "评审会"),
      record(3, LocalDate.of(2025, 12, 1), company = "乙公司", location = "厂区"),
      record(4, LocalDate.of(2025, 11, 30), company = "乙公司", reason = "自定义事由"),
      record(5, null, company = "丙公司", feeCents = 0),
    )

  @Test
  fun `全部返回所有行含日期为空`() {
    assertEquals(5, RecordFilter().apply(records, today).size)
    assertFalse(RecordFilter().isActive)
    assertEquals("全部", RecordFilter().summary(today))
  }

  @Test
  fun `本月与上月边界`() {
    val thisMonth = RecordFilter(dateMode = RecordDateMode.THIS_MONTH).apply(records, today)
    assertEquals(listOf(1L), thisMonth.map { it.id })

    val lastMonth = RecordFilter(dateMode = RecordDateMode.LAST_MONTH).apply(records, today)
    assertEquals(listOf(2L), lastMonth.map { it.id })
  }

  @Test
  fun `一月时上月归一到上一年十二月`() {
    val january = LocalDate.of(2026, 1, 15)
    val filter = RecordFilter(dateMode = RecordDateMode.LAST_MONTH)
    assertEquals(
      LocalDate.of(2025, 12, 1) to LocalDate.of(2025, 12, 31),
      filter.dateBounds(january),
    )
    assertEquals(listOf(3L), filter.apply(records, january).map { it.id })
  }

  @Test
  fun `本年与上年`() {
    assertEquals(
      listOf(1L, 2L),
      RecordFilter(dateMode = RecordDateMode.THIS_YEAR).apply(records, today).map { it.id },
    )
    assertEquals(
      listOf(3L, 4L),
      RecordFilter(dateMode = RecordDateMode.LAST_YEAR).apply(records, today).map { it.id },
    )
  }

  @Test
  fun `区间两端包含且不完整区间不过滤`() {
    val ranged =
      RecordFilter(
        dateMode = RecordDateMode.RANGE,
        dateFrom = LocalDate.of(2025, 12, 1),
        dateTo = LocalDate.of(2026, 10, 31),
      )
    assertEquals(listOf(2L, 3L), ranged.apply(records, today).map { it.id })

    val incomplete =
      RecordFilter(dateMode = RecordDateMode.RANGE, dateFrom = LocalDate.of(2026, 1, 1))
    assertEquals(5, incomplete.apply(records, today).size)

    val reversed =
      RecordFilter(
        dateMode = RecordDateMode.RANGE,
        dateFrom = LocalDate.of(2026, 10, 1),
        dateTo = LocalDate.of(2026, 9, 1),
      )
    assertEquals(5, reversed.apply(records, today).size)
  }

  @Test
  fun `企业与地点子串忽略大小写并 trim`() {
    val byCompany = RecordFilter(companyQuery = " 乙公 ").apply(records, today)
    assertEquals(listOf(3L, 4L), byCompany.map { it.id })

    val byLocation = RecordFilter(locationQuery = "厂").apply(records, today)
    assertEquals(listOf(3L), byLocation.map { it.id })

    assertTrue(RecordFilter(companyQuery = "乙").isActive)
  }

  @Test
  fun `类别与事由多选`() {
    val byCategory =
      RecordFilter(categories = setOf(RecordCategory.BOOK)).apply(records, today)
    assertEquals(listOf(2L), byCategory.map { it.id })

    val byReason = RecordFilter(reasons = setOf("评审会", "自定义事由")).apply(records, today)
    assertEquals(listOf(2L, 4L), byReason.map { it.id })
  }

  @Test
  fun `摘要按筛选内容拼接`() {
    val summary =
      RecordFilter(
        dateMode = RecordDateMode.THIS_YEAR,
        companyQuery = "甲",
        categories = setOf(RecordCategory.REPORT),
        reasons = setOf("拍照"),
      ).summary(today)
    assertEquals("本年 · 企业「甲」 · 类别：报告表 · 事由：拍照", summary)
  }

  @Test
  fun `合计按分累加且计数只算可见行`() {
    val totals = RecordTotals.of(RecordFilter(dateMode = RecordDateMode.THIS_YEAR).apply(records, today))
    assertEquals(2, totals.count)
    assertEquals(20000L, totals.feeCents)
  }
}
