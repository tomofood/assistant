package com.example.assistant.data.reimbursement

import com.example.assistant.reimbursement.ReimbursementRecord
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReimbursementEntityTest {
  private fun record(date: LocalDate? = LocalDate.of(2026, 7, 16)) =
    ReimbursementRecord(
      key = "no:26362000000974333356",
      invoiceNumber = "26362000000974333356",
      fileName = "发票.pdf",
      date = date,
      project = "车票：南昌西-安庆",
      amountCents = 15300,
      category = "交通运输",
      note = "用户备注",
    )

  @Test
  fun `record 与 entity 往返保持字段与 ISO 日期`() {
    val source = record()

    val entity = source.toEntity()

    assertEquals("2026-07-16", entity.date)
    assertEquals(source, entity.toRecord())
  }

  @Test
  fun `空日期往返仍是 null`() {
    val entity = record(date = null).toEntity()

    assertNull(entity.date)
    assertNull(entity.toRecord().date)
  }

  @Test
  fun `坏日期不崩溃，读成 null`() {
    val entity =
      ReimbursementEntity(
        key = "no:1",
        invoiceNumber = null,
        fileName = "a.pdf",
        date = "2026-02-30",
        project = null,
        amountCents = null,
        category = "其他",
        note = "",
      )

    assertNull(entity.toRecord().date)
  }
}
