package com.example.assistant.data.reimbursement

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.assistant.reimbursement.ReimbursementRecord
import java.time.LocalDate

/**
 * 报销行的 Room 存储。
 *
 * 与 [ReimbursementRecord] 一一对应；[date] 存 ISO-8601 字符串（`2026-09-02`），可空。
 * [key] 是主键，天然去重；写入策略见 [ReimbursementDao.upsertAll]。
 */
@Entity(tableName = "reimbursements")
data class ReimbursementEntity(
  @PrimaryKey val key: String,
  val invoiceNumber: String?,
  val fileName: String,
  /** ISO-8601（`LocalDate.toString()`）；读不出为 null。 */
  val date: String?,
  val project: String?,
  val amountCents: Int?,
  val category: String,
  val note: String,
)

/** 存储 → 领域；坏日期不崩，按 null 处理。 */
fun ReimbursementEntity.toRecord(): ReimbursementRecord =
  ReimbursementRecord(
    key = key,
    invoiceNumber = invoiceNumber,
    fileName = fileName,
    date = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    project = project,
    amountCents = amountCents,
    category = category,
    note = note,
  )

/** 领域 → 存储；日期写 ISO 字符串。 */
fun ReimbursementRecord.toEntity(): ReimbursementEntity =
  ReimbursementEntity(
    key = key,
    invoiceNumber = invoiceNumber,
    fileName = fileName,
    date = date?.toString(),
    project = project,
    amountCents = amountCents,
    category = category,
    note = note,
  )
