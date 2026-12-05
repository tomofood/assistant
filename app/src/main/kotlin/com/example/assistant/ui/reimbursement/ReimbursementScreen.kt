package com.example.assistant.ui.reimbursement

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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.ui.components.BatchToolbar
import com.example.assistant.ui.components.FilterCard
import com.example.assistant.ui.components.TableColumn
import com.example.assistant.ui.components.TableDataRow
import com.example.assistant.ui.components.TableHeader
import com.example.assistant.ui.components.TotalBar
import com.example.assistant.reimbursement.ReimbursementRecord
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.AccountBox
import androidx.compose.material3.Icon
import com.example.assistant.ui.components.AppConfirmDialog
import com.example.assistant.ui.components.AppDateRangePickerDialog
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.format.amountLabel
import com.example.assistant.ui.format.dateLabel
import com.example.assistant.ui.format.totalLine
import com.example.assistant.ui.theme.Dimens

/**
 * 报销统计只读列表（README §4.11）。
 *
 * 第一行左侧标题、右侧「云备份 / 导出」；下方可折叠筛选（日期 / 项目子串 / 种类多选），
 * 中间一行一张票（日期、项目、金额、种类、备注），底部合计。invoiceNumber 与 fileName 不显示。
 * 导出按当前筛选结果写 xlsx 并拉起系统分享；批量选择仍走 BatchToolbar。
 */
/** 报销列表的列定义：整行一起横滑，备注放最后。 */
private val reimbursementColumns =
  listOf(
    TableColumn("日期", Dimens.columnDate),
    TableColumn("项目", Dimens.columnProject),
    TableColumn("种类", Dimens.columnKind),
    TableColumn("金额", Dimens.amountColumn, TextAlign.End),
    TableColumn("备注", Dimens.columnNote),
  )

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReimbursementScreen(viewModel: ReimbursementViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val tableScroll = rememberScrollState()
  var showRangePicker by remember { mutableStateOf(false) }
  var showDeleteConfirm by remember { mutableStateOf(false) }
  var showBackupDialog by remember { mutableStateOf(false) }
  var showRestoreConfirm by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf<ReimbursementRecord?>(null) }

  AppScaffold(
    title = "报销统计",
    leadingTitle = true,
    actions = {
      TextButton(
        onClick = {
          showBackupDialog = true
          viewModel.refreshBackupStatus()
        }
      ) {
        Text("云备份")
      }
      TextButton(
        onClick = viewModel::exportVisible,
        enabled = !state.batchMode && state.visible.isNotEmpty() && !state.exporting,
      ) {
        Text(if (state.exporting) "导出中…" else "导出")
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
        onExport = viewModel::exportSelected,
        onDelete = { showDeleteConfirm = true },
      )
    } else {
      state.actionMessage?.let { message ->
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
    }

    FilterCard(
      filterActive = state.filterActive,
      summary = state.summary,
      expanded = state.filterExpanded,
      onToggle = viewModel::toggleFilterExpanded,
      onReset = viewModel::resetFilters,
    ) {
      ReimbursementFilterFields(
        state = state,
        onDateMode = viewModel::setDateMode,
        onPickRange = { showRangePicker = true },
        onProjectQuery = viewModel::setProjectQuery,
        onToggleCategory = { category ->
          val next =
            if (category in state.filter.categories) state.filter.categories - category
            else state.filter.categories + category
          viewModel.setCategories(next)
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
              imageVector = Icons.Outlined.AccountBox,
              contentDescription = null,
              modifier = Modifier.size(64.dp),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              if (state.records.isEmpty()) "还没有报销记录，先在发票管理里分享发票。"
              else "没有符合筛选条件的记录。",
              textAlign = TextAlign.Center,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

      else -> {
        TableHeader(
          columns = reimbursementColumns,
          scrollState = tableScroll,
          leading = {
            if (state.batchMode) Spacer(Modifier.width(Dimens.checkboxSlot + 4.dp))
          },
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
          items(state.visible, key = { it.key }) { record ->
            TableDataRow(
              columns = reimbursementColumns,
              values =
                listOf(
                  dateLabel(record.date),
                  record.project ?: "未识别",
                  record.category,
                  amountLabel(record.amountCents),
                  record.note,
                ),
              scrollState = tableScroll,
              onClick = {
                if (state.batchMode) viewModel.toggleSelection(record.key) else editing = record
              },
              leading = {
                if (state.batchMode) {
                  Checkbox(
                    checked = record.key in state.selectedKeys,
                    onCheckedChange = { viewModel.toggleSelection(record.key) },
                  )
                  Spacer(Modifier.width(4.dp))
                }
              },
            )
          }
        }
      }
    }

    TotalBar(
      text = totalLine(state.totals.count, state.totals.totalCents, "张"),
      trailing =
        if (state.totals.missingAmountCount > 0) "${state.totals.missingAmountCount} 张金额未识别"
        else null,
      trailingColor = MaterialTheme.colorScheme.error,
    )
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

  if (showBackupDialog) {
    BackupDialog(
      state = state,
      onBackup = viewModel::backupNow,
      onRestore = { showRestoreConfirm = true },
      onDismiss = { showBackupDialog = false },
    )
  }

  if (showRestoreConfirm) {
    AppConfirmDialog(
      title = "从云端恢复",
      text = "会替换本地全部 ${state.records.size} 条报销记录，且不提供回退。确定继续？",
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

  editing?.let { record ->
    ReimbursementEditDialog(
      record = record,
      categoryOptions = state.categoryOptions,
      onDismiss = { editing = null },
      onAddCategory = viewModel::addCustomCategory,
      onSave = { category, note ->
        viewModel.updateEditable(record.key, category, note)
        editing = null
      },
    )
  }
}

// ------------------------------------------------------------------ 批量选择

// ------------------------------------------------------------------ 筛选栏
