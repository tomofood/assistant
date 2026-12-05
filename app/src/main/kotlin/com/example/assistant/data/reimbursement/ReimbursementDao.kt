package com.example.assistant.data.reimbursement

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

/**
 * 报销行的存储入口。
 *
 * [upsertAll] **不是** REPLACE：先查 key 是否存在，存在就跳过。原因是种类/备注允许用户编辑，
 * 再次分享同一张票不能把用户改过的 [ReimbursementEntity.category] / [ReimbursementEntity.note]
 * 覆盖回解析结果（README §4.11）。整批写入在一个事务里，中途失败不会只写一半。
 */
@Dao
abstract class ReimbursementDao {
  @Insert
  abstract suspend fun insert(record: ReimbursementEntity)

  /** 只取已有 key，供 [upsertAll] 一次判重；不加载整行。 */
  @Query("SELECT key FROM reimbursements")
  abstract suspend fun allKeys(): List<String>

  /** 返回**实际插入**的条数；已存在或批内重复的 key 跳过、不覆盖。 */
  @Transaction
  open suspend fun upsertAll(records: List<ReimbursementEntity>): Int {
    val existing = allKeys().toHashSet()
    val fresh = LinkedHashMap<String, ReimbursementEntity>()
    records.forEach { record ->
      if (record.key !in existing) fresh.putIfAbsent(record.key, record)
    }
    fresh.values.forEach { insert(it) }
    return fresh.size
  }

  /** 恢复云端备份：清空本地全部行后整体插入，事务内完成。 */
  @Transaction
  open suspend fun replaceAll(records: List<ReimbursementEntity>): Int {
    clear()
    records.forEach { insert(it) }
    return records.size
  }

  /** 日期为 null 的排最后；同日按 key 稳定排序。 */
  @Query("SELECT * FROM reimbursements ORDER BY (date IS NULL), date DESC, key ASC")
  abstract suspend fun getAll(): List<ReimbursementEntity>

  /**
   * 只更新用户可编辑的两列：种类与备注。
   *
   * 编辑弹窗保存必须走这里，**不要用 upsertAll**：那会把发票号码/日期/项目/金额一起覆盖。
   * 返回受影响行数（0 表示 key 已不存在）。
   */
  @Query("UPDATE reimbursements SET category = :category, note = :note WHERE key = :key")
  abstract suspend fun updateCategoryAndNote(key: String, category: String, note: String): Int

  @Query("DELETE FROM reimbursements WHERE key = :key")
  abstract suspend fun deleteByKey(key: String)

  /** 批量删除：一条 DELETE 语句、一次写盘。 */
  @Query("DELETE FROM reimbursements WHERE key IN (:keys)")
  abstract suspend fun deleteByKeys(keys: List<String>): Int

  @Query("DELETE FROM reimbursements")
  abstract suspend fun clear()
}
