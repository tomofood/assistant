package com.example.assistant.data.records

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordReason
import com.example.assistant.records.WorkRecord
import java.time.LocalDate
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 工作记录的 Room 存储（README §4.10.1）。
 *
 * 七个内置字段各自一列（排序/筛选/合计用）；[extras] 仅为兼容旧备份保留，
 * **自定义字段功能已取消**，不再写入新值。
 * [date] 存 ISO-8601 字符串（`2026-10-25`），读不出的坏值按 null 处理。
 */
@Entity(tableName = "records")
data class WorkRecordEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val date: String?,
  val company: String,
  val location: String,
  val category: String,
  val reason: String,
  /** 费用，整数分。 */
  val feeCents: Int,
  val note: String,
  val extras: String,
)

/** 存储 → 领域；坏日期不崩，按 null 处理；坏 extras 当空表。 */
fun WorkRecordEntity.toRecord(): WorkRecord =
  WorkRecord(
    id = id,
    date = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    company = company,
    location = location,
    category = RecordCategory.normalize(category),
    reason = reason.ifBlank { RecordReason.PHOTO },
    feeCents = feeCents,
    note = note,
    extras = decodeExtras(extras),
  )

/** 领域 → 存储；extras 编码成 JSON 对象。 */
fun WorkRecord.toEntity(): WorkRecordEntity =
  WorkRecordEntity(
    id = id,
    date = date?.toString(),
    company = company,
    location = location,
    category = RecordCategory.normalize(category),
    reason = reason.ifBlank { RecordReason.PHOTO },
    feeCents = feeCents,
    note = note,
    extras = encodeExtras(extras),
  )

private val EXTRAS_JSON = Json { ignoreUnknownKeys = true }

private val EXTRAS_SERIALIZER = MapSerializer(String.serializer(), String.serializer())

internal fun encodeExtras(extras: Map<String, String>): String =
  if (extras.isEmpty()) "{}" else EXTRAS_JSON.encodeToString(EXTRAS_SERIALIZER, extras)

internal fun decodeExtras(raw: String): Map<String, String> =
  runCatching { EXTRAS_JSON.decodeFromString(EXTRAS_SERIALIZER, raw) }.getOrDefault(emptyMap())
