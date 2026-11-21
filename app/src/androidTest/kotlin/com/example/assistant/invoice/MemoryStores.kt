package com.example.assistant.invoice

import com.example.assistant.backup.BackupOutcome
import com.example.assistant.backup.ReimbursementBackup
import com.example.assistant.backup.RestoreOutcome
import com.example.assistant.data.reimbursement.ReimbursementCategoryStore
import com.example.assistant.data.reimbursement.ReimbursementFilterStore
import com.example.assistant.reimbursement.ReimbursementFilter

/** 真机测试用内存筛选存储：不污染 App 的 DataStore。 */
internal class MemoryFilterStore(initial: ReimbursementFilter = ReimbursementFilter()) :
  ReimbursementFilterStore {
  private val initialFilter = initial
  var saved: ReimbursementFilter? = null

  override suspend fun load(): ReimbursementFilter = initialFilter

  override suspend fun save(filter: ReimbursementFilter) {
    saved = filter
  }
}

/** 不触发网络的备份实现，给列表/编辑/导出测试占位。 */
internal class NoopBackup : ReimbursementBackup {
  override suspend fun isConfigured(): Boolean = false

  override suspend fun backup(): BackupOutcome = BackupOutcome.Unconfigured

  override suspend fun restore(): RestoreOutcome = RestoreOutcome.Unconfigured
}

/** 真机测试用内存自定义种类存储。 */
internal class MemoryCategoryStore(initial: Set<String> = emptySet()) : ReimbursementCategoryStore {
  private val initialCategories = initial
  var saved: Set<String>? = null

  override suspend fun load(): Set<String> = initialCategories

  override suspend fun save(custom: Set<String>) {
    saved = custom
  }
}
