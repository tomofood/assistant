package com.example.assistant.ui.reimbursement

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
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
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.reimbursement.ReimbursementDateMode
import com.example.assistant.reimbursement.ReimbursementFilter
import com.example.assistant.reimbursement.ReimbursementRecord
import com.example.assistant.reimbursement.ReimbursementTotals
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 报销统计只读列表（README §4.11）。
 *
 * 顶部可折叠筛选（日期 / 项目子串 / 种类多选），中间一行一张票（日期、项目、金额、种类、备注），
 * 底部合计。invoiceNumber 与 fileName 不显示。本轮没有编辑、批量选择、导出。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReimbursementScreen(viewModel: ReimbursementViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  var showRangePicker by remember { mutableStateOf(false) }
  var showDeleteConfirm by remember { mutableStateOf(false) }
  var showBackupDialog by remember { mutableStateOf(false) }
  var showRestoreConfirm by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf<ReimbursementRecord?>(null) }

  Column(modifier = Modifier.fillMaxSize()) {
    CenterAlignedTopAppBar(
      title = { Text("报销统计") },
      actions = {
        TextButton(
          onClick = {
            showBackupDialog = true
            viewModel.refreshBackupStatus()
          }
        ) { Text("云备份") }
      },
    )

    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("批量选择", style = MaterialTheme.typography.titleSmall)
      Spacer(Modifier.weight(1f))
      Switch(checked = state.batchMode, onCheckedChange = viewModel::setBatchMode)
    }

    if (state.batchMode) {
      BatchToolbar(
        state = state,
        onSelectAll = viewModel::selectAllVisible,
        onClear = viewModel::clearSelection,
        onExport = viewModel::exportSelected,
        onDelete = { showDeleteConfirm = true },
      )
    }

    FilterCard(
      state = state,
      onToggle = viewModel::toggleFilterExpanded,
      onDateMode = viewModel::setDateMode,
      onPickRange = { showRangePicker = true },
      onProjectQuery = viewModel::setProjectQuery,
      onToggleCategory = { category ->
        val next =
          if (category in state.filter.categories) state.filter.categories - category
          else state.filter.categories + category
        viewModel.setCategories(next)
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
            if (state.records.isEmpty()) "还没有报销记录，先在发票管理里分享发票。"
            else "没有符合筛选条件的记录。",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

      else -> {
        ListHeader()
        LazyColumn(modifier = Modifier.weight(1f)) {
          items(state.visible, key = { it.key }) { record ->
            ReimbursementRow(
              record = record,
              batchMode = state.batchMode,
              selected = record.key in state.selectedKeys,
              onClick = {
                if (state.batchMode) viewModel.toggleSelection(record.key) else editing = record
              },
            )
          }
        }
      }
    }

    TotalBar(state.totals)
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

  if (showBackupDialog) {
    BackupDialog(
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
        Text("会替换本地全部 ${state.records.size} 条报销记录，且不提供回退。确定继续？")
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

@Composable
private fun BatchToolbar(
  state: ReimbursementListUiState,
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

// ------------------------------------------------------------------ 筛选栏

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterCard(
  state: ReimbursementListUiState,
  onToggle: () -> Unit,
  onDateMode: (ReimbursementDateMode) -> Unit,
  onPickRange: () -> Unit,
  onProjectQuery: (String) -> Unit,
  onToggleCategory: (String) -> Unit,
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
          DateChip("全部", ReimbursementDateMode.ALL, state.filter, onDateMode)
          DateChip("本年", ReimbursementDateMode.CURRENT_YEAR, state.filter, onDateMode)
          DateChip("上年", ReimbursementDateMode.LAST_YEAR, state.filter, onDateMode)
          FilterChip(
            selected = state.filter.dateMode == ReimbursementDateMode.RANGE,
            onClick = onPickRange,
            label = { Text(rangeChipLabel(state.filter)) },
          )
        }
        if (state.filter.dateMode == ReimbursementDateMode.RANGE &&
          state.filter.dateFrom != null &&
          state.filter.dateTo != null
        ) {
          Text(
            "${state.filter.dateFrom} ~ ${state.filter.dateTo}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        GroupLabel("项目名称")
        OutlinedTextField(
          value = state.filter.projectQuery,
          onValueChange = onProjectQuery,
          singleLine = true,
          placeholder = { Text("包含…") },
          modifier = Modifier.fillMaxWidth(),
        )

        GroupLabel("种类")
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          state.categoryOptions.forEach { category ->
            FilterChip(
              selected = category in state.filter.categories,
              onClick = { onToggleCategory(category) },
              label = { Text(category) },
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
  mode: ReimbursementDateMode,
  filter: ReimbursementFilter,
  onDateMode: (ReimbursementDateMode) -> Unit,
) {
  FilterChip(
    selected = filter.dateMode == mode,
    onClick = { onDateMode(mode) },
    label = { Text(label) },
  )
}

private fun rangeChipLabel(filter: ReimbursementFilter): String =
  if (filter.dateMode == ReimbursementDateMode.RANGE &&
    filter.dateFrom != null &&
    filter.dateTo != null
  ) {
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

private fun LocalDate.toUtcMillis(): Long =
  atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate(): LocalDate =
  Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

// ------------------------------------------------------------------ 编辑弹窗

/**
 * 编辑弹窗：前四项（文件名/日期/项目/金额）只读，只允许改种类与备注。
 *
 * 保存只调用 ViewModel 的 updateEditable（DAO 里只 UPDATE category/note），其他字段不动。
 */
@Composable
private fun ReimbursementEditDialog(
  record: ReimbursementRecord,
  categoryOptions: List<String>,
  onDismiss: () -> Unit,
  onAddCategory: (String) -> String?,
  onSave: (category: String, note: String) -> Unit,
) {
  var category by remember(record.key) { mutableStateOf(record.category) }
  var note by remember(record.key) { mutableStateOf(record.note) }
  var menuExpanded by remember { mutableStateOf(false) }
  var showCustom by remember { mutableStateOf(false) }

  Dialog(onDismissRequest = onDismiss) {
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
      ) {
        Text("编辑报销信息", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          ReadOnlyField("发票文件名", record.fileName)
          ReadOnlyField("日期", dateLabel(record.date))
          ReadOnlyField("项目", record.project ?: "未识别")
          ReadOnlyField("金额", amountLabel(record.amountCents))
        }

        Spacer(Modifier.height(16.dp))

        Box {
          OutlinedButton(
            onClick = { menuExpanded = true },
            modifier = Modifier.fillMaxWidth().height(56.dp),
          ) {
            Text(
              "种类：$category",
              modifier = Modifier.weight(1f),
              textAlign = TextAlign.Start,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text("▾")
          }
          DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
          ) {
            categoryOptions.forEach { option ->
              DropdownMenuItem(
                text = { Text(option) },
                onClick = {
                  category = option
                  menuExpanded = false
                },
              )
            }
            HorizontalDivider()
            DropdownMenuItem(
              text = { Text("自定义…") },
              onClick = {
                menuExpanded = false
                showCustom = true
              },
            )
          }
        }

        // 种类与备注之间固定 16dp。
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          singleLine = true,
          placeholder = { Text("备注") },
          modifier = Modifier.fillMaxWidth().height(56.dp),
        )

        Spacer(Modifier.height(12.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(onClick = onDismiss) { Text("取消") }
          Spacer(Modifier.width(8.dp))
          Button(onClick = { onSave(category, note) }) { Text("保存") }
        }
      }
    }
  }

  if (showCustom) {
    CustomCategoryDialog(
      onDismiss = { showCustom = false },
      onConfirm = { name ->
        val added = onAddCategory(name)
        if (added != null) category = added
        showCustom = false
      },
    )
  }
}

@Composable
private fun ReadOnlyField(label: String, value: String) {
  Row(modifier = Modifier.fillMaxWidth()) {
    Text(
      label,
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(value, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
  }
}

/** 自定义种类的小输入框；新增后自动选中，无删除入口。 */
@Composable
private fun CustomCategoryDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
  var text by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("自定义种类") },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        placeholder = { Text("种类名称") },
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("确定") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  )
}

// ------------------------------------------------------------------ 列表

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
      "项目 / 种类 · 备注",
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      "金额",
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.End,
    )
  }
  HorizontalDivider()
}

@Composable
private fun ReimbursementRow(
  record: ReimbursementRecord,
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
      Checkbox(
        checked = selected,
        onCheckedChange = null,
        modifier = Modifier.padding(end = 4.dp),
      )
    }
    Text(
      dateLabel(record.date),
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.bodySmall,
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        record.project ?: "未识别",
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        "${record.category} · ${record.note.ifBlank { "—" }}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(Modifier.width(8.dp))
    Text(
      amountLabel(record.amountCents),
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.End,
    )
  }
  HorizontalDivider()
}

// ------------------------------------------------------------------ 云备份

@Composable
private fun BackupDialog(
  state: ReimbursementListUiState,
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
          false ->
            Text("未配置 OSS。请先在「工作记录」模块填写 Endpoint / Bucket / ID / Secret。")
          true -> {
            Text("本地共 ${state.records.size} 条报销记录。")
            Text(
              "备份写 reimbursements.json / 快照 / manifest；恢复会用云端数据替换本地全部记录，不提供回退。",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (state.backupBusy) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("处理中…")
          }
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

// ------------------------------------------------------------------ 底部合计

@Composable
private fun TotalBar(totals: ReimbursementTotals) {
  Surface(tonalElevation = 3.dp) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        totalLine(totals.count, totals.totalCents),
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.titleSmall,
      )
      if (totals.missingAmountCount > 0) {
        Text(
          "${totals.missingAmountCount} 张金额未识别",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
  }
}
