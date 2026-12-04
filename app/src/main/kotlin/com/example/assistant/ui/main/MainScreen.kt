package com.example.assistant.ui.main

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.ui.components.AppConfirmDialog
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.components.ButtonIcon
import com.example.assistant.ui.components.RecordRow
import com.example.assistant.ui.invoice.InvoiceEditDialog
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.invoice.InvoiceSelection
import com.example.assistant.ui.invoice.ReviewUiState
import com.example.assistant.ui.invoice.UnrecognizedLogPrompt
import com.example.assistant.ui.theme.Dimens
import com.example.assistant.ui.theme.Theme
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 发票首页：筛选 / 收取 / 列表三张卡，整页一个 LazyColumn。
 *
 * 扫描、补全、打包、分享全部由 [InvoiceReviewViewModel] 负责；这里只读状态、发事件。
 * 列表行作为 LazyColumn 的 item，避免固定高度卡片把滚动视口压成几十像素。
 */
@Composable
fun MainScreen(
  viewModel: InvoiceReviewViewModel,
  onOpenSettings: () -> Unit,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scanned by viewModel.scanned.collectAsStateWithLifecycle()
  val selectedIds by viewModel.selectedIds.collectAsStateWithLifecycle()
  val settings by viewModel.scanDefaults.collectAsStateWithLifecycle()
  val message by viewModel.message.collectAsStateWithLifecycle()
  val unrecognizedLog by viewModel.unrecognizedLog.collectAsStateWithLifecycle()
  val logPrompt by viewModel.logPrompt.collectAsStateWithLifecycle()

  // 从设置页回到首页时重新读一次扫描默认值。
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshScanDefaults() }

  // 打包/补全中按返回：取消本轮打包并留在首页列表，不退出 App。
  BackHandler(enabled = state is ReviewUiState.Editing || state is ReviewUiState.Packing) {
    viewModel.cancelPack()
  }

  InvoiceHomeScreen(
    state = state,
    settings = settings,
    scanned = scanned,
    selectedIds = selectedIds,
    message = message,
    onMessageShown = viewModel::consumeMessage,
    onScan = { viewModel.start() },
    onCancelScan = viewModel::cancelScan,
    onToggleSelected = viewModel::toggleSelected,
    onSelectAll = viewModel::selectAll,
    onClearSelection = viewModel::clearSelection,
    onPackAndShare = viewModel::packAndShare,
    onCancelPack = viewModel::cancelPack,
    onAdjust = onOpenSettings,
    onOpenSettings = onOpenSettings,
    onClearTemporaryFiles = viewModel::clearTemporaryFiles,
    logAvailable = unrecognizedLog != null,
    onExportLog = viewModel::exportUnrecognizedLog,
    logPrompt = logPrompt,
    onLogPromptShown = viewModel::consumeLogPrompt,
    onOpenLog = viewModel::openUnrecognizedLog,
  )

  (state as? ReviewUiState.Editing)?.let { editing ->
    InvoiceEditDialog(
      invoice = editing.invoice,
      ordinal = editing.ordinal,
      total = editing.total,
      message = editing.message,
      onSave = viewModel::save,
      onAbandon = viewModel::abandon,
      onCancelPack = viewModel::cancelPack,
    )
  }
}

