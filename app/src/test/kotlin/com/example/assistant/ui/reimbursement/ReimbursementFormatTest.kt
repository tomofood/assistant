package com.example.assistant.ui.reimbursement

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ReimbursementFormatTest {
  @Test
  fun `空日期与空金额显示未识别`() {
    assertEquals("未识别", dateLabel(null))
    assertEquals("未识别", amountLabel(null))
  }

  @Test
  fun `日期与金额格式`() {
    assertEquals("2026-07-16", dateLabel(LocalDate.of(2026, 7, 16)))
    assertEquals("¥48.00", amountLabel(4800))
    assertEquals("¥0.50", amountLabel(50))
  }

  @Test
  fun `底部合计原文`() {
    assertEquals("合计 · 共 34 张 · ¥2554.80", totalLine(34, 255480))
  }
}
