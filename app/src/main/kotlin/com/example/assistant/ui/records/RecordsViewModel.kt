package com.example.assistant.ui.records

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.backup.RecordsBackup
import com.example.assistant.backup.RecordsBackupOutcome
import com.example.assistant.backup.RecordsBackupService
import com.example.assistant.backup.RecordsRestoreOutcome
import com.example.assistant.data.records.ExportTemplateStore
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.records.createExportTemplateStore
import com.example.assistant.data.settings.createRecordSettingsStore
import com.example.assistant.invoice.AmountInput
import com.example.assistant.invoice.AmountParse
import com.example.assistant.records.LocationSuggestion
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordDateMode
import com.example.assistant.records.RecordExportSink
import com.example.assistant.records.RecordExporter
import com.example.assistant.records.RecordFilter
import com.example.assistant.records.RecordReason
import com.example.assistant.records.RecordSuggestions
import com.example.assistant.records.RecordTotals
import com.example.assistant.records.WorkRecord
import com.example.assistant.records.ExportTemplate
import com.example.assistant.records.ExportTemplates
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

/** 编辑弹窗的草稿；[id] 为 null 表示新增。 */
data class RecordDraft(
  val id: Long? = null,
  val date: LocalDate,
  val company: String = "",
  val location: String = "",
  val category: String = RecordCategory.REPORT,
  val reason: String = RecordReason.PHOTO,
  val feeText: String = "",
  val note: String = "",
  val error: String? = null,
)

/** 工作记录页状态：全量记录、筛选后行、合计、下拉候选与编辑草稿。 */
data class RecordsUiState(
  val loading: Boolean = true,
  val records: List<WorkRecord> = emptyList(),
  val visible: List<WorkRecord> = emptyList(),
  val filter: RecordFilter = RecordFilter(),
  val filterExpanded: Boolean = false,
  val filterActive: Boolean = false,
  val summary: String = "全部",
  val totals: RecordTotals = RecordTotals(count = 0, feeCents = 0),
  val companyOptions: List<String> = emptyList(),
  val locationOptions: List<LocationSuggestion> = emptyList(),
  val reasonOptions: List<String> = RecordReason.PRESETS,
  val draft: RecordDraft? = null,
  val exporting: Boolean = false,
  val message: String? = null,
  val templates: List<ExportTemplate> = listOf(ExportTemplates.DEFAULT),
  val batchMode: Boolean = false,
  val selectedIds: Set<Long> = emptySet(),
  val deleting: Boolean = false,
  val actionMessage: String? = null,
  val backupConfigured: Boolean? = null,
  val backupBusy: Boolean = false,
  val backupMessage: String? = null,
) {
  /** 当前筛选结果中真正被选中的行；批量导出/删除只作用于它。 */
  val selectedVisible: List<WorkRecord>
    get() = visible.filter { it.id in selectedIds }
}

/**
 * 工作记录页的编排：Room → 内存筛选 → 列表/合计；新增与编辑走同一个草稿。
 *
 * 保存只做三件事：费用解析（空 → 0，解析不出不保存）、trim、落库后重读 Room。
 * 筛选条件本轮不持久化（切 tab 由外层 ViewModel 保留）。
 */
