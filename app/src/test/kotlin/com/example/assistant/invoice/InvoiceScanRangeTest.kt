package com.example.assistant.invoice

import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceScanRangeTest {
  private val today = LocalDate.of(2026, 11, 18)

  @Test
  fun `起止日期两端都包含`() {
    val range = InvoiceScanRange.Between(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30))

    assertTrue(range.includes(LocalDate.of(2026, 6, 1), today))
    assertTrue(range.includes(LocalDate.of(2026, 6, 30), today))
    assertFalse(range.includes(LocalDate.of(2026, 5, 31), today))
    assertFalse(range.includes(LocalDate.of(2026, 7, 1), today))
  }

  @Test
  fun `近五天包含今天与向前第四天`() {
    assertTrue(InvoiceScanRange.Last5Days.includes(today, today))
    assertTrue(InvoiceScanRange.Last5Days.includes(today.minusDays(4), today))
    assertFalse(InvoiceScanRange.Last5Days.includes(today.minusDays(5), today))
  }

  @Test
  fun `近七天包含今天与向前第六天`() {
    assertTrue(InvoiceScanRange.Last7Days.includes(today, today))
    assertTrue(InvoiceScanRange.Last7Days.includes(today.minusDays(6), today))
    assertFalse(InvoiceScanRange.Last7Days.includes(today.minusDays(7), today))
  }

  @Test(expected = IllegalArgumentException::class)
  fun `起始日期晚于结束日期必须拒绝`() {
    InvoiceScanRange.Between(LocalDate.of(2026, 6, 30), LocalDate.of(2026, 6, 1))
  }
}
