package com.example.assistant.ui.records

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.records.DatePatterns
import com.example.assistant.records.ExportTemplateValidation
import com.example.assistant.records.ExportTemplates
import com.example.assistant.records.MoneyFormat
import com.example.assistant.records.RecordFields
import com.example.assistant.records.TemplateColumn
import com.example.assistant.records.TemplateColumnSource
import com.example.assistant.ui.components.AppConfirmDialog
import com.example.assistant.ui.components.AppEditDialog
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.theme.Dimens
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportTemplatesScreen(viewModel: ExportTemplatesViewModel, onBack: () -> Unit) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var deleteIndex by remember { mutableStateOf<Int?>(null) }
  var columnIndex by remember { mutableStateOf<Int?>(null) }
  var columnDraft by remember { mutableStateOf<TemplateColumn?>(null) }

  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        scope.launch {
          val (name, bytes) =
            withContext(Dispatchers.IO) {
              val displayName = queryDisplayName(context, uri) ?: "导入模板.xlsx"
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

  val draft = state.draft
  val title =
    when {
      draft == null -> "导出模板"
      draft.originalIndex == null -> "新建模板"
      else -> "编辑模板"
    }

  AppScaffold(
    title = title,
    onBack = { if (draft != null) viewModel.cancel() else onBack() },
    backLabel = if (draft == null) "返回" else "取消",
    actions = {
      if (draft == null) {
        TextButton(onClick = { importLauncher.launch(OPEN_XLSX_MIME) }) {
          Text("从 Excel 导入")
        }
        TextButton(onClick = viewModel::startNew) { Text("新建") }
      } else {
        TextButton(onClick = { viewModel.save(closeAfter = false) }) { Text("保存") }
        TextButton(onClick = { viewModel.save(closeAfter = true) { onBack() } }) { Text("完成") }
      }
    },
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
    when {
      state.loading ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("加载中…") }
      draft == null ->
        TemplateList(
          state = state,
          onEdit = viewModel::startEdit,
          onDelete = { deleteIndex = it },
          onNew = viewModel::startNew,
        )
      else ->
        TemplateEditor(
          draft = draft,
          onName = viewModel::updateName,
          onShowTotals = viewModel::updateShowTotals,
          onColumnEdit = { index, column ->
            columnIndex = index
            columnDraft = column
          },
          onAddColumn = {
            columnIndex = null
            columnDraft =
              TemplateColumn(
                source = TemplateColumnSource.FIELD,
                fieldId = RecordFields.COMPANY,
                title = "企业名称",
              )
          },
          onMove = viewModel::moveColumn,
          onRemove = viewModel::removeColumn,
        )
    }
    state.message?.let { message ->
      Text(
        message,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall,
      )
    }
    }
  }

  deleteIndex?.let { index ->
    val template = state.templates.getOrNull(index)
    AppConfirmDialog(
      title = "删除模板",
      text = "确定删除「${template?.name.orEmpty()}」？此操作不可恢复。",
      confirmText = "删除",
      destructive = true,
      onConfirm = {
        viewModel.delete(index)
        deleteIndex = null
      },
      onDismiss = { deleteIndex = null },
    )
  }

  columnDraft?.let { initial ->
    TemplateColumnDialog(
      initial = initial,
      isNew = columnIndex == null,
      onDismiss = { columnDraft = null },
      onConfirm = { column ->
        val index = columnIndex
        if (index == null) viewModel.addColumn(column) else viewModel.updateColumn(index, column)
        columnDraft = null
      },
    )
  }
}

@Composable
private fun TemplateList(
  state: ExportTemplatesUiState,
  onEdit: (Int) -> Unit,
  onDelete: (Int) -> Unit,
  onNew: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxSize()) {
    LazyColumn(modifier = Modifier.weight(1f)) {
      itemsIndexed(state.templates) { index, template ->
        Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(template.name, style = MaterialTheme.typography.titleMedium)
                if (index == 0) {
                  Spacer(Modifier.width(Dimens.xs))
                  Text("默认", style = MaterialTheme.typography.labelSmall)
                }
              }
              Text(
                "${template.columns.size} 列",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            TextButton(onClick = { onEdit(index) }) { Text("编辑") }
            TextButton(
              onClick = { onDelete(index) },
              enabled = index != 0,
            ) { Text("删除") }
          }
        }
      }
    }
    HorizontalDivider()
    Button(
      onClick = onNew,
      modifier = Modifier.fillMaxWidth().padding(Dimens.md),
    ) { Text("新建模板") }
  }
}

