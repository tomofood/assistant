package com.example.assistant.ui.reimbursement

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.backup.BackupOutcome
import com.example.assistant.backup.ReimbursementBackup
import com.example.assistant.backup.ReimbursementBackupService
import com.example.assistant.backup.RestoreOutcome
import com.example.assistant.data.reimbursement.DataStoreReimbursementCategoryStore
import com.example.assistant.data.reimbursement.DataStoreReimbursementFilterStore
import com.example.assistant.data.reimbursement.ReimbursementCategoryStore
import com.example.assistant.data.reimbursement.ReimbursementFilterStore
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.settings.createRecordSettingsStore
import com.example.assistant.reimbursement.ReimbursementCategory
import com.example.assistant.reimbursement.ReimbursementDateMode
import com.example.assistant.reimbursement.ReimbursementExportSink
import com.example.assistant.reimbursement.ReimbursementExporter
import com.example.assistant.reimbursement.ReimbursementFilter
import com.example.assistant.reimbursement.ReimbursementRecord
import com.example.assistant.reimbursement.ReimbursementTotals
import com.example.assistant.share.ShareCoordinator
import com.example.assistant.share.ShareOutcome
import com.example.assistant.share.shareCoordinator
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 报销列表页状态：全量记录、筛选后行、合计与筛选栏展开状态。 */
data class ReimbursementListUiState(
  val loading: Boolean = true,
  val records: List<ReimbursementRecord> = emptyList(),
  val visible: List<ReimbursementRecord> = emptyList(),
  val filter: ReimbursementFilter = ReimbursementFilter(),
  val filterExpanded: Boolean = false,
  val filterActive: Boolean = false,
  val summary: String = "全部",
  val totals: ReimbursementTotals = ReimbursementTotals(count = 0, totalCents = 0, missingAmountCount = 0),
  val categoryOptions: List<String> = ReimbursementCategory.BUILT_IN,
  val customCategories: Set<String> = emptySet(),
  val batchMode: Boolean = false,
  val selectedKeys: Set<String> = emptySet(),
  val exporting: Boolean = false,
  val deleting: Boolean = false,
  val actionMessage: String? = null,
  val backupConfigured: Boolean? = null,
  val backupBusy: Boolean = false,
  val backupMessage: String? = null,
) {
  /** 当前筛选结果中真正被选中的行；批量导出/删除只作用于它。 */
  val selectedVisible: List<ReimbursementRecord>
    get() = visible.filter { it.key in selectedKeys }
}

/**
 * 报销列表的只读编排：Room → 内存筛选 → 列表/合计。
 *
 * 筛选条件持久化在 [ReimbursementFilterStore]；启动时读到非默认条件会自动展开筛选栏。
 * 导出按当前筛选或勾选行写 xlsx 并拉起系统分享；编辑只改种类与备注。
 */
