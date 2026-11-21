package com.example.assistant.reimbursement

import com.example.assistant.invoice.InvoicePreview
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReimbursementImportTest {
  private fun invoice(
    stableId: String = "1:0",
    contentHash: String = "abc123",
    fileName: String = "发票.pdf",
    invoiceNumber: String? = null,
    project: String? = null,
    payload: LocalDate? = null,
  ) = InvoicePreview(
    stableId = stableId,
    contentHash = contentHash,
    fileName = fileName,
    invoiceNumber = invoiceNumber,
    project = project,
    displayDate = payload,
    amountCents = 4800,
  )

  @Test
  fun `有号码时 key 用 no 前缀并带出全部字段`() {
    val source =
      invoice(
        invoiceNumber = "26117000001050918398",
        project = "*生产生活服务*配送服务费",
        payload = LocalDate.of(2026, 7, 16),
      )

    val record = ReimbursementRecord.fromInvoice(source)

    assertEquals("no:26117000001050918398", record.key)
    assertEquals("26117000001050918398", record.invoiceNumber)
    assertEquals("发票.pdf", record.fileName)
    assertEquals(LocalDate.of(2026, 7, 16), record.date)
    assertEquals("*生产生活服务*配送服务费", record.project)
    assertEquals(4800, record.amountCents)
    assertEquals("餐饮", record.category)
    assertEquals("", record.note)
  }

  @Test
  fun `无号码但有哈希时 key 用 hash 前缀`() {
    val record = ReimbursementRecord.fromInvoice(invoice(contentHash = "ABCDEF", invoiceNumber = null))

    assertEquals("hash:abcdef", record.key)
    assertNull(record.invoiceNumber)
    assertEquals("其他", record.category)
  }

  @Test
  fun `无号码无哈希时 key 回退文件名`() {
    val record =
      ReimbursementRecord.fromInvoice(
        invoice(contentHash = "", fileName = "滴滴 行程.PDF", invoiceNumber = null),
      )

    assertEquals("fn:滴滴行程.pdf", record.key)
  }

  @Test
  fun `未识别号码按无号码处理`() {
    val record =
      ReimbursementRecord.fromInvoice(
        invoice(contentHash = "abc123", invoiceNumber = InvoicePreview.UNRECOGNIZED),
      )

    assertEquals("hash:abc123", record.key)
    assertNull(record.invoiceNumber)
  }

  @Test
  fun `同 key 只保留第一条`() {
    val first =
      invoice(
        stableId = "1:0",
        fileName = "first.pdf",
        invoiceNumber = "26362000000974333356",
        project = "*生产生活服务*餐饮费",
      )
    val duplicate =
      invoice(
        stableId = "2:0",
        fileName = "second.pdf",
        invoiceNumber = "26362000000974333356",
        project = "*生产生活服务*服务费",
      )

    val records = importSharedInvoices(listOf(first, duplicate))

    assertEquals(1, records.size)
    assertEquals("first.pdf", records.single().fileName)
    assertEquals("餐饮", records.single().category)
  }

  @Test
  fun `不同号码的同名文件都保留`() {
    val a = invoice(stableId = "1:0", fileName = "滴滴电子发票.pdf", invoiceNumber = "26367000000159338212")
    val b = invoice(stableId = "2:0", fileName = "滴滴电子发票.pdf", invoiceNumber = "26367000000162997414")

    val records = importSharedInvoices(listOf(a, b))

    assertEquals(2, records.size)
    assertEquals(listOf("no:26367000000159338212", "no:26367000000162997414"), records.map { it.key })
  }

  @Test
  fun `空字段保持 null 不写占位`() {
    val record =
      ReimbursementRecord.fromInvoice(
        invoice(invoiceNumber = "26349120093000314798", project = "  ", payload = null),
      )

    assertNull(record.project)
    assertNull(record.date)
    assertEquals("其他", record.category)
    assertTrue(record.note.isEmpty())
  }
}