@Composable
internal fun InvoiceHomeScreen(
  state: ReviewUiState,
  settings: InvoiceScanSettings,
  scanned: List<InvoicePreview>,
  selectedIds: Set<String>,
  message: String?,
  onMessageShown: () -> Unit,
  onScan: () -> Unit,
  onCancelScan: () -> Unit,
  onToggleSelected: (String) -> Unit,
  onSelectAll: () -> Unit,
  onClearSelection: () -> Unit,
  onPackAndShare: () -> Unit,
  onCancelPack: () -> Unit,
  onAdjust: () -> Unit,
  onOpenSettings: () -> Unit,
  onClearTemporaryFiles: () -> Unit = {},
  /** 本次打包流程结束且存在未识别字段日志时为 true。 */
  logAvailable: Boolean = false,
  onExportLog: () -> Unit = {},
  /** 日志刚写成功时的提示；展示后调用 [onLogPromptShown]。 */
  logPrompt: UnrecognizedLogPrompt? = null,
  onLogPromptShown: () -> Unit = {},
  onOpenLog: () -> Unit = {},
) {
  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(message) {
    if (message != null) {
      onMessageShown()
      snackbarHostState.showSnackbar(message)
    }
  }

  // 未识别字段日志已自动保存：提示一次，点「查看」直接打开 CSV。
  LaunchedEffect(logPrompt) {
    val prompt = logPrompt ?: return@LaunchedEffect
    onLogPromptShown()
    val result =
      snackbarHostState.showSnackbar(
        message = "发现 ${prompt.invoiceCount} 张发票共 ${prompt.fieldCount} 个字段未识别，日志已保存",
        actionLabel = "查看",
        withDismissAction = true,
        duration = SnackbarDuration.Long,
      )
    if (result == SnackbarResult.ActionPerformed) onOpenLog()
  }

  // 勾选放在进程级会话里；Activity 重建后按是否还有勾选恢复批量模式。
  var batchMode by remember { mutableStateOf(selectedIds.isNotEmpty()) }
  var confirmClear by remember { mutableStateOf(false) }
  val listColor = CardDefaults.cardColors().containerColor
  val clearEnabled = state is ReviewUiState.Idle || state is ReviewUiState.Failed
  val canPack =
    scanned.isNotEmpty() &&
      state !is ReviewUiState.Scanning &&
      state !is ReviewUiState.Packing &&
      state !is ReviewUiState.Editing

  AppScaffold(
    title = "发票管理",
    snackbarHostState = snackbarHostState,
    actions = { TextButton(onClick = onOpenSettings) { Text("设置") } },
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(horizontal = Dimens.rowHorizontal, vertical = Dimens.rowVertical),
    ) {
      item { FilterCard(settings = settings, onAdjust = onAdjust) }
      item { Spacer(Modifier.height(Dimens.xs)) }
      item { ScanCard(state = state, onScan = onScan, onCancelScan = onCancelScan, onCancelPack = onCancelPack) }
      if (logAvailable) {
        item {
          Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onOpenLog) { Text("查看未识别字段日志") }
            TextButton(onClick = onExportLog) { Text("导出") }
          }
        }
      }
      item { Spacer(Modifier.height(Dimens.xs)) }
      item {
        ListHeaderSection(
          batchMode = batchMode,
          showClear = scanned.isNotEmpty(),
          clearEnabled = clearEnabled,
          onClearTemporaryFiles = { confirmClear = true },
          onBatchModeChange = {
            batchMode = it
            if (!it) onClearSelection()
          },
          onSelectAll = onSelectAll,
          onClearSelection = onClearSelection,
        )
      }
      if (scanned.isEmpty()) {
        item {
          EmptyInvoiceList(
            modifier = Modifier.heightIn(min = 220.dp),
            clearEnabled = clearEnabled,
            onClearTemporaryFiles = { confirmClear = true },
          )
        }
      } else {
        item { InvoiceListHeader(showCheckbox = batchMode, containerColor = listColor) }
        items(scanned, key = { it.stableId }) { invoice ->
          InvoiceRow(
            invoice = invoice,
            showCheckbox = batchMode,
            checked = invoice.stableId in selectedIds,
            onToggle = { onToggleSelected(invoice.stableId) },
            containerColor = listColor,
          )
        }
      }
      item {
        ListFooter(
          scanned = scanned,
          selectedIds = selectedIds,
          batchMode = batchMode,
          packing = state is ReviewUiState.Packing,
          canPack = canPack,
          onPackAndShare = onPackAndShare,
          onCancelPack = onCancelPack,
        )
      }
      item { Spacer(Modifier.height(Dimens.xs)) }
    }
  }

  if (confirmClear) {
    AppConfirmDialog(
      title = "清理临时文件",
      text =
        "将删除已下载的发票附件、解压文件和打包的 ZIP，当前发票列表会清空。" +
          "报销统计、工作记录、照片和导出的 Excel 不受影响。",
      confirmText = "清理",
      destructive = true,
      onConfirm = {
        confirmClear = false
        onClearTemporaryFiles()
      },
      onDismiss = { confirmClear = false },
    )
  }
}

