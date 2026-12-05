package com.example.assistant.ui.records

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Create
import androidx.compose.material3.Icon
import com.example.assistant.ui.components.AppConfirmDialog
import com.example.assistant.ui.components.AppDateRangePickerDialog
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.components.ButtonIcon
import com.example.assistant.ui.components.BatchToolbar
import com.example.assistant.ui.components.FilterCard
import com.example.assistant.ui.components.TableColumn
import com.example.assistant.ui.components.TableDataRow
import com.example.assistant.ui.components.TableHeader
import com.example.assistant.ui.format.dateLabel
import com.example.assistant.ui.format.moneyLabel
import com.example.assistant.ui.format.totalLine
import com.example.assistant.ui.theme.Dimens
import com.example.assistant.records.RecordCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 工作记录列表（README §4.10）。
 *
 * 第一行左侧是标题，右侧依次「云备份 / 导入 / 导出」；下方是可折叠筛选，底部合计与「新增」。
 * 点行打开编辑弹窗，导出会把当前筛选结果写成 xlsx 并拉起系统分享。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
/** 工作记录列表的列定义：整行一起横滑，备注放最后。 */
private val recordColumns =
  listOf(
    TableColumn("日期", Dimens.columnDate),
    TableColumn("企业名称", Dimens.columnCompany),
    TableColumn("地点", Dimens.columnLocation),
    TableColumn("类别", Dimens.columnCategory),
    TableColumn("事由", Dimens.columnReason),
    TableColumn("费用", Dimens.amountColumn, TextAlign.End),
    TableColumn("备注", Dimens.columnNoteShort),
  )

@Composable
fun RecordsScreen(
  viewModel: RecordsViewModel,
  onOpenTemplates: () -> Unit = {},
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val tableScroll = rememberScrollState()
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

  var exportMenuExpanded by remember { mutableStateOf(false) }

  AppScaffold(
    title = "工作记录",
    leadingTitle = true,
    actions = {
      TextButton(
        onClick = {
          showBackupDialog = true
          viewModel.refreshBackupStatus()
        },
      ) {
        Text("云备份")
      }
      TextButton(
        onClick = { importLauncher.launch(OPEN_XLSX_MIME) },
        enabled = !state.batchMode && !state.importBusy,
      ) {
        Text(if (state.importBusy) "导入中…" else "导入")
      }
      Box {
        TextButton(
          onClick = { exportMenuExpanded = true },
          enabled = !state.batchMode && state.visible.isNotEmpty() && !state.exporting,
        ) {
          Text(if (state.exporting) "导出中…" else "导出")
        }
        DropdownMenu(
          expanded = exportMenuExpanded,
          onDismissRequest = { exportMenuExpanded = false },
        ) {
          DropdownMenuItem(
            text = { Text("导出当前筛选") },
            enabled = state.visible.isNotEmpty(),
            onClick = {
              exportMenuExpanded = false
              exportSelectedMode = false
              showExportPicker = true
              viewModel.refreshTemplates()
            },
          )
          DropdownMenuItem(
            text = { Text("导出模板…") },
            onClick = {
              exportMenuExpanded = false
              onOpenTemplates()
            },
          )
        }
      }
    },
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Outlined.List,
        contentDescription = null,
        modifier = Modifier.size(20.dp).padding(end = Dimens.xs),
      )
      Text("批量选择", style = MaterialTheme.typography.titleSmall)
      Spacer(Modifier.weight(1f))
      Switch(checked = state.batchMode, onCheckedChange = viewModel::setBatchMode)
    }

    if (state.batchMode) {
      BatchToolbar(
        selectedCount = state.selectedVisible.size,
        exporting = state.exporting,
        deleting = state.deleting,
        message = state.actionMessage,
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
          modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = 6.dp),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    FilterCard(
      filterActive = state.filterActive,
      summary = state.summary,
      expanded = state.filterExpanded,
      onToggle = viewModel::toggleFilterExpanded,
      onReset = viewModel::resetFilters,
    ) {
      RecordFilterFields(
        state = state,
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
      )
    }
    HorizontalDivider()

    when {
      state.loading ->
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator()
        }

      state.visible.isEmpty() ->
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
          Column(
            modifier = Modifier.padding(Dimens.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Dimens.xs),
          ) {
            Icon(
              imageVector = Icons.Outlined.Create,
              contentDescription = null,
              modifier = Modifier.size(64.dp),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              if (state.records.isEmpty()) "还没有工作记录，点下方「新增」录入。"
              else "没有符合筛选条件的记录。",
              textAlign = TextAlign.Center,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

      else -> {
        TableHeader(
          columns = recordColumns,
          scrollState = tableScroll,
          leading = {
            if (state.batchMode) Spacer(Modifier.width(Dimens.checkboxSlot + 4.dp))
          },
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
          items(state.visible, key = { it.id }) { record ->
            TableDataRow(
              columns = recordColumns,
              values =
                listOf(
                  dateLabel(record.date),
                  record.company.ifBlank { "—" },
                  record.location.ifBlank { "—" },
                  record.category,
                  record.reason,
                  moneyLabel(record.feeCents.toLong()),
                  record.note,
                ),
              scrollState = tableScroll,
              onClick = {
                if (state.batchMode) viewModel.toggleSelection(record.id)
                else viewModel.openEdit(record)
              },
              leading = {
                if (state.batchMode) {
                  Checkbox(
                    checked = record.id in state.selectedIds,
                    onCheckedChange = { viewModel.toggleSelection(record.id) },
                  )
                  Spacer(Modifier.width(4.dp))
                }
              },
            )
          }
        }
      }
    }

    Surface(tonalElevation = 3.dp) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.sm, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            totalLine(state.totals.count, state.totals.feeCents, "条"),
            style = MaterialTheme.typography.titleSmall,
          )
          if (state.filterActive) {
            Text(
              "已筛选",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
        Button(onClick = viewModel::openCreate, enabled = !state.batchMode) {
          ButtonIcon(Icons.Outlined.Add)
          Text("新增")
        }
      }
    }
    }
  }

  if (showRangePicker) {
    AppDateRangePickerDialog(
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
    AppConfirmDialog(
      title = "从云端恢复",
      text = "会替换本地全部 ${state.records.size} 条工作记录，且不提供回退。确定继续？",
      confirmText = "恢复",
      destructive = true,
      onConfirm = {
        showRestoreConfirm = false
        viewModel.restoreNow()
      },
      onDismiss = { showRestoreConfirm = false },
    )
  }

  if (showDeleteConfirm) {
    AppConfirmDialog(
      title = "删除所选",
      text = "确定删除当前筛选结果中选中的 ${state.selectedVisible.size} 条？删除后不可恢复。",
      confirmText = "删除",
      destructive = true,
      onConfirm = {
        viewModel.deleteSelected()
        showDeleteConfirm = false
      },
      onDismiss = { showDeleteConfirm = false },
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