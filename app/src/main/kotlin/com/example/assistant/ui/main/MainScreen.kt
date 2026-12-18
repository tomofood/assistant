package com.example.assistant.ui.main

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.invoice.MissingAttachmentMail
import com.example.assistant.ui.components.AppConfirmDialog
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.invoice.InvoiceEditDialog
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.invoice.LocalImportState
import com.example.assistant.ui.invoice.LocalInvoiceImportDialog
import com.example.assistant.ui.invoice.LocalInvoiceImportViewModel
import com.example.assistant.ui.invoice.ReviewUiState
import com.example.assistant.ui.invoice.UnrecognizedLogPrompt
import com.example.assistant.ui.theme.Dimens
import com.example.assistant.ui.theme.Theme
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
  importViewModel: LocalInvoiceImportViewModel,
  onOpenSettings: () -> Unit,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scanned by viewModel.scanned.collectAsStateWithLifecycle()
  val selectedIds by viewModel.selectedIds.collectAsStateWithLifecycle()
  val settings by viewModel.scanDefaults.collectAsStateWithLifecycle()
  val message by viewModel.message.collectAsStateWithLifecycle()
  val unrecognizedLog by viewModel.unrecognizedLog.collectAsStateWithLifecycle()
  val logPrompt by viewModel.logPrompt.collectAsStateWithLifecycle()
  val missingAttachmentMails by viewModel.missingAttachmentMails.collectAsStateWithLifecycle()
  val importState by importViewModel.state.collectAsStateWithLifecycle()
  val importMessage by importViewModel.message.collectAsStateWithLifecycle()
  val localImportActive = importState !is LocalImportState.Idle
  val filePicker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (!uris.isNullOrEmpty()) importViewModel.start(uris)
    }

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
    missingAttachmentMails = missingAttachmentMails,
    onImportLocal = { filePicker.launch(arrayOf("*/*")) },
    scanEnabled = !localImportActive,
    importEnabled = !localImportActive && (state is ReviewUiState.Idle || state is ReviewUiState.Failed),
    localImportActive = localImportActive,
    localImportMessage = importMessage,
    onLocalImportMessageShown = importViewModel::consumeMessage,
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

  LocalInvoiceImportDialog(
    state = importState,
    onConfirm = importViewModel::confirm,
    onCancel = importViewModel::cancelConfirm,
    onDismiss = importViewModel::dismiss,
    onRetry = importViewModel::retry,
    onOpenSettings = {
      importViewModel.dismiss()
      onOpenSettings()
    },
  )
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
  /** 「像发票邮件却没有附件」的提示；空列表不显示。 */
  missingAttachmentMails: List<MissingAttachmentMail> = emptyList(),
  onImportLocal: () -> Unit = {},
  scanEnabled: Boolean = true,
  importEnabled: Boolean = true,
  localImportActive: Boolean = false,
  localImportMessage: String? = null,
  onLocalImportMessageShown: () -> Unit = {},
) {
  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(message) {
    if (message != null) {
      onMessageShown()
      snackbarHostState.showSnackbar(message)
    }
  }
  LaunchedEffect(localImportMessage) {
    if (localImportMessage != null) {
      onLocalImportMessageShown()
      snackbarHostState.showSnackbar(localImportMessage)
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
  val clearEnabled =
    (state is ReviewUiState.Idle || state is ReviewUiState.Failed) && !localImportActive
  val canPack =
    scanned.isNotEmpty() &&
      (!batchMode || selectedIds.isNotEmpty()) &&
      state !is ReviewUiState.Scanning &&
      state !is ReviewUiState.Packing &&
      state !is ReviewUiState.Editing &&
      !localImportActive

  AppScaffold(
    title = "发票管理",
    snackbarHostState = snackbarHostState,
    actions = { TextButton(onClick = onOpenSettings) { Text("设置") } },
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(horizontal = Dimens.rowHorizontal, vertical = Dimens.rowVertical),
    ) {
      item { InvoiceFilterCard(settings = settings, onAdjust = onAdjust) }
      item { Spacer(Modifier.height(Dimens.xs)) }
      item {
        ScanCard(
          state = state,
          onScan = onScan,
          onCancelScan = onCancelScan,
          onCancelPack = onCancelPack,
          onImportLocal = onImportLocal,
          scanEnabled = scanEnabled,
          importEnabled = importEnabled,
        )
      }
      if (missingAttachmentMails.isNotEmpty()) {
        item { Spacer(Modifier.height(Dimens.xs)) }
        item { MissingAttachmentBanner(missingAttachmentMails) }
      }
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