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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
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
import com.example.assistant.ui.components.BatchToolbar
import com.example.assistant.ui.components.FilterCard
import com.example.assistant.ui.components.TableColumn
import com.example.assistant.ui.components.TableDataRow
import com.example.assistant.ui.components.TableHeader
import com.example.assistant.ui.components.TotalBar
import com.example.assistant.reimbursement.ReimbursementDateMode
import com.example.assistant.reimbursement.ReimbursementFilter
import com.example.assistant.reimbursement.ReimbursementRecord
import com.example.assistant.reimbursement.ReimbursementTotals
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.AccountBox
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import com.example.assistant.ui.components.AppConfirmDialog
import com.example.assistant.ui.components.AppEditDialog
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.components.ButtonIcon
import com.example.assistant.ui.theme.Dimens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 报销统计只读列表（README §4.11）。
 *
 * 顶部可折叠筛选（日期 / 项目子串 / 种类多选），中间一行一张票（日期、项目、金额、种类、备注），
 * 底部合计。invoiceNumber 与 fileName 不显示。本轮没有编辑、批量选择、导出。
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
    actions = {
      TextButton(
        onClick = {
          showBackupDialog = true
          viewModel.refreshBackupStatus()
        }
      ) {
        ButtonIcon(Icons.Outlined.Refresh)
        Text("云备份")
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
      text = totalLine(state.totals.count, state.totals.totalCents),
      trailing =
        if (state.totals.missingAmountCount > 0) "${state.totals.missingAmountCount} 张金额未识别"
        else null,
      trailingColor = MaterialTheme.colorScheme.error,
    )
    }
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

@Composable
private fun ReimbursementFilterFields(
  state: ReimbursementListUiState,
  onDateMode: (ReimbursementDateMode) -> Unit,
  onPickRange: () -> Unit,
  onProjectQuery: (String) -> Unit,
  onToggleCategory: (String) -> Unit,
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
@OptIn(ExperimentalMaterial3Api::class)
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

  AppEditDialog(
    onDismiss = onDismiss,
    header = { Text("编辑报销信息", style = MaterialTheme.typography.titleMedium) },
  ) {
        ReadOnlyField("日期", dateLabel(record.date))
        ReadOnlyField("项目", record.project ?: "未识别")
        ReadOnlyField("金额", amountLabel(record.amountCents))

        ExposedDropdownMenuBox(
          expanded = menuExpanded,
          onExpandedChange = { menuExpanded = it },
        ) {
          OutlinedTextField(
            value = category,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("种类") },
            textStyle = MaterialTheme.typography.bodyMedium,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuExpanded) },
            modifier =
              Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().heightIn(min = 56.dp),
          )
          ExposedDropdownMenu(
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

        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          singleLine = true,
          label = { Text("备注") },
          textStyle = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(onClick = onDismiss) { Text("取消") }
          Spacer(Modifier.width(Dimens.xs))
          Button(onClick = { onSave(category, note) }) { Text("保存") }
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
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      modifier = Modifier.width(56.dp),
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
            Spacer(Modifier.width(Dimens.xs))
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