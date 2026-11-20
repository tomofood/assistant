package com.example.assistant.invoice

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 打包前的强制补全。样本取自第八轮真机结果：类型 1 的 4 张都缺 `seller`；
 * 其中滴滴行程报销单还缺号码与项目。
 */
class InvoiceEditSessionTest {
  private fun invoice(
    stableId: String = "sid-1",
    number: String? = "26364000000064324231",
    seller: String? = null,
    project: String? = "*生产生活服务*餐饮服务",
    date: LocalDate? = LocalDate.of(2026, 7, 16),
    amount: Int? = 5200,
    amountSource: AmountSource? = AmountSource.UPPER,
  ) = InvoicePreview(
    stableId = stableId,
    contentHash = stableId,
    fileName = "$stableId.pdf",
    invoiceNumber = number,
    seller = seller,
    project = project,
    displayDate = date,
    amountCents = amount,
    amountSource = amountSource,
  )

  @Test
  fun `缺 seller 的票进待编辑队列`() {
    val session = InvoiceEditSession(listOf(invoice()))

    val pending = session.pending()
    assertEquals(1, pending.size)
    assertEquals(listOf(InvoiceField.SELLER), pending[0].missingFields())
    assertEquals("sid-1", session.nextPending()?.stableId)
  }

  @Test
  fun `字段齐全的票不弹编辑框`() {
    val session = InvoiceEditSession(listOf(invoice(seller = "江西某某餐饮有限公司")))

    assertNull(session.nextPending())
    assertEquals(0, session.pendingCount())
  }

  @Test
  fun `空白字符串与null等价`() {
    val session = InvoiceEditSession(
      listOf(invoice(number = "  ", seller = "", project = "\t")),
    )

    assertEquals(
      listOf(InvoiceField.INVOICE_NUMBER, InvoiceField.PROJECT, InvoiceField.SELLER),
      session.nextPending()?.missingFields(),
    )
  }

  @Test
  fun `保存时还有空字段则整张不修改`() {
    val session = InvoiceEditSession(listOf(invoice()))
    val draft =
      InvoiceEditDraft(
        invoiceNumber = "26364000000064324231",
        displayDate = LocalDate.of(2026, 7, 16),
        project = "*生产生活服务*餐饮服务",
        amountCents = 5200,
        seller = "  ",
      )

    val outcome = session.save("sid-1", draft)

    assertTrue(outcome is InvoiceSaveOutcome.Incomplete)
    assertEquals(
      listOf(InvoiceField.SELLER),
      (outcome as InvoiceSaveOutcome.Incomplete).missing,
    )
    assertNull("不完整时不能写入任何字段", session.retained[0].seller)
  }

  @Test
  fun `保存成功后记录变更字段并离开队列`() {
    val session = InvoiceEditSession(listOf(invoice(seller = null)))
    val draft =
      InvoiceEditDraft(
        invoiceNumber = "26364000000064324231",
        displayDate = LocalDate.of(2026, 7, 16),
        project = "*生产生活服务*餐饮服务",
        amountCents = 5200,
        seller = "红谷滩区宴归珍瓦罐汤店",
      )

    val outcome = session.save("sid-1", draft) as InvoiceSaveOutcome.Applied

    assertEquals(listOf(InvoiceField.SELLER), outcome.changed)
    assertEquals("红谷滩区宴归珍瓦罐汤店", outcome.invoice.seller)
    assertEquals(AmountSource.UPPER, outcome.invoice.amountSource)
    assertNull(session.nextPending())
  }

  @Test
  fun `改了金额就标 MANUAL`() {
    val session = InvoiceEditSession(listOf(invoice()))
    val draft =
      InvoiceEditDraft(
        invoiceNumber = "26364000000064324231",
        displayDate = LocalDate.of(2026, 7, 16),
        project = "*生产生活服务*餐饮服务",
        amountCents = 5000,
        seller = "红谷滩区宴归珍瓦罐汤店",
      )

    val outcome = session.save("sid-1", draft) as InvoiceSaveOutcome.Applied

    assertEquals(listOf(InvoiceField.AMOUNT, InvoiceField.SELLER), outcome.changed)
    assertEquals(5000, outcome.invoice.amountCents)
    assertEquals(AmountSource.MANUAL, outcome.invoice.amountSource)
  }

  @Test
  fun `金额没变时保留原来源`() {
    val session = InvoiceEditSession(listOf(invoice(amountSource = AmountSource.CMAP_UPPER)))
    val draft =
      InvoiceEditDraft(
        invoiceNumber = "26364000000064324231",
        displayDate = LocalDate.of(2026, 7, 16),
        project = "*生产生活服务*餐饮服务",
        amountCents = 5200,
        seller = "红谷滩区宴归珍瓦罐汤店",
      )

    val outcome = session.save("sid-1", draft) as InvoiceSaveOutcome.Applied

    assertEquals(listOf(InvoiceField.SELLER), outcome.changed)
    assertEquals(AmountSource.CMAP_UPPER, outcome.invoice.amountSource)
  }

  @Test
  fun `放弃的票不进保留列表`() {
    val session = InvoiceEditSession(listOf(invoice(stableId = "a"), invoice(stableId = "b", seller = "顺丰")))

    assertTrue(session.abandon("a"))

    assertEquals(listOf("b"), session.retained.map { it.stableId })
    assertEquals(listOf("a"), session.abandoned.map { it.stableId })
    assertFalse(session.abandon("a"))
  }

  @Test
  fun `多张票按扫描顺序逐张弹`() {
    val session =
      InvoiceEditSession(
        listOf(
          invoice(stableId = "a"),
          invoice(stableId = "b", seller = "已完整"),
          invoice(stableId = "c", number = null, seller = null),
        ),
      )

    assertEquals(listOf("a", "c"), session.pending().map { it.stableId })
    assertEquals("a", session.nextPending()?.stableId)

    session.save(
      "a",
      InvoiceEditDraft("1", LocalDate.of(2026, 7, 1), "p", 100, "s"),
    )
    assertEquals("c", session.nextPending()?.stableId)
  }
}
