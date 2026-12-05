package com.example.assistant.ui.format

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class AppFormatTest {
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
    assertEquals("¥2554.80", moneyLabel(255480))
  }

  @Test
  fun `底部合计按张与条区分`() {
    assertEquals("合计 · 共 34 张 · ¥2554.80", totalLine(34, 255480, "张"))
    assertEquals("合计 · 共 12 条 · ¥34.00", totalLine(12, 3400, "条"))
  }
}
