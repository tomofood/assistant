package com.example.assistant.records

import java.util.Locale

/** 地点候选；[fromCompany] 为 true 表示来自当前企业的历史，界面上加「该企业」徽章。 */
data class LocationSuggestion(val value: String, val fromCompany: Boolean)

/**
 * 编辑弹窗的下拉候选（README §4.10.12）。
 *
 * 排序按「最近使用」：调用方传入的 records 已按日期倒序、同日期 id 倒序，
 * 所以第一次出现的值就是最近的。去重忽略大小写与空白差异，保留第一次出现的原文。
 */
object RecordSuggestions {
  fun companies(records: List<WorkRecord>): List<String> = distinctRecent(records.map { it.company })

  /** 当前企业的历史地点置顶（带徽章），其余去重后置后。 */
  fun locations(records: List<WorkRecord>, company: String): List<LocationSuggestion> {
    val target = key(company)
    val pinned = mutableListOf<LocationSuggestion>()
    val rest = mutableListOf<LocationSuggestion>()
    val seen = mutableSetOf<String>()
    records.forEach { record ->
      val id = key(record.location)
      if (id.isEmpty() || !seen.add(id)) return@forEach
      val mine = target.isNotEmpty() && key(record.company) == target
      if (mine) pinned += LocationSuggestion(record.location.trim(), fromCompany = true)
      else rest += LocationSuggestion(record.location.trim(), fromCompany = false)
    }
    return pinned + rest
  }

  /** 事由下拉：内置五项在前，历史里出现过的自定义事由按最近使用追加。 */
  fun reasons(records: List<WorkRecord>): List<String> =
    RecordReason.PRESETS + distinctRecent(records.map { it.reason }).filterNot { it in RecordReason.PRESETS }

  private fun distinctRecent(values: List<String>): List<String> {
    val seen = mutableSetOf<String>()
    return values.mapNotNull { value ->
      val trimmed = value.trim()
      val id = key(trimmed)
      if (id.isEmpty() || !seen.add(id)) null else trimmed
    }
  }

  private fun key(value: String): String =
    value.trim().replace(WHITESPACE, " ").lowercase(Locale.ROOT)

  private val WHITESPACE = Regex("\\s+")
}
