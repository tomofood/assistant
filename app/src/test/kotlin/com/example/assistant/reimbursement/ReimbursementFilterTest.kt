package com.example.assistant.reimbursement

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReimbursementFilterTest {
  private val today = LocalDate.of(2026, 8, 1)

  private fun record(
    key: String,
    date: LocalDate?,
    project: String?,
    category: String = "其他",
    amountCents: Int? = 100,
  ) = ReimbursementRecord(
    key = key,
    invoiceNumber = key.removePrefix("no:"),
    fileName = "a.pdf",
    date = date,
    project = project,
    amountCents = amountCents,
    category = category,
  )

  private val records =
    listOf(
      record("no:1", LocalDate.of(2026, 7, 1), "车票：南昌西-安庆", "交通运输", 1000),
      record("no:2", LocalDate.of(2025, 12, 31), "*生产生活服务*餐饮费", "餐饮", 800),
      record("no:3", null, null, "其他", null),
    )

  @Test
  fun `全部不过滤，null 日期也在列表里`() {
    assertEquals(records, ReimbursementFilter().apply(records, today))
  }

  @Test
  fun `本年与上年按年过滤，null 日期不参与`() {
    val current = ReimbursementFilter(dateMode = ReimbursementDateMode.CURRENT_YEAR)
    val last = ReimbursementFilter(dateMode = ReimbursementDateMode.LAST_YEAR)

    assertEquals(listOf("no:1"), current.apply(records, today).map { it.key })
    assertEquals(listOf("no:2"), last.apply(records, today).map { it.key })
  }

  @Test
  fun `起止日期两端包含，倒置或缺失不过滤`() {
    val range =
      ReimbursementFilter(
        dateMode = ReimbursementDateMode.RANGE,
        dateFrom = LocalDate.of(2026, 7, 1),
        dateTo = LocalDate.of(2026, 7, 1),
      )
    assertEquals(listOf("no:1"), range.apply(records, today).map { it.key })

    val incomplete = ReimbursementFilter(dateMode = ReimbursementDateMode.RANGE, dateFrom = today)
    assertEquals(3, incomplete.apply(records, today).size)
  }

  @Test
  fun `项目子串忽略大小写，空项目不命中`() {
    assertEquals(
      listOf("no:1"),
      ReimbursementFilter(projectQuery = "车票").apply(records, today).map { it.key },
    )
    assertEquals(
      listOf("no:1"),
      ReimbursementFilter(projectQuery = " 南昌西 ").apply(records, today).map { it.key },
    )
    assertTrue(ReimbursementFilter(projectQuery = "不存在的项目").apply(records, today).isEmpty())
  }

  @Test
  fun `种类多选与空集合`() {
    assertEquals(
      listOf("no:2"),
      ReimbursementFilter(categories = setOf("餐饮")).apply(records, today).map { it.key },
    )
    assertEquals(
      listOf("no:1", "no:2"),
      ReimbursementFilter(categories = setOf("交通运输", "餐饮")).apply(records, today).map { it.key },
    )
    assertEquals(3, ReimbursementFilter(categories = emptySet()).apply(records, today).size)
  }

  @Test
  fun `合计跳过 null 金额并单独计数`() {
    val totals = ReimbursementTotals.of(records)

    assertEquals(3, totals.count)
    assertEquals(1800L, totals.totalCents)
    assertEquals(1, totals.missingAmountCount)
  }

  @Test
  fun `摘要按激活条件拼接`() {
    assertEquals("全部", ReimbursementFilter().summary(today))
    assertEquals("本年", ReimbursementFilter(dateMode = ReimbursementDateMode.CURRENT_YEAR).summary(today))
    assertEquals(
      "本年 · 项目「车票」 · 种类：交通运输",
      ReimbursementFilter(
          dateMode = ReimbursementDateMode.CURRENT_YEAR,
          projectQuery = "车票",
          categories = setOf("交通运输"),
        )
        .summary(today),
    )
    assertEquals(
      "2026-06-01 ~ 2026-07-31",
      ReimbursementFilter(
          dateMode = ReimbursementDateMode.RANGE,
          dateFrom = LocalDate.of(2026, 6, 1),
          dateTo = LocalDate.of(2026, 7, 31),
        )
        .summary(today),
    )
  }

  @Test
  fun `isActive 判定`() {
    assertFalse(ReimbursementFilter().isActive)
    assertTrue(ReimbursementFilter(projectQuery = "x").isActive)
    assertTrue(ReimbursementFilter(categories = setOf("其他")).isActive)
    assertTrue(ReimbursementFilter(dateMode = ReimbursementDateMode.LAST_YEAR).isActive)
    assertNull(ReimbursementFilter().dateBounds(today))
  }
}