@Composable
private fun TemplateEditor(
  draft: ExportTemplateDraft,
  onName: (String) -> Unit,
  onShowTotals: (Boolean) -> Unit,
  onColumnEdit: (Int, TemplateColumn) -> Unit,
  onAddColumn: () -> Unit,
  onMove: (Int, Int) -> Unit,
  onRemove: (Int) -> Unit,
) {
  Column(modifier = Modifier.fillMaxSize()) {
    OutlinedTextField(
      value = draft.name,
      onValueChange = onName,
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      label = { Text("模板名（即导出文件名，不含 .xlsx）") },
      singleLine = true,
    )
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("显示合计行", modifier = Modifier.weight(1f))
      Switch(checked = draft.showTotals, onCheckedChange = onShowTotals)
    }
    draft.error?.let {
      Text(
        it,
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
      )
    }
    LazyColumn(modifier = Modifier.weight(1f)) {
      itemsIndexed(draft.columns) { index, column ->
        ColumnCard(
          index = index,
          column = column,
          canMoveUp = index > 0,
          canMoveDown = index < draft.columns.lastIndex,
          onEdit = { onColumnEdit(index, column) },
          onMove = onMove,
          onRemove = onRemove,
        )
      }
    }
    HorizontalDivider()
    Button(
      onClick = onAddColumn,
      modifier = Modifier.fillMaxWidth().padding(Dimens.md),
    ) { Text("新增列") }
  }
}

@Composable
private fun ColumnCard(
  index: Int,
  column: TemplateColumn,
  canMoveUp: Boolean,
  canMoveDown: Boolean,
  onEdit: () -> Unit,
  onMove: (Int, Int) -> Unit,
  onRemove: (Int) -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(column.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = onEdit) { Text("编辑") }
        TextButton(onClick = { onRemove(index) }) { Text("删除") }
      }
      Text(
        columnSummary(column),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onMove(index, -1) }, enabled = canMoveUp) { Text("上移") }
        TextButton(onClick = { onMove(index, 1) }, enabled = canMoveDown) { Text("下移") }
      }
    }
  }
}

private fun columnSummary(column: TemplateColumn): String =
  when (column.source) {
    TemplateColumnSource.AUTO_NUMBER -> "自动编号"
    TemplateColumnSource.DEFAULT -> "默认值：${column.defaultValue.orEmpty()}"
    TemplateColumnSource.FIELD -> {
      val label = ExportTemplates.fieldDefinition(column.fieldId)?.label ?: "未选择字段"
      when (column.fieldId) {
        RecordFields.DATE -> "$label · ${column.datePattern ?: "yyyy-mm-dd"}"
        RecordFields.FEE_CENTS -> "$label · ${column.moneyFormat?.label ?: MoneyFormat.TWO_DECIMALS.label}"
        else -> label
      }
    }
  }

