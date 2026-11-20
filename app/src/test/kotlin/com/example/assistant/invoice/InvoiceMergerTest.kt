package com.example.assistant.invoice

import org.junit.Assert.assertEquals
import org.junit.Test

class InvoiceMergerTest {
  private fun invoice(number: String, fileName: String = "$number.pdf") =
    InvoicePreview(
      stableId = number,
      contentHash = "",
      fileName = fileName,
      invoiceNumber = number,
    )

  @Test
  fun `existing 优先且保持顺序 incoming 只追加新键`() {
    val existing = listOf(invoice("A"), invoice("B"))
    val incoming = listOf(invoice("B"), invoice("C"), invoice("A"), invoice("D"))

    val merged = InvoiceMerger.merge(existing, incoming)

    assertEquals(listOf("A", "B", "C", "D"), merged.map { it.invoiceNumber })
  }

  @Test
  fun `同键不合并字段值`() {
    val existing = invoice("A").copy(seller = "旧销售方")
    val incoming = invoice("A").copy(seller = "新销售方")

    val merged = InvoiceMerger.merge(listOf(existing), listOf(incoming))

    assertEquals(1, merged.size)
    assertEquals("旧销售方", merged.single().seller)
  }

  @Test
  fun `空 incoming 不改变 existing`() {
    val existing = listOf(invoice("A"))
    assertEquals(existing, InvoiceMerger.merge(existing, emptyList()))
  }
}
