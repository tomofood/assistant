package com.example.assistant.ui.records

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.records.ExportTemplate
import com.example.assistant.records.LocationSuggestion
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordDateMode
import com.example.assistant.records.RecordFilter
import com.example.assistant.records.RecordReason
import com.example.assistant.records.RecordTotals
import com.example.assistant.records.WorkRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 工作记录列表（README §4.10）。
 *
 * 顶部可折叠筛选（日期 / 企业 / 地点 / 类别 / 事由），一行一条记录，底部合计；
 * 点行打开编辑弹窗，右上角「新增」建新记录、「导出」把当前筛选结果写成 xlsx。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecordsScreen(
  viewModel: RecordsViewModel,
  onOpenTemplates: () -> Unit = {},
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  var showRangePicker by remember { mutableStateOf(false) }
  var showBackupDialog by remember { mutableStateOf(false) }
  var showRestoreConfirm by remember { mutableStateOf(false) }
  var showDeleteConfirm by remember { mutableStateOf(false) }
  var showExportPicker by remember { mutableStateOf(false) }
  var exportSelectedMode by remember { mutableStateOf(false) }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        scope.launch {
          val (name, bytes) =
            withContext(Dispatchers.IO) {
              val displayName = queryDisplayName(context, uri) ?: "工作记录.xlsx"
              val content =
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                  }
                  .getOrNull()
              displayName to content
            }
          viewModel.importExcel(name, bytes ?: ByteArray(0))
        }
      }
    }

  Column(modifier = Modifier.fillMaxSize()) {
    CenterAlignedTopAppBar(
      title = { Text("工作记录") },
      actions = {
        TextButton(
          onClick = {
            showBackupDialog = true
            viewModel.refreshBackupStatus()
          },
        ) { Text("云备份") }
        TextButton(
          onClick = {
            exportSelectedMode = false
            showExportPicker = true
            viewModel.refreshTemplates()
          },
          enabled = !state.batchMode && state.visible.isNotEmpty() && !state.exporting,
        ) { Text(if (state.exporting) "导出中…" else "导出") }
        TextButton(onClick = viewModel::openCreate, enabled = !state.batchMode) { Text("新增") }
        TextButton(onClick = onOpenTemplates) { Text("导出模板") }
      },
    )

    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TextButton(
        onClick = { importLauncher.launch(OPEN_XLSX_MIME) },
        enabled = !state.batchMode && !state.importBusy,
        contentPadding = PaddingValues(horizontal = 4.dp),
      ) { Text(if (state.importBusy) "导入中…" else "从 Excel 导入") }
      Spacer(Modifier.weight(1f))
      Text("批量选择", style = MaterialTheme.typography.titleSmall)
      Spacer(Modifier.width(8.dp))
      Switch(checked = state.batchMode, onCheckedChange = viewModel::setBatchMode)
    }

    if (state.batchMode) {
      BatchToolbar(
        state = state,
        onSelectAll = viewModel::selectAllVisible,
        onClear = viewModel::clearSelection,
        onExport = {
          exportSelectedMode = true
          showExportPicker = true
          viewModel.refreshTemplates()
        },
        onDelete = { showDeleteConfirm = true },
      )
    }

    state.message?.let { message ->
      Surface(tonalElevation = 1.dp) {
        Text(
          message,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    FilterCard(
      state = state,
      onToggle = viewModel::toggleFilterExpanded,
      onDateMode = viewModel::setDateMode,
      onPickRange = { showRangePicker = true },
      onCompanyQuery = viewModel::setCompanyQuery,
      onLocationQuery = viewModel::setLocationQuery,
      onToggleCategory = { category ->
        val next =
          if (category in state.filter.categories) state.filter.categories - category
          else state.filter.categories + category
        viewModel.setCategories(next)
      },
      onToggleReason = { reason ->
        val next =
          if (reason in state.filter.reasons) state.filter.reasons - reason
          else state.filter.reasons + reason
        viewModel.setReasons(next)
      },
      onReset = viewModel::resetFilters,
    )
    HorizontalDivider()

    when {
      state.loading ->
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator()
        }

      state.visible.isEmpty() ->
        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
          Text(
            if (state.records.isEmpty()) "还没有工作记录，点右上角「新增」录入。"
            else "没有符合筛选条件的记录。",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

      else -> {
        ListHeader()
        LazyColumn(modifier = Modifier.weight(1f)) {
          items(state.visible, key = { it.id }) { record ->
            RecordRow(
              record = record,
              batchMode = state.batchMode,
              selected = record.id in state.selectedIds,
              onClick = {
                if (state.batchMode) viewModel.toggleSelection(record.id) else viewModel.openEdit(record)
              },
            )
          }
        }
      }
    }

    TotalBar(state.totals, state.filterActive)
  }

  if (showRangePicker) {
    RangePickerDialog(
      initialFrom = state.filter.dateFrom,
      initialTo = state.filter.dateTo,
      onDismiss = { showRangePicker = false },
      onConfirm = { from, to ->
        viewModel.setDateRange(from, to)
        showRangePicker = false
      },
    )
  }

  state.draft?.let { draft ->
    RecordEditDialog(
      draft = draft,
      categoryOptions = RecordCategory.BUILT_IN,
      companyOptions = state.companyOptions,
      locationOptions = state.locationOptions,
      reasonOptions = state.reasonOptions,
      onDraft = viewModel::updateDraft,
      onDismiss = viewModel::dismissDraft,
      onSave = viewModel::saveDraft,
    )
  }

  if (showBackupDialog) {
    RecordsBackupDialog(
      state = state,
      onBackup = viewModel::backupNow,
      onRestore = { showRestoreConfirm = true },
      onDismiss = { showBackupDialog = false },
    )
  }

  if (showRestoreConfirm) {
    AlertDialog(
      onDismissRequest = { showRestoreConfirm = false },
      title = { Text("从云端恢复") },
      text = {
        Text("会替换本地全部 ${state.records.size} 条工作记录，且不提供回退。确定继续？")
      },
      confirmButton = {
        TextButton(
          onClick = {
            showRestoreConfirm = false
            viewModel.restoreNow()
          }
        ) {
          Text("恢复", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { showRestoreConfirm = false }) { Text("取消") }
      },
    )
  }

  if (showDeleteConfirm) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      title = { Text("删除所选") },
      text = {
        Text("确定删除当前筛选结果中选中的 ${state.selectedVisible.size} 条？删除后不可恢复。")
      },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.deleteSelected()
            showDeleteConfirm = false
          }
        ) {
          Text("删除", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
      },
    )
  }

  if (showExportPicker) {
    TemplatePickerDialog(
      templates = state.templates,
      onSelect = { template ->
        if (exportSelectedMode) viewModel.exportSelected(template) else viewModel.export(template)
        showExportPicker = false
      },
      onDismiss = { showExportPicker = false },
    )
  }

  state.importPreview?.let { pending ->
    val rows = pending.outcome.rows.size
    val skipped = pending.outcome.skipped.size
    AlertDialog(
      onDismissRequest = viewModel::dismissImportPreview,
      title = { Text("导入工作记录") },
      text = {
        Column {
          Text(
            "文件：${pending.fileName}",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
          )
          Text("可导入 $rows 条，跳过 $skipped 条。")
          Text(
            "「替换全部」会先保存快照 records.before-import.json，" +
              "再清空本地 ${state.records.size} 条。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            "「合并」保留现有记录，七字段完全相同的行跳过。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      confirmButton = {
        TextButton(
          onClick = { viewModel.confirmImport(replace = true) },
          enabled = rows > 0 && !state.importBusy,
        ) {
          Text("替换全部", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        Row {
          TextButton(
            onClick = { viewModel.confirmImport(replace = false) },
            enabled = rows > 0 && !state.importBusy,
          ) { Text("合并") }
          TextButton(onClick = viewModel::dismissImportPreview) { Text("取消") }
        }
      },
    )
  }

  state.importError?.let { message ->
    AlertDialog(
      onDismissRequest = viewModel::dismissImportError,
      title = { Text("导入失败") },
      text = { Text(message) },
      confirmButton = {
        TextButton(onClick = viewModel::dismissImportError) { Text("知道了") }
      },
    )
  }

  state.importReport?.let { report ->
    AlertDialog(
      onDismissRequest = viewModel::dismissImportReport,
      title = { Text(report.title) },
      text = {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          Text(report.message, style = MaterialTheme.typography.bodyMedium)
          report.details.forEach { line ->
            Text(
              line,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      },
      confirmButton = {
        TextButton(onClick = viewModel::dismissImportReport) { Text("知道了") }
      },
    )
  }
}

// ------------------------------------------------------------------ 筛选栏

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterCard(
  state: RecordsUiState,
  onToggle: () -> Unit,
  onDateMode: (RecordDateMode) -> Unit,
  onPickRange: () -> Unit,
  onCompanyQuery: (String) -> Unit,
  onLocationQuery: (String) -> Unit,
  onToggleCategory: (String) -> Unit,
  onToggleReason: (String) -> Unit,
  onReset: () -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
    Column {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          if (state.filterActive) "筛选中" else "全部",
          style = MaterialTheme.typography.titleSmall,
          color =
            if (state.filterActive) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
        )
        Text(
          state.summary,
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          if (state.filterExpanded) "收起" else "展开",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }

      AnimatedVisibility(visible = state.filterExpanded) {
        Column(
          modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          GroupLabel("日期")
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            DateChip("全部", RecordDateMode.ALL, state.filter, onDateMode)
            DateChip("本月", RecordDateMode.THIS_MONTH, state.filter, onDateMode)
            DateChip("上月", RecordDateMode.LAST_MONTH, state.filter, onDateMode)
            DateChip("本年", RecordDateMode.THIS_YEAR, state.filter, onDateMode)
            DateChip("上年", RecordDateMode.LAST_YEAR, state.filter, onDateMode)
            FilterChip(
              selected = state.filter.dateMode == RecordDateMode.RANGE,
              onClick = onPickRange,
              label = { Text(rangeChipLabel(state.filter)) },
            )
          }

          GroupLabel("企业名称")
          OutlinedTextField(
            value = state.filter.companyQuery,
            onValueChange = onCompanyQuery,
            singleLine = true,
            placeholder = { Text("包含…") },
            modifier = Modifier.fillMaxWidth(),
          )

          GroupLabel("地点")
          OutlinedTextField(
            value = state.filter.locationQuery,
            onValueChange = onLocationQuery,
            singleLine = true,
            placeholder = { Text("包含…") },
            modifier = Modifier.fillMaxWidth(),
          )

          GroupLabel("报告类别")
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            RecordCategory.BUILT_IN.forEach { category ->
              FilterChip(
                selected = category in state.filter.categories,
                onClick = { onToggleCategory(category) },
                label = { Text(category) },
              )
            }
          }

          GroupLabel("事由")
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            state.reasonOptions.forEach { reason ->
              FilterChip(
                selected = reason in state.filter.reasons,
                onClick = { onToggleReason(reason) },
                label = { Text(reason) },
              )
            }
          }

          if (state.filterActive) {
            TextButton(onClick = onReset) { Text("清除筛选") }
          }
        }
      }
    }
  }
}

@Composable
private fun DateChip(
  label: String,
  mode: RecordDateMode,
  filter: RecordFilter,
  onDateMode: (RecordDateMode) -> Unit,
) {
  FilterChip(
    selected = filter.dateMode == mode,
    onClick = { onDateMode(mode) },
    label = { Text(label) },
  )
}

private fun rangeChipLabel(filter: RecordFilter): String =
  if (filter.dateMode == RecordDateMode.RANGE && filter.dateFrom != null && filter.dateTo != null) {
    "${filter.dateFrom} ~ ${filter.dateTo}"
  } else {
    "起止日期"
  }

@Composable
private fun GroupLabel(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangePickerDialog(
  initialFrom: LocalDate?,
  initialTo: LocalDate?,
  onDismiss: () -> Unit,
  onConfirm: (LocalDate, LocalDate) -> Unit,
) {
  val pickerState =
    rememberDateRangePickerState(
      initialSelectedStartDateMillis = initialFrom?.toUtcMillis(),
      initialSelectedEndDateMillis = initialTo?.toUtcMillis(),
    )
  DatePickerDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      TextButton(
        onClick = {
          val start = pickerState.selectedStartDateMillis?.toUtcDate()
          val end = pickerState.selectedEndDateMillis?.toUtcDate()
          if (start != null && end != null) onConfirm(start, end)
        }
      ) { Text("确定") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  ) {
    DateRangePicker(state = pickerState, modifier = Modifier.height(520.dp))
  }
}

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate(): LocalDate =
  Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

// ------------------------------------------------------------------ 批量选择

@Composable
private fun BatchToolbar(
  state: RecordsUiState,
  onSelectAll: () -> Unit,
  onClear: () -> Unit,
  onExport: () -> Unit,
  onDelete: () -> Unit,
) {
  val canAct = state.selectedVisible.isNotEmpty()
  Surface(tonalElevation = 2.dp) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          "已选 ${state.selectedVisible.size} 条",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.titleSmall,
        )
        TextButton(onClick = onSelectAll) { Text("全选") }
        TextButton(onClick = onClear) { Text("全不选") }
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onExport, enabled = canAct && !state.exporting) {
          Text(if (state.exporting) "导出中…" else "导出所选")
        }
        TextButton(onClick = onDelete, enabled = canAct && !state.deleting) {
          Text("删除所选", color = MaterialTheme.colorScheme.error)
        }
      }
      state.actionMessage?.let { message ->
        Text(
          message,
          modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

// ------------------------------------------------------------------ 列表与合计

@Composable
private fun ListHeader() {
  Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
    Text(
      "日期",
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      "企业 / 地点 · 类别 · 事由",
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      "费用",
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.End,
    )
  }
  HorizontalDivider()
}

@Composable
private fun RecordRow(
  record: WorkRecord,
  batchMode: Boolean,
  selected: Boolean,
  onClick: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.Top,
  ) {
    if (batchMode) {
      Checkbox(checked = selected, onCheckedChange = { onClick() })
      Spacer(Modifier.width(4.dp))
    }
    Text(
      dateLabel(record.date),
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.bodySmall,
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        record.company.ifBlank { "—" },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        listOf(record.location, record.category, record.reason)
          .filter { it.isNotBlank() }
          .joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (record.note.isNotBlank()) {
        Text(
          record.note,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Spacer(Modifier.width(8.dp))
    Text(
      moneyLabel(record.feeCents.toLong()),
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.End,
    )
  }
  HorizontalDivider()
}

@Composable
private fun TotalBar(totals: RecordTotals, filterActive: Boolean) {
  Surface(tonalElevation = 3.dp) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        totalLine(totals.count, totals.feeCents),
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.titleSmall,
      )
      if (filterActive) {
        Text(
          "已筛选",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}

// ------------------------------------------------------------------ 编辑弹窗

/** 下拉候选；[badge] 非空时在名称右侧显示（地点用「该企业」）。 */
private data class Suggestion(val value: String, val badge: String? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordEditDialog(
  draft: RecordDraft,
  categoryOptions: List<String>,
  companyOptions: List<String>,
  locationOptions: List<LocationSuggestion>,
  reasonOptions: List<String>,
  onDraft: ((RecordDraft) -> RecordDraft) -> Unit,
  onDismiss: () -> Unit,
  onSave: () -> Unit,
) {
  var showDatePicker by remember { mutableStateOf(false) }
  var showCustomReason by remember { mutableStateOf(false) }

  Dialog(onDismissRequest = onDismiss) {
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          if (draft.id == null) "新增工作记录" else "编辑工作记录",
          style = MaterialTheme.typography.titleMedium,
        )

        DropdownField(
          label = "日期",
          value = dateLabel(draft.date),
          options = emptyList(),
          onSelect = {},
          onClickOverride = { showDatePicker = true },
        )

        AutocompleteField(
          label = "企业名称",
          value = draft.company,
          options = companyOptions.map { Suggestion(it) },
          onChange = { value -> onDraft { it.copy(company = value) } },
        )

        AutocompleteField(
          label = "地点",
          value = draft.location,
          options =
            locationOptions.map { Suggestion(it.value, if (it.fromCompany) "该企业" else null) },
          onChange = { value -> onDraft { it.copy(location = value) } },
        )

        DropdownField(
          label = "报告类别",
          value = draft.category,
          options = categoryOptions,
          onSelect = { value -> onDraft { it.copy(category = value) } },
        )

        DropdownField(
          label = "事由",
          value = draft.reason,
          options = reasonOptions,
          onSelect = { value -> onDraft { it.copy(reason = value) } },
          customEntry = { showCustomReason = true },
        )

        OutlinedTextField(
          value = draft.feeText,
          onValueChange = { value -> onDraft { it.copy(feeText = value, error = null) } },
          singleLine = true,
          prefix = { Text("¥") },
          placeholder = { Text("0") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
          value = draft.note,
          onValueChange = { value -> onDraft { it.copy(note = value) } },
          singleLine = true,
          placeholder = { Text("备注") },
          modifier = Modifier.fillMaxWidth(),
        )

        draft.error?.let { error ->
          Text(
            error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(onClick = onDismiss) { Text("取消") }
          Spacer(Modifier.width(8.dp))
          Button(onClick = onSave) { Text("保存") }
        }
      }
    }
  }

  if (showDatePicker) {
    val pickerState =
      rememberDatePickerState(
        initialSelectedDateMillis = draft.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
      )
    DatePickerDialog(
      onDismissRequest = { showDatePicker = false },
      confirmButton = {
        TextButton(
          onClick = {
            pickerState.selectedDateMillis?.toUtcDate()?.let { date ->
              onDraft { it.copy(date = date) }
            }
            showDatePicker = false
          }
        ) { Text("确定") }
      },
      dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("取消") } },
    ) {
      DatePicker(state = pickerState)
    }
  }

  if (showCustomReason) {
    CustomReasonDialog(
      onDismiss = { showCustomReason = false },
      onConfirm = { reason ->
        onDraft { it.copy(reason = reason) }
        showCustomReason = false
      },
    )
  }
}

/** 可下拉的按钮；[onClickOverride] 用于日期这种改走日期选择器的字段。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DropdownField(
  label: String,
  value: String,
  options: List<String>,
  onSelect: (String) -> Unit,
  onClickOverride: (() -> Unit)? = null,
  customEntry: (() -> Unit)? = null,
) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    OutlinedButton(
      onClick = { if (onClickOverride != null) onClickOverride() else expanded = true },
      modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
      Text(
        "$label：$value",
        modifier = Modifier.weight(1f),
        textAlign = TextAlign.Start,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text("▾")
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      options.forEach { option ->
        DropdownMenuItem(
          text = { Text(option) },
          onClick = {
            onSelect(option)
            expanded = false
          },
        )
      }
      if (customEntry != null) {
        HorizontalDivider()
        DropdownMenuItem(
          text = { Text("自定义…") },
          onClick = {
            expanded = false
            customEntry()
          },
        )
      }
    }
  }
}

/**
 * 文本输入 + 候选下拉：打字即时过滤（忽略大小写），点候选回填。
 *
 * 企业名称与地点共用这一个实现；地点候选带「该企业」徽章（由 [Suggestion.badge] 传入）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutocompleteField(
  label: String,
  value: String,
  options: List<Suggestion>,
  onChange: (String) -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  val query = value.trim()
  val filtered =
    remember(query, options) {
      options
        .filter { query.isEmpty() || it.value.contains(query, ignoreCase = true) }
        .distinctBy { it.value.lowercase() }
        .take(8)
    }

  ExposedDropdownMenuBox(
    expanded = expanded && filtered.isNotEmpty(),
    onExpandedChange = { expanded = it },
  ) {
    OutlinedTextField(
      value = value,
      onValueChange = {
        onChange(it)
        expanded = true
      },
      label = { Text(label) },
      singleLine = true,
      trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
      modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryEditable),
    )
    ExposedDropdownMenu(
      expanded = expanded && filtered.isNotEmpty(),
      onDismissRequest = { expanded = false },
    ) {
      filtered.forEach { option ->
        DropdownMenuItem(
          text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(
                option.value,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              option.badge?.let { badge ->
                Spacer(Modifier.width(8.dp))
                Text(
                  badge,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
            }
          },
          onClick = {
            onChange(option.value)
            expanded = false
          },
        )
      }
    }
  }
}

@Composable
private fun TemplatePickerDialog(
  templates: List<ExportTemplate>,
  onSelect: (ExportTemplate) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("选择导出模板") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        templates.forEach { template ->
          TextButton(onClick = { onSelect(template) }, modifier = Modifier.fillMaxWidth()) {
            Text("${template.name}（${template.columns.size} 列）")
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  )
}

@Composable
private fun RecordsBackupDialog(
  state: RecordsUiState,
  onBackup: () -> Unit,
  onRestore: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("云端备份") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state.backupConfigured) {
          null -> Text("正在读取 OSS 配置…")
          false -> Text("未配置 OSS。请先在「设置」页填写 Endpoint / Bucket / ID / Secret。")
          true -> {
            Text("本地共 ${state.records.size} 条工作记录。")
            Text(
              "备份写 records.json / 快照 / manifest；恢复会用云端数据替换本地全部记录，不提供回退。",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (state.backupBusy) {
          Text("处理中…", style = MaterialTheme.typography.bodySmall)
        }
        state.backupMessage?.let { message ->
          Text(message, style = MaterialTheme.typography.bodySmall)
        }
        if (state.backupConfigured == true) {
          TextButton(onClick = onRestore, enabled = !state.backupBusy) {
            Text("从云端恢复")
          }
        }
      }
    },
    confirmButton = {
      if (state.backupConfigured == true) {
        TextButton(onClick = onBackup, enabled = !state.backupBusy) { Text("立即备份") }
      } else {
        TextButton(onClick = onDismiss) { Text("知道了") }
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
  )
}


@Composable
private fun CustomReasonDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
  var text by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("自定义事由") },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        placeholder = { Text("事由名称") },
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) {
        Text("确定")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  )
}

private fun queryDisplayName(context: Context, uri: Uri): String? =
  context.contentResolver
    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    ?.use { cursor ->
      if (cursor.moveToFirst()) cursor.getString(0) else null
    }

private val OPEN_XLSX_MIME =
  arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/zip",
    "application/octet-stream",
  )
