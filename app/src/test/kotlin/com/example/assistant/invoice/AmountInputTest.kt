package com.example.assistant.invoice

import org.junit.Assert.assertEquals
import org.junit.Test

/** 金额输入框：接受 500 / 500.50，存整数分；留空按 null；格式不对不猜。 */
class AmountInputTest {
  @Test
  fun `整数与两位小数都转成分`() {
    assertEquals(AmountParse.Cents(50000), AmountInput.parse("500"))
    assertEquals(AmountParse.Cents(50050), AmountInput.parse("500.5"))
    assertEquals(AmountParse.Cents(50050), AmountInput.parse("500.50"))
  }

  @Test
  fun `容忍货币符号与千分位`() {
    assertEquals(AmountParse.Cents(123456), AmountInput.parse("¥1,234.56"))
    assertEquals(AmountParse.Cents(4800), AmountInput.parse(" 48.00元 "))
  }

  @Test
  fun `留空是 null 不是 0`() {
    assertEquals(AmountParse.Blank, AmountInput.parse(""))
    assertEquals(AmountParse.Blank, AmountInput.parse("   "))
  }

  @Test
  fun `格式不对一律拒绝`() {
    listOf("abc", "-1", "1.234", "1.2.3", "1e3", "..").forEach { raw ->
      assertEquals("应拒绝 $raw", AmountParse.Invalid, AmountInput.parse(raw))
    }
  }

  @Test
  fun `回显两位小数`() {
    assertEquals("48.00", AmountInput.format(4800))
    assertEquals("0.05", AmountInput.format(5))
    assertEquals("", AmountInput.format(null))
  }
}
