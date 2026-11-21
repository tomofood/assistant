package com.example.assistant.data.reimbursement

import android.content.Context
import android.util.Log
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.reimbursement.ReimbursementRecord
import com.example.assistant.reimbursement.importSharedInvoices as toReimbursementRecords

/**
 * 报销统计的数据入口（本轮只做本地 Room）。
 *
 * [importSharedInvoices] 先走领域层的纯转换与批内去重，再交给
 * [ReimbursementDao.upsertAll]（已存在的 key 跳过，保留用户编辑过的种类/备注）。
 * [backupTo] / [restoreFrom] 是下一轮 OSS 备份的占位，本轮不写。
 */
class ReimbursementRepository(private val dao: ReimbursementDao) {
  /** 返回实际新增条数（已存在 / 批内重复都不计）。 */
  suspend fun importSharedInvoices(invoices: List<InvoicePreview>): Int {
    val records = toReimbursementRecords(invoices)
    val inserted = dao.upsertAll(records.map { it.toEntity() })
    Log.i(
      TAG,
      "import input=${invoices.size} records=${records.size} inserted=$inserted " +
        "skippedExisting=${records.size - inserted}",
    )
    return inserted
  }

  /** Room 的 suspend DAO 已切到查询线程，这里不再套 Dispatchers.IO。 */
  suspend fun getAll(): List<ReimbursementRecord> = dao.getAll().map { it.toRecord() }

  /** 只改用户可编辑的种类与备注；返回是否命中一行。 */
  suspend fun updateCategoryAndNote(key: String, category: String, note: String): Boolean =
    dao.updateCategoryAndNote(key, category, note) > 0

  /** 批量删除选中的 key；空集合直接返回 0，不产生 SQL。 */
  suspend fun deleteByKeys(keys: Collection<String>): Int =
    if (keys.isEmpty()) 0 else dao.deleteByKeys(keys.toList())

  /** 云端恢复：替换本地全部行（事务内 clear + insert）。 */
  suspend fun replaceAll(records: List<ReimbursementRecord>): Int =
    dao.replaceAll(records.map { it.toEntity() })

  /** 下一轮 OSS 备份实现；本轮留空。 */
  suspend fun backupTo(): String? = null

  /** 下一轮 OSS 恢复实现；本轮留空。 */
  suspend fun restoreFrom(document: String): Int = 0

  companion object {
    const val TAG = "ReimbursementRepository"

    fun from(context: Context): ReimbursementRepository =
      ReimbursementRepository(ReimbursementDatabase.get(context).reimbursementDao())
  }
}
