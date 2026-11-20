package com.example.assistant.invoice

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class InvoicePreviewTest {
  private fun invoice(
    invoiceNumber: String? = null,
    contentHash: String = "",
    fileName: String = "发票.pdf",
  ) = InvoicePreview(
    stableId = "uid:0",
    contentHash = contentHash,
    fileName = fileName,
    invoiceNumber = invoiceNumber,
    displayDate = LocalDate.of(2026, 6, 1),
  )

  @Test
  fun `有效发票号码优先并使用规范化号码`() {
    assertEquals("no:12345678", invoice(invoiceNumber = " 1234 5678 ").reimbursementKey())
  }

  @Test
  fun `未识别号码回退到 contentHash`() {
    assertEquals(
      "hash:abcdef0123456789",
      invoice(invoiceNumber = "未识别", contentHash = "ABCDEF0123456789").reimbursementKey(),
    )
  }

  @Test
  fun `无号码与哈希时回退到规范化文件名`() {
    assertEquals("fn:发票a.pdf", invoice(fileName = " 发票 A.PDF ").reimbursementKey())
  }

  @Test
  fun `有哈希时不会退到文件名`() {
    assertEquals(
      "hash:deadbeefdeadbeef",
      invoice(contentHash = "DEADBEEFDEADBEEF", fileName = "同名.pdf").reimbursementKey(),
    )
  }
}
