package com.example.assistant.invoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceFallbackTest {
  private val parser = InvoiceSummaryParser()

  @Test
  fun `类型 1 不算数电票`() {
    assertFalse(
      InvoiceFallback.isDigitalInvoice(
        parsedFrom = null,
        seller = "江西滴滴出行科技有限公司",
        invoiceNumber = null,
        amountCents = null,
      )
    )
  }

  @Test
  fun `纯视觉 OFD 读不出号码和金额时不算数电票`() {
    assertFalse(
      InvoiceFallback.isDigitalInvoice(
        parsedFrom = "滴滴电子发票.ofd",
        seller = null,
        invoiceNumber = null,
        amountCents = null,
      )
    )
  }

  @Test
  fun `OFD 给出号码就算数电票`() {
    assertTrue(
      InvoiceFallback.isDigitalInvoice(
        parsedFrom = "invoice.ofd",
        seller = "江西滴滴出行科技有限公司",
        invoiceNumber = "26367000000156785482",
        amountCents = null,
      )
    )
  }

  @Test
  fun `OFD 给出金额就算数电票`() {
    assertTrue(
      InvoiceFallback.isDigitalInvoice(
        parsedFrom = "invoice.xml",
        seller = "江西滴滴出行科技有限公司",
        invoiceNumber = null,
        amountCents = 2790,
      )
    )
  }

  @Test
  fun `铁路票固定销售方不算数电票`() {
    assertFalse(
      InvoiceFallback.isDigitalInvoice(
        parsedFrom = "rail.ofd",
        seller = InvoiceMetadataReader.RAILWAY_SELLER,
        invoiceNumber = "26367000000156785482",
        amountCents = 2790,
      )
    )
  }

  @Test
  fun `纯视觉 OFD 不触发餐饮兜底`() {
    // 2026-11-29 滴滴样本：OFD 只有页面和图片，项目必须回到 PDF 明细，而不是固定餐饮费。
    assertNull(
      parser.resolveProject(
        pdfText = null,
        digitalInvoice = false,
        seller = "江西滴滴出行科技有限公司",
        fileName = "滴滴电子发票.pdf",
      )
    )
  }
}