// ------------------------------------------------------------------ 筛选条件

@Composable
private fun FilterCard(settings: InvoiceScanSettings, onAdjust: () -> Unit) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(Dimens.md), verticalArrangement = Arrangement.spacedBy(Dimens.xs)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("当前筛选条件", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onAdjust) {
          ButtonIcon(Icons.Outlined.Settings)
          Text("调整")
        }
      }
      InfoLine("日期", rangeLabel(settings.range))
      InfoLine("扫描范围", "最新 ${settings.limit} 封邮件")
    }
  }
}

@Composable
private fun InfoLine(label: String, value: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
      label,
      modifier = Modifier.width(72.dp),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(value, style = MaterialTheme.typography.bodyMedium)
  }
}

internal fun rangeLabel(range: InvoiceScanRange): String =
  when (range) {
    InvoiceScanRange.All -> "不限"
    InvoiceScanRange.Last5Days -> "最近 5 天"
    InvoiceScanRange.Last7Days -> "最近 7 天"
    is InvoiceScanRange.Between -> "${range.start} ~ ${range.end}"
  }

// ------------------------------------------------------------------ 收取发票

@Composable
private fun ScanCard(
  state: ReviewUiState,
  onScan: () -> Unit,
  onCancelScan: () -> Unit,
  onCancelPack: () -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(Dimens.md), verticalArrangement = Arrangement.spacedBy(Dimens.xs)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("收取发票", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.weight(1f))
        if (state is ReviewUiState.Scanning) {
          Text(
            "扫描中…",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      when (state) {
        is ReviewUiState.Scanning -> {
          Text(state.stage, style = MaterialTheme.typography.bodyMedium)
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.total > 0) {
              LinearProgressIndicator(
                progress = { state.done.toFloat() / state.total },
                modifier = Modifier.weight(1f),
              )
            } else {
              LinearProgressIndicator(modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.width(Dimens.xs))
            TextButton(onClick = onCancelScan) {
              ButtonIcon(Icons.Outlined.Clear)
              Text("取消扫描")
            }
          }
        }

        ReviewUiState.Packing -> {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              "正在打包并准备分享…",
              modifier = Modifier.weight(1f),
              style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onCancelPack) { Text("取消打包") }
          }
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        is ReviewUiState.Failed -> {
          Text(
            state.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
          Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
            ButtonIcon(Icons.Outlined.Search)
            Text("扫描邮箱")
          }
        }

        else -> {
          Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
            ButtonIcon(Icons.Outlined.Search)
            Text("扫描邮箱")
          }
        }
      }
    }
  }
}

// ------------------------------------------------------------------ 发票列表

@Composable
private fun ListHeaderSection(
  batchMode: Boolean,
  showClear: Boolean,
  clearEnabled: Boolean,
  onClearTemporaryFiles: () -> Unit,
  onBatchModeChange: (Boolean) -> Unit,
  onSelectAll: () -> Unit,
  onClearSelection: () -> Unit,
) {
  Surface(
    color = CardDefaults.cardColors().containerColor,
    shape = RoundedCornerShape(topStart = Dimens.sm, topEnd = Dimens.sm),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .padding(start = Dimens.md, end = Dimens.sm, top = Dimens.xs),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          "发票列表",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.titleMedium,
        )
        if (showClear) {
          IconButton(
            onClick = onClearTemporaryFiles,
            enabled = clearEnabled,
            modifier = Modifier.size(40.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.Delete,
              contentDescription = "清理临时文件",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clickable { onBatchModeChange(!batchMode) }
            .padding(horizontal = Dimens.md, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("批量选择", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (batchMode) {
          TextButton(onClick = onSelectAll) { Text("全选") }
          TextButton(onClick = onClearSelection) { Text("全不选") }
        }
        Switch(
          checked = batchMode,
          onCheckedChange = onBatchModeChange,
        )
      }
    }
  }
}

@Composable
private fun EmptyInvoiceList(
  modifier: Modifier,
  clearEnabled: Boolean,
  onClearTemporaryFiles: () -> Unit,
) {
  Surface(
    color = CardDefaults.cardColors().containerColor,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(Dimens.lg),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(Dimens.xs),
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Outlined.List,
        contentDescription = null,
        modifier = Modifier.size(64.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(Dimens.xs))
      Text(
        "还没有扫描到发票。",
        style = MaterialTheme.typography.titleSmall,
        textAlign = TextAlign.Center,
      )
      Text(
        "点击上面的 扫描邮箱 按钮开始扫描，或在设置里放宽筛选条件",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      TextButton(onClick = onClearTemporaryFiles, enabled = clearEnabled) {
        Text("清理临时文件")
      }
    }
  }
}

@Composable
private fun InvoiceListHeader(showCheckbox: Boolean, containerColor: androidx.compose.ui.graphics.Color) {
  Surface(color = containerColor, modifier = Modifier.fillMaxWidth()) {
    Column {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.rowHorizontal, vertical = Dimens.rowVertical),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (showCheckbox) Spacer(Modifier.width(Dimens.checkboxSlot + 4.dp))
        Text(
          "日期",
          modifier = Modifier.width(Dimens.dateColumn),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          "项目",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          "金额",
          modifier = Modifier.width(Dimens.amountColumn),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.End,
        )
      }
      HorizontalDivider()
    }
  }
}

