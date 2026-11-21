package com.example.assistant.data.records

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update

/**
 * 工作记录的存储入口。
 *
 * 排序：日期倒序、同日期按 id 倒序（后录入的在前）；坏日期（null）排最后。
 * 编辑弹窗保存走 [update]（按主键整行写回），因为七字段都允许用户改。
 */
@Dao
interface WorkRecordDao {
  @Query("SELECT * FROM records ORDER BY (date IS NULL), date DESC, id DESC")
  suspend fun getAll(): List<WorkRecordEntity>

  @Query("SELECT * FROM records WHERE id = :id")
  suspend fun getById(id: Long): WorkRecordEntity?

  @Query("SELECT COUNT(*) FROM records")
  suspend fun count(): Int

  /** 返回新行 id。 */
  @Insert
  suspend fun insert(record: WorkRecordEntity): Long

  /** 恢复备份：保留备份中的 id；id 冲突直接失败，由事务回滚。 */
  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertAll(records: List<WorkRecordEntity>)

  /** 清空 + 插入同一事务；插入失败时本地保持原样。 */
  @Transaction
  suspend fun replaceAll(records: List<WorkRecordEntity>) {
    clear()
    insertAll(records)
  }

  /** 返回受影响行数（0 表示 id 已不存在）。 */
  @Update
  suspend fun update(record: WorkRecordEntity): Int

  @Query("DELETE FROM records WHERE id = :id")
  suspend fun deleteById(id: Long): Int

  /** 批量删除一条 SQL、一次写盘。 */
  @Query("DELETE FROM records WHERE id IN (:ids)")
  suspend fun deleteByIds(ids: List<Long>): Int

  @Query("DELETE FROM records")
  suspend fun clear()
}
