package com.example.assistant.ui.components

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonthCalendarTest {
  @Test
  fun `每月固定 42 格，11 月 1 日是周日则从首格开始`() {
    val cells = monthCellDates(YearMonth.of(2026, 11))
    assertEquals(42, cells.size)
    assertEquals(LocalDate.of(2026, 11, 1), cells.first())
    // 30 天 + 12 个补空
    assertEquals(LocalDate.of(2026, 11, 30), cells[29])
    assertNull(cells[30])
    assertNull(cells[41])
  }

  @Test
  fun `首日周二时前面补两个空位`() {
    val cells = monthCellDates(YearMonth.of(2026, 12))
    assertEquals(42, cells.size)
    assertNull(cells[0])
    assertNull(cells[1])
    assertEquals(LocalDate.of(2026, 12, 1), cells[2])
  }

  @Test
  fun `闰年二月有 29 天`() {
    val cells = monthCellDates(YearMonth.of(2028, 2))
    assertEquals(29, cells.count { it != null })
    assertEquals(LocalDate.of(2028, 2, 29), cells.filterNotNull().last())
  }

  @Test
  fun `以周一为首日时周日排到行尾`() {
    val cells = monthCellDates(YearMonth.of(2026, 11), DayOfWeek.MONDAY)
    assertNull(cells[0])
    assertNull(cells[5])
    assertEquals(LocalDate.of(2026, 11, 1), cells[6])
  }
}
