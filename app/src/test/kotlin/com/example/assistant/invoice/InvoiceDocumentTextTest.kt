package com.example.assistant.invoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceDocumentTextTest {
  @Test
  fun `工行历史明细不是发票`() {
    val text =
      """
      中国工商银行
      个人账户历史明细
      账户名称：陈军  账号：6222********1234
      交易日期  摘要  交易金额  账户余额
      2022-04-01  工资  8,000.00  12,345.67
      2022-04-02  消费  120.00  12,225.67
      """
        .trimIndent()

    assertFalse(InvoiceDocumentText.shouldKeep(text))
  }

  @Test
  fun `快递底单不是发票`() {
    val text = "顺丰速运  运单号 SF1234567890  签收人：前台  签收时间 2026-12-09"

    assertFalse(InvoiceDocumentText.shouldKeep(text))
  }

  @Test
  fun `数电票保留`() {
    val text =
      """
      电子发票（普通发票）
      发票号码：26442000014294793901
      开票日期：2026年12月11日
      价税合计（大写）肆拾玖圆整（小写）¥49.00
      """
        .trimIndent()

    assertTrue(InvoiceDocumentText.shouldKeep(text))
  }

  @Test
  fun `铁路电子客票保留`() {
    val text = "电子发票（铁路电子客票）  发票号码：26367000000182146587  票价：¥553.00"

    assertTrue(InvoiceDocumentText.shouldKeep(text))
  }

  @Test
  fun `航空行程单保留`() {
    val text = "航空运输电子客票行程单  票价 1,200.00  民航发展基金 50.00"

    assertTrue(InvoiceDocumentText.shouldKeep(text))
  }

  @Test
  fun `文本为空时保留`() {
    assertTrue(InvoiceDocumentText.shouldKeep(null))
    assertTrue(InvoiceDocumentText.shouldKeep(""))
    assertTrue(InvoiceDocumentText.shouldKeep("   \n  "))
  }
}