@Composable
private fun TemplateColumnDialog(
  initial: TemplateColumn,
  isNew: Boolean,
  onDismiss: () -> Unit,
  onConfirm: (TemplateColumn) -> Unit,
) {
  var source by remember(initial) { mutableStateOf(initial.source) }
  var title by remember(initial) { mutableStateOf(initial.title) }
  var fieldId by remember(initial) { mutableStateOf(initial.fieldId ?: RecordFields.COMPANY) }
  var defaultValue by remember(initial) { mutableStateOf(initial.defaultValue.orEmpty()) }
  var datePattern by remember(initial) {
    mutableStateOf(initial.datePattern ?: DatePatterns.OPTIONS.first())
  }
  var moneyFormat by remember(initial) {
    mutableStateOf(initial.moneyFormat ?: MoneyFormat.TWO_DECIMALS)
  }
  var error by remember(initial) { mutableStateOf<String?>(null) }

  fun currentColumn(): TemplateColumn =
    TemplateColumn(
      source = source,
      fieldId = if (source == TemplateColumnSource.FIELD) fieldId else null,
      defaultValue = if (source == TemplateColumnSource.DEFAULT) defaultValue else null,
      title = title.trim(),
      datePattern =
        if (source == TemplateColumnSource.FIELD && fieldId == RecordFields.DATE) datePattern else null,
      moneyFormat =
        if (source == TemplateColumnSource.FIELD && fieldId == RecordFields.FEE_CENTS) moneyFormat else null,
    )

  AppEditDialog(
    onDismiss = onDismiss,
    header = {
      Text(
        if (isNew) "新增列" else "编辑列",
        style = MaterialTheme.typography.titleMedium,
      )
    },
  ) {
      Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.xs),
      ) {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("列标题") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          TemplateColumnSource.entries.forEach { option ->
            FilterChip(
              selected = source == option,
              onClick = {
                source = option
                if (option == TemplateColumnSource.FIELD && title.isBlank()) {
                  title = ExportTemplates.fieldDefinition(fieldId)?.label.orEmpty()
                }
              },
              label = { Text(sourceLabel(option)) },
            )
            Spacer(Modifier.width(4.dp))
          }
        }

        if (source == TemplateColumnSource.FIELD) {
          FieldDropdown(
            fieldId = fieldId,
            onSelect = { selected ->
              fieldId = selected
              if (title.isBlank()) title = ExportTemplates.fieldDefinition(selected)?.label.orEmpty()
            },
          )
          if (fieldId == RecordFields.DATE) {
            DatePatternDropdown(
              pattern = datePattern,
              onSelect = { datePattern = it },
            )
          }
          if (fieldId == RecordFields.FEE_CENTS) {
            MoneyFormatDropdown(format = moneyFormat, onSelect = { moneyFormat = it })
          }
        } else if (source == TemplateColumnSource.DEFAULT) {
          OutlinedTextField(
            value = defaultValue,
            onValueChange = { defaultValue = it },
            label = { Text("默认值（可空）") },
            modifier = Modifier.fillMaxWidth(),
          )
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
      }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.End,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TextButton(onClick = onDismiss) { Text("取消") }
      Spacer(Modifier.width(Dimens.xs))
      Button(
        onClick = {
          val column = currentColumn()
          val validation = ExportTemplateValidation.validateColumn(column)
          if (validation == null) onConfirm(column) else error = validation
        }
      ) { Text("确定") }
    }
  }
}

@Composable
private fun FieldDropdown(fieldId: String, onSelect: (String) -> Unit) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    OutlinedButton(onClick = { expanded = true }) {
      Text("引用字段：${ExportTemplates.fieldDefinition(fieldId)?.label ?: "请选择"}")
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      RecordFields.BUILT_IN.forEach { field ->
        DropdownMenuItem(
          text = { Text(field.label) },
          onClick = {
            onSelect(field.id)
            expanded = false
          },
        )
      }
    }
  }
}

@Composable
private fun DatePatternDropdown(pattern: String, onSelect: (String) -> Unit) {
  var expanded by remember { mutableStateOf(false) }
  val today = LocalDate.now()
  Box {
    OutlinedButton(onClick = { expanded = true }) {
      Text("日期格式：${DatePatterns.sample(pattern, today)}")
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      DatePatterns.OPTIONS.forEach { option ->
        DropdownMenuItem(
          text = { Text("$option（${DatePatterns.sample(option, today)}）") },
          onClick = {
            onSelect(option)
            expanded = false
          },
        )
      }
    }
  }
}

@Composable
private fun MoneyFormatDropdown(format: MoneyFormat, onSelect: (MoneyFormat) -> Unit) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    OutlinedButton(onClick = { expanded = true }) {
      Text("金额格式：${format.label}")
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      MoneyFormat.entries.forEach { option ->
        DropdownMenuItem(
          text = { Text(option.label) },
          onClick = {
            onSelect(option)
            expanded = false
          },
        )
      }
    }
  }
}

private fun sourceLabel(source: TemplateColumnSource): String =
  when (source) {
    TemplateColumnSource.AUTO_NUMBER -> "自动编号"
    TemplateColumnSource.FIELD -> "引用字段"
    TemplateColumnSource.DEFAULT -> "默认值"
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
