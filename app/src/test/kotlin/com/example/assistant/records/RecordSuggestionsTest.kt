package com.example.assistant.records

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordSuggestionsTest {
  private fun record(
    id: Long,
    company: String = "甲公司",
    location: String = "现场",
    reason: String = RecordReason.PHOTO,
  ) = WorkRecord(
    id = id,
    date = LocalDate.of(2026, 11, 20).minusDays(id),
    company = company,
    location = location,
    reason = reason,
  )

  @Test
  fun `企业按最近使用去重并忽略大小写与空格`() {
    val records =
      listOf(
        record(1, company = "Alpha Corp"),
        record(2, company = "乙公司"),
        record(3, company = " alpha  corp "),
        record(4, company = "  "),
        record(5, company = "乙公司"),
      )
    assertEquals(listOf("Alpha Corp", "乙公司"), RecordSuggestions.companies(records))
  }

  @Test
  fun `当前企业地点置顶并加徽章`() {
    val records =
      listOf(
        record(1, company = "甲公司", location = "一号楼"),
        record(2, company = "乙公司", location = "二号楼"),
        record(3, company = "甲公司", location = "三号楼"),
        record(4, company = "乙公司", location = "一号楼"),
      )
    val options = RecordSuggestions.locations(records, "甲公司")
    assertEquals(listOf("一号楼", "三号楼", "二号楼"), options.map { it.value })
    assertEquals(listOf(true, true, false), options.map { it.fromCompany })
  }

  @Test
  fun `企业为空时不置顶只去重`() {
    val records =
      listOf(
        record(1, company = "", location = "现场"),
        record(2, company = "甲公司", location = " 现场 "),
        record(3, company = "乙公司", location = "厂区"),
      )
    val options = RecordSuggestions.locations(records, "")
    assertEquals(listOf("现场", "厂区"), options.map { it.value })
    assertEquals(listOf(false, false), options.map { it.fromCompany })
  }

  @Test
  fun `事由内置在前自定义按最近使用追加`() {
    val records =
      listOf(
        record(1, reason = "验收"),
        record(2, reason = "评审会"),
        record(3, reason = "验收"),
        record(4, reason = "复核"),
      )
    assertEquals(
      RecordReason.PRESETS + listOf("验收", "复核"),
      RecordSuggestions.reasons(records),
    )
  }
}