@Composable
private fun InvoiceRow(
  invoice: InvoicePreview,
  showCheckbox: Boolean,
  checked: Boolean,
  onToggle: () -> Unit,
  containerColor: androidx.compose.ui.graphics.Color,
) {
  RecordRow(
    date = invoice.displayDate?.toString() ?: "未识别",
    amountText = invoice.amountCents?.let { moneyLabel(it.toLong()) } ?: "未识别",
    selected = checked,
    batchMode = showCheckbox,
    onToggle = onToggle,
    modifier = Modifier.background(containerColor),
    rowClick = if (showCheckbox) onToggle else null,
  ) {
    Text(
      invoice.project ?: "未识别",
      style = MaterialTheme.typography.bodyMedium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun ListFooter(
  scanned: List<InvoicePreview>,
  selectedIds: Set<String>,
  batchMode: Boolean,
  packing: Boolean,
  canPack: Boolean,
  onPackAndShare: () -> Unit,
  onCancelPack: () -> Unit,
) {
  Surface(
    color = CardDefaults.cardColors().containerColor,
    shape = RoundedCornerShape(bottomStart = Dimens.sm, bottomEnd = Dimens.sm),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = Dimens.md)) {
      if (scanned.isNotEmpty()) {
        Text(
          InvoiceSelection.summaryText(scanned, selectedIds, batchMode),
          modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = Dimens.xs),
          style = MaterialTheme.typography.titleSmall,
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Button(
          onClick = onPackAndShare,
          enabled = canPack,
          modifier = Modifier.weight(1f),
        ) {
          ButtonIcon(Icons.Outlined.Share)
          Text(if (packing) "正在打包…" else "打包并分享")
        }
        if (packing) {
          Spacer(Modifier.width(Dimens.xs))
          TextButton(onClick = onCancelPack) { Text("取消打包") }
        }
      }
    }
  }
}

private fun moneyLabel(cents: Long): String =
  "¥" + BigDecimal.valueOf(cents, 2).toPlainString()

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun InvoiceHomePreview() {
  val rows =
    (0 until 12).map { index ->
      preview("id-$index", "项目 $index", LocalDate.of(2026, 11, 20), 1000 + index)
    }
  Theme {
    InvoiceHomeScreen(
      state = ReviewUiState.Idle,
      settings = InvoiceScanSettings(InvoiceScanRange.Last7Days, 200),
      scanned = rows,
      selectedIds = setOf("id-0"),
      message = null,
      onMessageShown = {},
      onScan = {},
      onCancelScan = {},
      onToggleSelected = {},
      onSelectAll = {},
      onClearSelection = {},
      onPackAndShare = {},
      onCancelPack = {},
      onAdjust = {},
      onOpenSettings = {},
    )
  }
}

private fun preview(id: String, project: String, date: LocalDate, cents: Int): InvoicePreview =
  InvoicePreview(
    stableId = id,
    contentHash = "hash-$id",
    fileName = "$id.pdf",
    project = project,
    displayDate = date,
    amountCents = cents,
  )
