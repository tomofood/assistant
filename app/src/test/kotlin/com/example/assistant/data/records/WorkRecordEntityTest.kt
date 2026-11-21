package com.example.assistant.data.records

import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordReason
import com.example.assistant.records.WorkRecord
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkRecordEntityTest {
  @Test
  fun `领域与实体互转保留 extras 与分`() {
    val record =
      WorkRecord(
        id = 3,
        date = LocalDate.of(2026, 11, 21),
        company = "甲公司",
        location = "现场",
        category = RecordCategory.BOOK,
        reason = "复核",
        feeCents = 120050,
        note = "备注",
        extras = mapOf("cf" to "自定义值"),
      )
    val entity = record.toEntity()
    assertEquals("2026-11-21", entity.date)
    assertEquals(120050, entity.feeCents)
    assertTrue(entity.extras.contains("自定义值"))
    assertEquals(record, entity.toRecord())
  }

  @Test
  fun `坏日期按 null 坏 extras 按空表`() {
    val entity =
      WorkRecordEntity(
        id = 1,
        date = "2026-02-30",
        company = "",
        location = "",
        category = "未知类别",
        reason = "",
        feeCents = 0,
        note = "",
        extras = "not-json",
      )
    val record = entity.toRecord()
    assertNull(record.date)
    assertEquals(RecordCategory.REPORT, record.category)
    assertEquals(RecordReason.PHOTO, record.reason)
    assertTrue(record.extras.isEmpty())
  }

  @Test
  fun `空 extras 写成空对象`() {
    assertEquals("{}", encodeExtras(emptyMap()))
    assertTrue(decodeExtras("{}").isEmpty())
  }
}
