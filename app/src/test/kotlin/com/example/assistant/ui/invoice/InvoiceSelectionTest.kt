package com.example.assistant.ui.invoice

import com.example.assistant.invoice.InvoicePreview
import org.junit.Assert.assertEquals
import org.junit.Test

class InvoiceSelectionTest {
  @Test
  fun `空选择返回全部，有选择只返回勾选行`() {
    val all = listOf(invoice("a", 100), invoice("b", 200), invoice("c", 300))

    assertEquals(all, InvoiceSelection.rows(all, emptySet()))
    assertEquals(listOf(all[0], all[2]), InvoiceSelection.rows(all, setOf("a", "c")))
  }

  @Test
  fun `未勾选时统计全部并按整分累加`() {
    val all = listOf(invoice("a", 100), invoice("b", 200), invoice("c", 300))

    assertEquals("共 3 张 · ¥6.00", InvoiceSelection.summaryText(all, emptySet(), batchMode = false))
  }

  @Test
  fun `批量模式统计勾选张数与金额`() {
    val all = listOf(invoice("a", 100), invoice("b", 200), invoice("c", 300))

    assertEquals(
      "已选 2 / 共 3 张 · ¥3.00",
      InvoiceSelection.summaryText(all, setOf("a", "b"), batchMode = true),
    )
  }

  @Test
  fun `任一金额缺失时不写部分和`() {
    val all = listOf(invoice("a", 100), invoice("b", null))

    assertEquals("共 2 张 · 金额未识别", InvoiceSelection.summaryText(all, emptySet(), batchMode = false))
  }

  @Test
  fun `已选数量只数当前列表里仍存在的行`() {
    val all = listOf(invoice("a", 100), invoice("b", 200))

    assertEquals(
      "已选 1 / 共 2 张 · ¥1.00",
      InvoiceSelection.summaryText(all, setOf("a", "gone"), batchMode = true),
    )
  }

  private fun invoice(id: String, cents: Int?): InvoicePreview =
    InvoicePreview(
      stableId = id,
      contentHash = "hash-$id",
      fileName = "$id.pdf",
      amountCents = cents,
    )
}