class RecordsViewModel(
  private val repository: WorkRecordRepository,
  private val exporter: RecordExportSink,
  private val backup: RecordsBackup,
  private val templateStore: ExportTemplateStore,
  private val today: () -> LocalDate = { LocalDate.now() },
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val _state = MutableStateFlow(RecordsUiState())
  val state: StateFlow<RecordsUiState> = _state.asStateFlow()

  init {
    reload()
  }

  fun reload() {
    viewModelScope.launch {
      _state.update { it.copy(loading = true) }
      val records = runCatching { repository.getAll() }.getOrElse { emptyList() }
      val templates =
        runCatching { templateStore.load() }.getOrDefault(listOf(ExportTemplates.DEFAULT))
      _state.update {
        it.copy(
          loading = false,
          records = records,
          templates = templates,
          selectedIds = it.selectedIds.intersect(records.map { record -> record.id }.toSet()),
        )
      }
      refreshOptions()
      recompute()
    }
  }

  fun toggleFilterExpanded() {
    _state.update { it.copy(filterExpanded = !it.filterExpanded) }
  }

  fun setDateMode(mode: RecordDateMode) {
    updateFilter { current ->
      if (mode == RecordDateMode.RANGE) current.copy(dateMode = mode)
      else current.copy(dateMode = mode, dateFrom = null, dateTo = null)
    }
  }

  fun setDateRange(from: LocalDate?, to: LocalDate?) {
    if (from == null || to == null || from.isAfter(to)) return
    updateFilter { it.copy(dateMode = RecordDateMode.RANGE, dateFrom = from, dateTo = to) }
  }

  fun setCompanyQuery(value: String) = updateFilter { it.copy(companyQuery = value) }

  fun setLocationQuery(value: String) = updateFilter { it.copy(locationQuery = value) }

  fun setCategories(categories: Set<String>) = updateFilter { it.copy(categories = categories) }

  fun setReasons(reasons: Set<String>) = updateFilter { it.copy(reasons = reasons) }

  fun resetFilters() = updateFilter { RecordFilter() }

  // ---------------------------------------------------------------- 编辑草稿

  fun openCreate() {
    val draft = RecordDraft(date = today())
    _state.update { it.copy(draft = draft, message = null) }
    refreshDraftSuggestions(draft)
  }

  fun openEdit(record: WorkRecord) {
    val draft =
      RecordDraft(
        id = record.id,
        date = record.date ?: today(),
        company = record.company,
        location = record.location,
        category = record.category,
        reason = record.reason,
        feeText = AmountInput.format(record.feeCents),
        note = record.note,
      )
    _state.update { it.copy(draft = draft, message = null) }
    refreshDraftSuggestions(draft)
  }

  fun updateDraft(transform: (RecordDraft) -> RecordDraft) {
    val current = _state.value.draft ?: return
    val next = transform(current)
    _state.update { it.copy(draft = next) }
    if (next.company != current.company) refreshDraftSuggestions(next)
  }

  fun dismissDraft() {
    _state.update { it.copy(draft = null) }
  }

  /** 保存草稿：费用留空按 0，解析不出拒绝保存并留在弹窗里。 */
  fun saveDraft() {
    val draft = _state.value.draft ?: return
    val fee =
      when (val parsed = AmountInput.parse(draft.feeText)) {
        AmountParse.Blank -> 0
        is AmountParse.Cents -> parsed.value
        AmountParse.Invalid -> {
          _state.update { it.copy(draft = draft.copy(error = "费用格式不正确，最多两位小数")) }
          return
        }
      }
    val existing = _state.value.records.firstOrNull { it.id == draft.id }
    val record =
      WorkRecord(
        id = draft.id ?: 0L,
        date = draft.date,
        company = draft.company.trim(),
        location = draft.location.trim(),
        category = RecordCategory.normalize(draft.category),
        reason = draft.reason.trim().ifEmpty { RecordReason.PHOTO },
        feeCents = fee,
        note = draft.note.trim(),
        extras = existing?.extras ?: emptyMap(),
      )
    viewModelScope.launch {
      val saved =
        runCatching {
          if (draft.id == null) {
            repository.add(record)
            true
          } else {
            repository.update(record)
          }
        }.getOrDefault(false)
      if (!saved) {
        _state.update { it.copy(draft = draft.copy(error = "保存失败，请重试")) }
        return@launch
      }
      val records = runCatching { repository.getAll() }.getOrDefault(_state.value.records)
      _state.update { it.copy(records = records, draft = null) }
      refreshOptions()
      recompute()
    }
  }

  // ---------------------------------------------------------------- 导出

  /** 导出当前筛选结果（表格顺序）；空列表不产生文件。 */
  fun export(template: ExportTemplate = defaultTemplate()) {
    val rows = _state.value.visible
    if (rows.isEmpty() || _state.value.exporting) return
    _state.update { it.copy(exporting = true, message = null) }
    viewModelScope.launch {
      val result = runCatching { withContext(ioDispatcher) { exporter.export(rows, template) } }
      _state.update { current ->
        current.copy(
          exporting = false,
          message =
            result.fold(
              onSuccess = { file -> "已导出 ${rows.size} 条：${file.name}（${formatSize(file.length())}）" },
              onFailure = { error -> "导出失败：${error.javaClass.simpleName}" },
            ),
        )
      }
    }
  }

  // ---------------------------------------------------------------- 批量选择

  /** 开/关批量选择；关闭时清空勾选。 */
  fun setBatchMode(enabled: Boolean) {
    _state.update {
      it.copy(
        batchMode = enabled,
        selectedIds = if (enabled) it.selectedIds else emptySet(),
        actionMessage = null,
      )
    }
  }

  fun toggleSelection(id: Long) {
    _state.update {
      if (!it.batchMode) {
        it
      } else if (id in it.selectedIds) {
        it.copy(selectedIds = it.selectedIds - id)
      } else {
        it.copy(selectedIds = it.selectedIds + id)
      }
    }
  }

  /** 全选当前筛选结果；不清掉此前在其他筛选下勾选、当前不可见的行。 */
  fun selectAllVisible() {
    _state.update {
      it.copy(selectedIds = it.selectedIds + it.visible.map { record -> record.id })
    }
  }

  /** 全不选：清整个集合，包括当前筛选里看不见的已选行。 */
  fun clearSelection() {
    _state.update { it.copy(selectedIds = emptySet()) }
  }

  /** 按表格顺序导出当前筛选结果里选中的行，复用 [RecordExporter]。 */
  fun exportSelected(template: ExportTemplate = defaultTemplate()) {
    val rows = _state.value.selectedVisible
    if (rows.isEmpty() || _state.value.exporting) return
    _state.update { it.copy(exporting = true, actionMessage = null) }
    viewModelScope.launch {
      val result = runCatching { withContext(ioDispatcher) { exporter.export(rows, template) } }
      _state.update { current ->
        current.copy(
          exporting = false,
          actionMessage =
            result.fold(
              onSuccess = { file ->
                "已导出 ${rows.size} 条：${file.name}（${formatSize(file.length())}）"
              },
              onFailure = { error -> "导出失败：${error.javaClass.simpleName}" },
            ),
        )
      }
    }
  }

  /** 打开模板选择前刷新 DataStore（模板编辑器可能刚改过）。 */
  fun refreshTemplates() {
    viewModelScope.launch {
      val templates =
        runCatching { templateStore.load() }.getOrDefault(listOf(ExportTemplates.DEFAULT))
      _state.update { it.copy(templates = templates) }
    }
  }

  private fun defaultTemplate(): ExportTemplate =
    _state.value.templates.firstOrNull() ?: ExportTemplates.DEFAULT

  /** 批量删除当前筛选结果里选中的行；一条 DELETE、一次写盘，然后重读 Room。 */
  fun deleteSelected() {
    val ids = _state.value.selectedVisible.map { it.id }.toSet()
    if (ids.isEmpty() || _state.value.deleting) return
    _state.update { it.copy(deleting = true, actionMessage = null) }
    viewModelScope.launch {
      val deleted = runCatching { repository.deleteByIds(ids) }.getOrDefault(0)
      val records = runCatching { repository.getAll() }.getOrDefault(_state.value.records)
      _state.update {
        it.copy(
          deleting = false,
          records = records,
          selectedIds = it.selectedIds - ids,
          actionMessage = "已删除 $deleted 条",
        )
      }
      refreshOptions()
      recompute()
    }
  }

  // ---------------------------------------------------------------- 云备份

  fun refreshBackupStatus() {
    viewModelScope.launch {
      val configured = runCatching { backup.isConfigured() }.getOrDefault(false)
      _state.update { it.copy(backupConfigured = configured) }
    }
  }

  fun backupNow() {
    if (_state.value.backupBusy) return
    _state.update { it.copy(backupBusy = true, backupMessage = null) }
    viewModelScope.launch {
      val outcome =
        runCatching { backup.backup() }
          .getOrElse { error ->
            RecordsBackupOutcome.Failed(error.message ?: error.javaClass.simpleName)
          }
      _state.update { current ->
        current.copy(
          backupBusy = false,
          backupConfigured =
            if (outcome is RecordsBackupOutcome.Unconfigured) false else current.backupConfigured,
          backupMessage =
            when (outcome) {
              RecordsBackupOutcome.Unconfigured -> "OSS 未配置，请先在设置页填写"
              is RecordsBackupOutcome.Success -> "已备份 ${outcome.count} 条到云端"
              is RecordsBackupOutcome.Failed -> "备份失败：${outcome.message}"
            },
        )
      }
    }
  }

  fun restoreNow() {
    if (_state.value.backupBusy) return
    _state.update { it.copy(backupBusy = true, backupMessage = null) }
    viewModelScope.launch {
      val outcome =
        runCatching { backup.restore() }
          .getOrElse { error ->
            RecordsRestoreOutcome.Failed(error.message ?: error.javaClass.simpleName)
          }
      when (outcome) {
        RecordsRestoreOutcome.Unconfigured ->
          _state.update {
            it.copy(
              backupBusy = false,
              backupConfigured = false,
              backupMessage = "OSS 未配置，请先在设置页填写",
            )
          }
        RecordsRestoreOutcome.Empty ->
          _state.update { it.copy(backupBusy = false, backupMessage = "云端没有 records.json") }
        is RecordsRestoreOutcome.Failed ->
          _state.update {
            it.copy(backupBusy = false, backupMessage = "恢复失败：${outcome.message}")
          }
        is RecordsRestoreOutcome.Success -> {
          val records = runCatching { repository.getAll() }.getOrDefault(_state.value.records)
          _state.update {
            it.copy(
              records = records,
              draft = null,
              selectedIds = emptySet(),
              backupBusy = false,
              backupMessage = "已从云端恢复 ${outcome.count} 条",
            )
          }
          refreshOptions()
          recompute()
        }
      }
    }
  }

  // ---------------------------------------------------------------- 内部

  private fun updateFilter(transform: (RecordFilter) -> RecordFilter) {
    _state.update { it.copy(filter = transform(it.filter)) }
    recompute()
  }

  private fun recompute() {
    val current = _state.value
    val now = today()
    val visible = current.filter.apply(current.records, now)
    _state.update {
      it.copy(
        visible = visible,
        filterActive = it.filter.isActive,
        summary = it.filter.summary(now),
        totals = RecordTotals.of(visible),
      )
    }
  }

  private fun refreshOptions() {
    val records = _state.value.records
    _state.update {
      it.copy(
        companyOptions = RecordSuggestions.companies(records),
        reasonOptions = RecordSuggestions.reasons(records),
      )
    }
    _state.value.draft?.let(::refreshDraftSuggestions)
  }

  private fun refreshDraftSuggestions(draft: RecordDraft) {
    val locations = RecordSuggestions.locations(_state.value.records, draft.company)
    _state.update { it.copy(locationOptions = locations) }
  }

  private fun formatSize(bytes: Long): String =
    when {
      bytes >= 1024L * 1024L -> "${bytes / (1024L * 1024L)} MB"
      bytes >= 1024L -> "${bytes / 1024L} KB"
      else -> "$bytes B"
    }

  companion object {
    fun from(context: Context): RecordsViewModel {
      val appContext = context.applicationContext
      val repository = WorkRecordRepository.from(appContext)
      return RecordsViewModel(
        repository = repository,
        exporter = RecordExporter(File(appContext.filesDir, "exports")),
        backup =
          RecordsBackupService(
            repository = repository,
            settingsStore = createRecordSettingsStore(appContext),
          ),
        templateStore = createExportTemplateStore(appContext),
      )
    }
  }
}