class ReimbursementViewModel(
  private val repository: ReimbursementRepository,
  private val filterStore: ReimbursementFilterStore,
  private val categoryStore: ReimbursementCategoryStore,
  private val exporter: ReimbursementExportSink,
  private val backup: ReimbursementBackup,
  private val shareCoordinator: ShareCoordinator? = null,
  private val today: () -> LocalDate = { LocalDate.now() },
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val _state = MutableStateFlow(ReimbursementListUiState())
  val state: StateFlow<ReimbursementListUiState> = _state.asStateFlow()

  init {
    reload()
  }

  fun reload() {
    viewModelScope.launch {
      _state.update { it.copy(loading = true) }
      val records = runCatching { repository.getAll() }.getOrElse { emptyList() }
      val saved = runCatching { filterStore.load() }.getOrDefault(ReimbursementFilter())
      val customs = runCatching { categoryStore.load() }.getOrDefault(emptySet())
      // loading、records 与 visible/totals 必须在同一次 update 里落下去：
      // 否则 UI 会先读到 loading=false + 旧 visible，闪一下空列表。
      _state.update { current ->
        val next =
          current.copy(
            loading = false,
            records = records,
            filter = saved,
            filterExpanded = saved.isActive,
            categoryOptions = categoryOptions(records, customs),
            customCategories = customs,
            selectedKeys =
              current.selectedKeys.intersect(records.map { record -> record.key }.toSet()),
          )
        val now = today()
        val visible = saved.apply(records, now)
        next.copy(
          visible = visible,
          filterActive = saved.isActive,
          summary = saved.summary(now),
          totals = ReimbursementTotals.of(visible),
        )
      }
    }
  }

  /**
   * 重读 Room 并重算列表/合计，但**不置 loading**。
   *
   * 切到报销 tab 时调用：发票打包后自动导入的新行立刻可见，已有列表不会闪一下空。
   * 首次加载与云端恢复仍走 [reload]。
   */
  fun refresh() {
    viewModelScope.launch {
      val records = runCatching { repository.getAll() }.getOrElse { return@launch }
      _state.update { current ->
        current.copy(
          loading = false,
          records = records,
          categoryOptions = categoryOptions(records, current.customCategories),
          selectedKeys = current.selectedKeys.intersect(records.map { record -> record.key }.toSet()),
        )
      }
      recompute()
    }
  }

  fun toggleFilterExpanded() {
    _state.update { it.copy(filterExpanded = !it.filterExpanded) }
  }

  fun setDateMode(mode: ReimbursementDateMode) {
    updateFilter { current ->
      if (mode == ReimbursementDateMode.RANGE) {
        current.copy(dateMode = mode)
      } else {
        current.copy(dateMode = mode, dateFrom = null, dateTo = null)
      }
    }
  }

  fun setDateRange(from: LocalDate?, to: LocalDate?) {
    if (from == null || to == null || from.isAfter(to)) return
    updateFilter {
      it.copy(dateMode = ReimbursementDateMode.RANGE, dateFrom = from, dateTo = to)
    }
  }

  fun setProjectQuery(query: String) {
    updateFilter { it.copy(projectQuery = query) }
  }

  fun setCategories(categories: Set<String>) {
    updateFilter { it.copy(categories = categories) }
  }

  fun resetFilters() {
    updateFilter { ReimbursementFilter() }
  }

  /**
   * 新增自定义种类：立即进入下拉选项并持久化；返回规范化后的名称（空串返回 null）。
   *
   * 只增不删；与内置项或已有项同名时不会重复。
   */
  fun addCustomCategory(name: String): String? {
    val value = name.trim()
    if (value.isEmpty()) return null
    val customs = _state.value.customCategories + value
    _state.update {
      it.copy(
        customCategories = customs,
        categoryOptions = categoryOptions(it.records, customs),
      )
    }
    viewModelScope.launch { runCatching { categoryStore.save(customs) } }
    return value
  }

  /**
   * 编辑弹窗保存：只更新 category / note 两列，其他字段保持发票原值。
   *
   * 更新后从 Room 重新读一遍，列表与底部合计都按当前筛选重新计算。
   */
  fun updateEditable(key: String, category: String, note: String) {
    val value = category.trim().ifEmpty { ReimbursementCategory.OTHER }
    viewModelScope.launch {
      val updated =
        runCatching { repository.updateCategoryAndNote(key, value, note) }.getOrDefault(false)
      if (!updated) return@launch
      val records = runCatching { repository.getAll() }.getOrDefault(_state.value.records)
      _state.update {
        it.copy(
          records = records,
          categoryOptions = categoryOptions(records, it.customCategories),
        )
      }
      recompute()
    }
  }

  /** 开/关批量选择；关闭时清空勾选。 */
  fun setBatchMode(enabled: Boolean) {
    _state.update {
      it.copy(
        batchMode = enabled,
        selectedKeys = if (enabled) it.selectedKeys else emptySet(),
        actionMessage = null,
      )
    }
  }

  fun toggleSelection(key: String) {
    _state.update {
      if (key in it.selectedKeys) {
        it.copy(selectedKeys = it.selectedKeys - key)
      } else {
        it.copy(selectedKeys = it.selectedKeys + key)
      }
    }
  }

  /** 全选当前筛选结果；不清掉此前在其他筛选下勾选、当前不可见的行。 */
  fun selectAllVisible() {
    _state.update { it.copy(selectedKeys = it.selectedKeys + it.visible.map { record -> record.key }) }
  }

  /** 全不选：清整个集合，包括当前筛选里看不见的已选行。 */
  fun clearSelection() {
    _state.update { it.copy(selectedKeys = emptySet()) }
  }

  /** 导出当前筛选结果（表格顺序）；空列表不产生文件。 */
  fun exportVisible() {
    export(_state.value.visible)
  }

  /** 按表格顺序导出当前筛选结果里选中的行。 */
  fun exportSelected() {
    export(_state.value.selectedVisible)
  }

  /**
   * 导出后直接拉起系统分享面板（与工作记录一致）。
   *
   * 只导出内存里的行，不重读 Room；文件写到 files/exports，分享失败只追加原因，不再静默。
   */
  private fun export(records: List<ReimbursementRecord>) {
    if (records.isEmpty() || _state.value.exporting) return
    _state.update { it.copy(exporting = true, actionMessage = null) }
    viewModelScope.launch {
      val result = runCatching { withContext(ioDispatcher) { exporter.export(records) } }
      val file = result.getOrNull()
      if (file == null) {
        val error = result.exceptionOrNull()
        _state.update {
          it.copy(
            exporting = false,
            actionMessage = "导出失败：${error?.javaClass?.simpleName ?: "未知错误"}",
          )
        }
        return@launch
      }
      _state.update {
        it.copy(
          exporting = false,
          actionMessage = "已导出 ${records.size} 条：${file.name}（${formatSize(file.length())}）",
        )
      }
      shareExport(file)
    }
  }

  private fun shareExport(file: File) {
    val coordinator = shareCoordinator ?: return
    val outcome =
      runCatching { coordinator.share(file, XLSX_MIME, "分享报销统计") }
        .getOrElse {
          ShareOutcome(
            accepted = false,
            reason = "分享异常：${it.javaClass.simpleName}",
            message = "",
          )
        }
    if (!outcome.accepted) {
      _state.update {
        it.copy(actionMessage = "已导出 ${file.name}，分享失败：${outcome.reason ?: "未知原因"}")
      }
    }
  }

  /** 批量删除当前筛选结果里选中的行；一条 DELETE、一次写盘，然后重读 Room 刷新列表/合计。 */
  fun deleteSelected() {
    val keys = _state.value.selectedVisible.map { it.key }.toSet()
    if (keys.isEmpty() || _state.value.deleting) return
    _state.update { it.copy(deleting = true, actionMessage = null) }
    viewModelScope.launch {
      val deleted = runCatching { repository.deleteByKeys(keys) }.getOrDefault(0)
      val records = runCatching { repository.getAll() }.getOrDefault(_state.value.records)
      _state.update {
        it.copy(
          deleting = false,
          records = records,
          selectedKeys = it.selectedKeys - keys,
          categoryOptions = categoryOptions(records, it.customCategories),
          actionMessage = "已删除 $deleted 条",
        )
      }
      recompute()
    }
  }

  /** 打开云备份面板时调用：读取配置状态。 */
  fun refreshBackupStatus() {
    viewModelScope.launch {
      val configured = runCatching { backup.isConfigured() }.getOrDefault(false)
      _state.update { it.copy(backupConfigured = configured, backupMessage = null) }
    }
  }

  /** 立即备份：三份对象，成功/失败都写进 backupMessage。 */
  fun backupNow() {
    if (_state.value.backupBusy) return
    _state.update { it.copy(backupBusy = true, backupMessage = null) }
    viewModelScope.launch {
      val outcome =
        runCatching { withContext(ioDispatcher) { backup.backup() } }
          .getOrElse { error ->
            BackupOutcome.Failed(error.message ?: error.javaClass.simpleName)
          }
      _state.update { state ->
        state.copy(
          backupBusy = false,
          backupConfigured =
            if (outcome is BackupOutcome.Unconfigured) false else state.backupConfigured,
          backupMessage =
            when (outcome) {
              BackupOutcome.Unconfigured ->
                "未配置 OSS，请先在工作记录模块填写 Endpoint / Bucket / ID / Secret。"
              is BackupOutcome.Success ->
                "已备份 ${outcome.count} 条：${outcome.keys.joinToString("、")}"
              is BackupOutcome.Failed -> "备份失败：${outcome.message}"
            },
        )
      }
    }
  }

  /** 从云端恢复：成功后重读 Room，清空勾选并刷新列表/合计。 */
  fun restoreNow() {
    if (_state.value.backupBusy) return
    _state.update { it.copy(backupBusy = true, backupMessage = null) }
    viewModelScope.launch {
      val outcome =
        runCatching { withContext(ioDispatcher) { backup.restore() } }
          .getOrElse { error ->
            RestoreOutcome.Failed(error.message ?: error.javaClass.simpleName)
          }
      if (outcome is RestoreOutcome.Success) {
        val records = runCatching { repository.getAll() }.getOrDefault(_state.value.records)
        _state.update {
          it.copy(
            backupBusy = false,
            records = records,
            selectedKeys = emptySet(),
            categoryOptions = categoryOptions(records, it.customCategories),
            backupMessage = "已恢复 ${outcome.count} 条",
          )
        }
        recompute()
        return@launch
      }
      _state.update {
        it.copy(
          backupBusy = false,
          backupConfigured =
            if (outcome is RestoreOutcome.Unconfigured) false else it.backupConfigured,
          backupMessage =
            when (outcome) {
              RestoreOutcome.Unconfigured ->
                "未配置 OSS，请先在工作记录模块填写 Endpoint / Bucket / ID / Secret。"
              RestoreOutcome.Empty -> "云端还没有 reimbursements.json，先备份一次。"
              is RestoreOutcome.Failed -> "恢复失败：${outcome.message}"
              is RestoreOutcome.Success -> "已恢复 ${outcome.count} 条"
            },
        )
      }
    }
  }

  private fun formatSize(bytes: Long): String =
    when {
      bytes >= 1024L * 1024L -> "${bytes / (1024L * 1024L)} MB"
      bytes >= 1024L -> "${bytes / 1024L} KB"
      else -> "$bytes B"
    }

  private fun updateFilter(transform: (ReimbursementFilter) -> ReimbursementFilter) {
    val filter = transform(_state.value.filter)
    _state.update { it.copy(filter = filter) }
    recompute()
    viewModelScope.launch { runCatching { filterStore.save(filter) } }
  }

  private fun recompute() {
    val current = _state.value
    val now = today()
    val visible = current.filter.apply(current.records, now)
    _state.update {
      it.copy(
        visible = visible,
        filterActive = current.filter.isActive,
        summary = current.filter.summary(now),
        totals = ReimbursementTotals.of(visible),
      )
    }
  }

  /** 内置三项 + 自定义项 + 现有行里出现的种类；内置顺序固定，其余按名称排序。 */
  private fun categoryOptions(
    records: List<ReimbursementRecord>,
    customs: Set<String>,
  ): List<String> {
    val builtIn = ReimbursementCategory.BUILT_IN
    val extras =
      (customs + records.map { it.category })
        .distinct()
        .filterNot { it in builtIn }
        .sorted()
    return builtIn + extras
  }

  companion object {
    private const val XLSX_MIME =
      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    fun from(context: Context): ReimbursementViewModel {
      val appContext = context.applicationContext
      val repository = ReimbursementRepository.from(appContext)
      return ReimbursementViewModel(
        repository = repository,
        filterStore = DataStoreReimbursementFilterStore(appContext),
        categoryStore = DataStoreReimbursementCategoryStore(appContext),
        exporter = ReimbursementExporter(File(appContext.filesDir, "exports")),
        backup = ReimbursementBackupService(repository, createRecordSettingsStore(appContext)),
        shareCoordinator = shareCoordinator(appContext),
      )
    }
  }
}
