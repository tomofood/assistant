package com.example.assistant.data.records

import android.content.Context
import com.example.assistant.records.WorkRecord

/**
 * 工作记录的数据入口（本轮只做本地 Room；OSS 备份下一轮接）。
 *
 * 只做映射与透传，不加业务规则：排序在 SQL 里，筛选与合计在 `records/` 纯 Kotlin 层。
 */
class WorkRecordRepository(private val dao: WorkRecordDao) {
  suspend fun getAll(): List<WorkRecord> = dao.getAll().map { it.toRecord() }

  suspend fun count(): Int = dao.count()

  /** 返回新行 id。 */
  suspend fun add(record: WorkRecord): Long = dao.insert(record.copy(id = 0L).toEntity())

  /** 批量追加（导入合并）；id 由 Room 生成。 */
  suspend fun addAll(records: List<WorkRecord>): Int {
    if (records.isEmpty()) return 0
    dao.insertAll(records.map { it.copy(id = 0L).toEntity() })
    return records.size
  }

  /** 整行写回（编辑弹窗保存）；返回是否命中。 */
  suspend fun update(record: WorkRecord): Boolean = dao.update(record.toEntity()) > 0

  suspend fun delete(id: Long): Boolean = dao.deleteById(id) > 0

  /** 批量删除：一次 DELETE，返回受影响行数。 */
  suspend fun deleteByIds(ids: Collection<Long>): Int =
    if (ids.isEmpty()) 0 else dao.deleteByIds(ids.toList())

  /** 恢复备份：事务 clear + insertAll；失败回滚，不留下半套数据。 */
  suspend fun replaceAll(records: List<WorkRecord>): Int {
    dao.replaceAll(records.map { it.toEntity() })
    return records.size
  }

  suspend fun clear() = dao.clear()

  companion object {
    fun from(context: Context): WorkRecordRepository =
      WorkRecordRepository(WorkbenchDatabase.get(context).workRecordDao())
  }
}
