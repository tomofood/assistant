package com.example.assistant.ui.invoice

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.common.runCatchingCancellable
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.data.settings.InvoiceScanSettingsStore
import com.example.assistant.data.settings.createInvoiceScanSettingsStore
import com.example.assistant.invoice.AmountSource
import com.example.assistant.invoice.BundleOutcome
import com.example.assistant.invoice.BundleResult
import com.example.assistant.invoice.InvoiceBundler
import com.example.assistant.invoice.InvoiceEditDraft
import com.example.assistant.invoice.InvoiceEditSession
import com.example.assistant.invoice.InvoiceEditSession.Companion.MISSING_FIELDS_MESSAGE
import com.example.assistant.invoice.InvoiceField
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.InvoiceSaveOutcome
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.invoice.MissingAttachmentMail
import com.example.assistant.invoice.UnrecognizedFieldLog
import com.example.assistant.invoice.missingFields
import com.example.assistant.mail.ArchiveRetention
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.mail.ReadCancellation
import com.example.assistant.mail.ReadCancelledException
import com.example.assistant.security.CredentialUnreadableException
import com.example.assistant.share.ShareCoordinator
import com.example.assistant.share.ShareOutcome
import com.example.assistant.share.shareCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 发票首页的状态机：扫描 → （打包前补全）→ 打包并分享。
 *
 * 列表与勾选是常驻的：扫描结束后回到 [Idle]，列表仍保留；打包只处理勾选的行（未勾选=全部）。
 * 补全弹窗只在点“打包并分享”后针对所选发票出现，完成后自动打包并拉起分享。
 */
sealed interface ReviewUiState {
  data object Idle : ReviewUiState

  /** [done]/[total] 仅在下载附件阶段有值，用于“第 x/y 个附件”。 */
  data class Scanning(val stage: String, val done: Int = 0, val total: Int = 0) : ReviewUiState

  /** 正在补全第 [ordinal]/[total] 张；[message] 非空表示保存被拦下。 */
  data class Editing(
    val invoice: InvoicePreview,
    val ordinal: Int,
    val total: Int,
    val message: String? = null,
  ) : ReviewUiState

  data object Packing : ReviewUiState

  data class Failed(val message: String) : ReviewUiState
}

/**
 * 未识别字段日志已自动保存的提示。
 *
 * @property invoiceCount 本次有未识别字段的发票数（不是字段数）。
 * @property fieldCount 这些发票在扫描时缺失的字段总数。
 */
data class UnrecognizedLogPrompt(
  val file: java.io.File,
  val invoiceCount: Int,
  val fieldCount: Int,
)

/**
 * 发票首页的编排：扫描、打包前强制补全、打包并分享。
 *
 * 只做流程与状态，不含 UI；编辑规则、文件名、ZIP 写法分别在 [InvoiceEditSession] 与 [InvoiceBundler]。
 *
 * 临时文件生命周期（README §4.5.5）：`beginRun()` 扫描前清 invoices/extracted/archives；
 * 分享受理成功 90 秒后删 ZIP、失败保留；`endRun()` 在打包分享结束后清 invoices/extracted。
 *
 * 打包成功后把进入 ZIP 的发票写进报销统计（[ReimbursementRepository.importSharedInvoices]）：
 * 幂等（同 key 跳过、保留用户编辑），失败只记日志，不影响分享结果。
 */
class InvoiceReviewViewModel(
  private val scanner: InvoiceScanner,
  filesDir: java.io.File,
  private val shareCoordinator: ShareCoordinator,
  private val scanSettingsStore: InvoiceScanSettingsStore,
  private val reimbursementRepository: ReimbursementRepository,
  private val appContext: Context? = null,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val bundler = InvoiceBundler(scanner.invoicesDir, java.io.File(filesDir, "archives"))
  private val logsDir = java.io.File(filesDir, "logs")

  private val _state = MutableStateFlow<ReviewUiState>(ReviewUiState.Idle)
  val state: StateFlow<ReviewUiState> = _state.asStateFlow()

  /** 最近一次扫描保留的发票；放在进程级会话里，Activity 重建不丢。 */
  private val _scanned = InvoiceSessionStore.scanned
  val scanned: StateFlow<List<InvoicePreview>> = _scanned.asStateFlow()

  /** 「像发票邮件却没有附件」的提示（诺诺网这类只发下载链接）；重扫/清理时清空。 */
  val missingAttachmentMails: StateFlow<List<MissingAttachmentMail>> =
    InvoiceSessionStore.missingAttachmentMails

  /** 勾选的 stableId；空集合表示“全部”，打包与统计都按这个口径。 */
  private val _selectedIds = InvoiceSessionStore.selectedIds
  val selectedIds: StateFlow<Set<String>> = _selectedIds.asStateFlow()

  /** 设置页保存的扫描默认值；首页筛选卡展示，扫描时作为默认参数。 */
  private val _scanDefaults = MutableStateFlow(InvoiceScanSettings())
  val scanDefaults: StateFlow<InvoiceScanSettings> = _scanDefaults.asStateFlow()

  /** 本次扫描实际使用的参数（临时覆盖后也记录在这里）。 */
  private val _lastScan = MutableStateFlow<InvoiceScanSettings?>(null)
  val lastScan: StateFlow<InvoiceScanSettings?> = _lastScan.asStateFlow()

  /** 一次性轻提示；UI 展示后调用 [consumeMessage]。 */
  private val _message = MutableStateFlow<String?>(null)
  val message: StateFlow<String?> = _message.asStateFlow()

  /** 最近一次打包流程结束时生成的未识别字段日志；null 表示本次没有可导出的日志。 */
  private val _unrecognizedLog = MutableStateFlow<java.io.File?>(null)
  val unrecognizedLog: StateFlow<java.io.File?> = _unrecognizedLog.asStateFlow()

  /** 日志写成功后的「去看一眼」提示；UI 展示后调用 [consumeLogPrompt]。 */
  private val _logPrompt = MutableStateFlow<UnrecognizedLogPrompt?>(null)
  val logPrompt: StateFlow<UnrecognizedLogPrompt?> = _logPrompt.asStateFlow()

  /** 扫描结束时的缺失字段快照（stableId → 字段）；打包补全后就地失效，必须提前记。 */
  private var unrecognizedAtScan: Map<String, List<InvoiceField>> = emptyMap()

  private var session: InvoiceEditSession? = null
  private var dialogTotal = 0
  private var dialogShown = 0

  private var scanCancellation: ReadCancellation? = null
  private var scanJob: Job? = null
  private var packCancellation: ReadCancellation? = null
  private var packJob: Job? = null

  /** 最近一次打包出的 ZIP；分享成功后交给 [ArchiveRetention]，置 null。 */
  private var currentArchive: java.io.File? = null

  init {
    refreshScanDefaults()
  }

  /** 从设置页重新读取默认值；首页 resume 时调用，设置页刚改过也能立即生效。 */
  fun refreshScanDefaults() {
    viewModelScope.launch {
      val saved = runCatchingCancellable { scanSettingsStore.read() }.getOrNull() ?: return@launch
      _scanDefaults.value = saved
    }
  }

  /** 开始扫描。默认参数来自设置页；显式值仅用于测试/后续入口覆盖。 */
  fun start(limit: Int? = null, range: InvoiceScanRange? = null) {
    val current = _state.value
    if (current is ReviewUiState.Scanning ||
      current is ReviewUiState.Packing ||
      current is ReviewUiState.Editing
    ) {
      return
    }
    _state.value = ReviewUiState.Scanning("读取扫描设置…")
    scanJob =
      viewModelScope.launch {
        try {
          val saved = runCatchingCancellable { scanSettingsStore.read() }.getOrNull()
          if (saved != null) _scanDefaults.value = saved
          val effective = (saved ?: _scanDefaults.value).withOverrides(limit, range)
          _lastScan.value = effective
          Log.i(
            TAG,
            "scan start limit=${effective.limit} range=${effective.range} " +
              "overrides=${limit != null || range != null}",
          )

          // 扫描期间保留上一批结果；只有扫描成功后才替换，取消/失败不丢已扫描列表。
          _message.value = null
          _unrecognizedLog.value = null
          unrecognizedAtScan = emptyMap()
          session = null
          currentArchive?.let { ArchiveRetention.process.keep(it) }
          currentArchive = null

          val cancellation = ReadCancellation()
          scanCancellation = cancellation
          fun stage(text: String, done: Int = 0, total: Int = 0) {
            if (!cancellation.isCancelled) _state.value = ReviewUiState.Scanning(text, done, total)
          }
          scanner.beginRun()

          stage("连接邮箱…")
          val uids =
            scanner.fetchRecentMessages(
              limit = effective.limit,
              range = effective.range,
              cancellation = cancellation,
            )

          stage("读取邮件…")
          val attachmentScan = scanner.uidFetchMessages(uids, cancellation)
          val previews = attachmentScan.previews

          stage("下载附件…", 0, previews.size)
          val downloaded =
            scanner.downloadAttachments(previews, cancellation) { done, total ->
              stage("正在下载第 $done/$total 个附件", done, total)
            }

          stage("分组…")
          val group = scanner.groupAttachments(downloaded)

          stage("读取 OFD/XML 字段…")
          val withMetadata = scanner.parseMetadata(group.invoices)

          stage("解析 PDF 字段…")
          val invoices = scanner.parsePdf(withMetadata)
          _scanned.value = invoices
          _selectedIds.value = emptySet()
          InvoiceSessionStore.missingAttachmentMails.value = attachmentScan.missingAttachmentMails
          unrecognizedAtScan =
            invoices
              .mapNotNull { invoice ->
                invoice.missingFields().takeIf { it.isNotEmpty() }?.let { invoice.stableId to it }
              }
              .toMap()

          Log.i(
            TAG,
            "scan done invoices=${invoices.size} " +
              "pending=${invoices.count { it.missingFields().isNotEmpty() }} " +
              "unrecognized=${unrecognizedAtScan.size}",
          )
          _state.value = ReviewUiState.Idle
        } catch (cancelled: ReadCancelledException) {
          _state.value = ReviewUiState.Idle
        } catch (cancelled: CancellationException) {
          _state.value = ReviewUiState.Idle
        } catch (unreadable: CredentialUnreadableException) {
          Log.w(TAG, "IMAP credentials unreadable: ${unreadable.javaClass.simpleName}")
          _state.value = ReviewUiState.Failed("IMAP 凭据无法解密，请到设置页重新填写")
        } catch (error: Exception) {
          Log.w(TAG, "scan failed: ${error.javaClass.simpleName}: ${error.message}")
          _state.value = ReviewUiState.Failed("扫描失败：${error.javaClass.simpleName}")
        } finally {
          scanCancellation = null
          scanJob = null
        }
      }
  }

  /** 取消扫描：关掉 IMAP 连接并取消协程，立即回到可重扫状态。 */
  fun cancelScan() {
    if (_state.value !is ReviewUiState.Scanning) return
    Log.i(TAG, "scan cancel requested")
    scanCancellation?.cancel()
    scanJob?.cancel()
    _state.value = ReviewUiState.Idle
    _message.value = "已取消扫描"
  }

  /** 取消本轮打包：保留 scanned（含本次已保存的编辑），半成品 ZIP 由打包器删除。 */
  fun cancelPack() {
    val current = _state.value
    if (current !is ReviewUiState.Editing && current !is ReviewUiState.Packing) return
    Log.i(TAG, "pack cancel requested state=${current::class.simpleName}")

    // 补全中取消：把已保存的字段合并回列表；被放弃的行也保留（整轮已取消）。
    session?.let { editSession ->
      val updated = editSession.retained.associateBy { it.stableId }
      if (updated.isNotEmpty()) {
        _scanned.value = _scanned.value.map { updated[it.stableId] ?: it }
      }
    }
    session = null
    packCancellation?.cancel()
    packJob?.cancel()
    packCancellation = null
    packJob = null
    currentArchive?.let { ArchiveRetention.process.deleteNow(it) }
    currentArchive = null
    _state.value = ReviewUiState.Idle
    _message.value = "已取消打包"
  }

  /** 用户主动清理临时文件：删除附件/解压/ZIP，并清空当前列表与勾选。 */
  fun clearTemporaryFiles() {
    val current = _state.value
    if (current is ReviewUiState.Scanning ||
      current is ReviewUiState.Packing ||
      current is ReviewUiState.Editing
    ) {
      return
    }
    viewModelScope.launch {
      val result = withContext(ioDispatcher) { runCatchingCancellable { scanner.clearTemporaryFiles() } }
      val freed =
        result.getOrElse { error ->
          Log.w(TAG, "clear temporary failed: ${error.javaClass.simpleName}: ${error.message}")
          _message.value = "清理失败：${error.message ?: error.javaClass.simpleName}"
          return@launch
        }
      InvoiceSessionStore.clear()
      session = null
      dialogTotal = 0
      dialogShown = 0
      unrecognizedAtScan = emptyMap()
      currentArchive = null
      _state.value = ReviewUiState.Idle
      _message.value =
        if (freed > 0) "已清理临时文件，释放 ${formatBytes(freed)}" else "没有可清理的临时文件"
      Log.i(TAG, "clear temporary files freed=$freed")
    }
  }

  fun toggleSelected(stableId: String) {
    _selectedIds.update { if (stableId in it) it - stableId else it + stableId }
  }

  fun selectAll() {
    _selectedIds.value = _scanned.value.map { it.stableId }.toSet()
  }

  fun clearSelection() {
    _selectedIds.value = emptySet()
  }

  /** 打包并分享：先对所选发票逐张补全，再直接打包、拉起分享。 */
  fun packAndShare() {
    val current = _state.value
    if (current is ReviewUiState.Scanning ||
      current is ReviewUiState.Packing ||
      current is ReviewUiState.Editing
    ) {
      return
    }
    val all = _scanned.value
    if (all.isEmpty()) return
    val selected = _selectedIds.value
    val rows = InvoiceSelection.rows(all, selected)
    if (rows.isEmpty()) return

    val editSession = InvoiceEditSession(rows)
    session = editSession
    dialogTotal = editSession.pendingCount()
    dialogShown = 0
    Log.i(
      TAG,
      "pack requested rows=${rows.size} pending=$dialogTotal selected=${selected.size}",
    )
    advance()
  }

  /** 保存当前编辑框。字段不全时留在原地并给出提示。 */
  fun save(draft: InvoiceEditDraft) {
    val current = _state.value as? ReviewUiState.Editing ?: return
    val editSession = session ?: return
    when (val outcome = editSession.save(current.invoice.stableId, draft)) {
      is InvoiceSaveOutcome.Incomplete -> {
        Log.i(
          TAG,
          "edit blocked file=${current.invoice.fileName} " +
            "missing=${outcome.missing.map { it.label }}",
        )
        _state.value = current.copy(message = MISSING_FIELDS_MESSAGE)
      }
      is InvoiceSaveOutcome.Applied -> {
        if (outcome.changed.isNotEmpty() && outcome.invoice.amountSource == AmountSource.MANUAL) {
          Log.i(TAG, "用户手动修改 file=${outcome.invoice.fileName}")
        }
        advance()
      }
      is InvoiceSaveOutcome.Unknown ->
        _state.value = ReviewUiState.Failed("发票已不在队列：${outcome.stableId}")
    }
  }

  /** 放弃当前这张：不进打包列表，也不进 ZIP。 */
  fun abandon() {
    val current = _state.value as? ReviewUiState.Editing ?: return
    session?.abandon(current.invoice.stableId)
    advance()
  }

  fun consumeMessage() {
    _message.value = null
  }

  /** 页面销毁：本轮未分享的 ZIP 立即删；临时目录清空。 */
  override fun onCleared() {
    packCancellation?.cancel()
    packJob?.cancel()
    currentArchive?.let { ArchiveRetention.process.deleteNow(it) }
    currentArchive = null
    scanner.endRun()
    super.onCleared()
  }

  private fun advance() {
    val editSession = session ?: return
    val next = editSession.nextPending()
    if (next != null) {
      dialogShown++
      Log.i(
        TAG,
        "edit dialog $dialogShown/$dialogTotal file=${next.fileName} " +
          "missing=${next.missingFields().map { it.label }}",
      )
      _state.value = ReviewUiState.Editing(next, dialogShown, dialogTotal, null)
      return
    }

    // 补全（或放弃）结束：把编辑结果合并回整张列表（未勾选的行保留），再打包所选的行。
    val rows = editSession.retained
    val updatedById = rows.associateBy { it.stableId }
    val abandonedIds = editSession.abandoned.map { it.stableId }.toSet()
    _scanned.value =
      _scanned.value.mapNotNull { invoice ->
        when {
          invoice.stableId in updatedById -> updatedById[invoice.stableId]
          invoice.stableId in abandonedIds -> null
          else -> invoice
        }
      }
    _selectedIds.value = emptySet()
    val leftover = rows.filter { it.missingFields().isNotEmpty() }
    if (leftover.isNotEmpty()) {
      Log.w(TAG, "pack 仍有 ${leftover.size} 张字段为 null：${leftover.map { it.fileName }}")
    }
    packAndShareRows(rows, editSession.abandoned)
  }

  private fun packAndShareRows(rows: List<InvoicePreview>, abandoned: List<InvoicePreview>) {
    if (rows.isEmpty()) {
      session = null
      // 全部被放弃：仍要留下日志，说明这些票为什么没进 ZIP。
      viewModelScope.launch { writeUnrecognizedLog(rows, abandoned) }
      _state.value = ReviewUiState.Idle
      _message.value = "没有可打包的发票"
      return
    }
    _state.value = ReviewUiState.Packing
    val cancellation = ReadCancellation()
    packCancellation = cancellation
    packJob =
      viewModelScope.launch {
        try {
          when (val outcome = bundler.build(rows, cancellation)) {
            is BundleOutcome.Success -> {
              session = null
              val imported = importIntoReimbursement(outcome.result, cancellation)
              shareAfterPack(outcome.result, cancellation, imported)
            }
            is BundleOutcome.Rejected -> {
              session = null
              _state.value = ReviewUiState.Failed(outcome.reason)
            }
            is BundleOutcome.Failed -> {
              session = null
              _state.value = ReviewUiState.Failed(outcome.reason)
            }
          }
          Log.i(TAG, "pack done abandoned=${abandoned.size} rows=${rows.size}")
          writeUnrecognizedLog(rows, abandoned)
        } catch (cancelled: CancellationException) {
          // cancelPack 已把状态置 Idle；这里只兜底“协程被外部取消”的情况。
          if (_state.value is ReviewUiState.Packing) {
            _state.value = ReviewUiState.Idle
            _message.value = "已取消打包"
          }
        } catch (error: Exception) {
          Log.w(TAG, "pack failed: ${error.javaClass.simpleName}: ${error.message}")
          _state.value = ReviewUiState.Failed("打包失败：${error.javaClass.simpleName}")
          writeUnrecognizedLog(rows, abandoned)
        } finally {
          packCancellation = null
          packJob = null
        }
      }
  }

  /**
   * 打包流程结束时写未识别字段日志（README §4.5.2）。
   *
   * 缺失字段用**扫描时**的快照：此刻字段已被补全，重新算会得到空列表。
   * 处理方法：放弃 → 已放弃；本次未打包 → 未打包；仍缺 → 仍缺失；其余 → 手动补全。
   * 写盘失败只记日志，不影响打包与分享。
   */
  private suspend fun writeUnrecognizedLog(
    rows: List<InvoicePreview>,
    abandoned: List<InvoicePreview>,
  ) {
    if (unrecognizedAtScan.isEmpty()) return
    val rowIds = rows.map { it.stableId }.toSet()
    val abandonedIds = abandoned.map { it.stableId }.toSet()
    val current = (_scanned.value + abandoned).associateBy { it.stableId }
    val invoices = unrecognizedAtScan.keys.mapNotNull { current[it] }
    val entries =
      UnrecognizedFieldLog.entries(
        invoices = invoices,
        missingAtScan = unrecognizedAtScan,
      ) { invoice ->
        when {
          invoice.stableId in abandonedIds -> UnrecognizedFieldLog.HANDLING_ABANDONED
          invoice.stableId !in rowIds -> UnrecognizedFieldLog.HANDLING_NOT_PACKED
          invoice.missingFields().isNotEmpty() -> UnrecognizedFieldLog.HANDLING_STILL_MISSING
          else -> UnrecognizedFieldLog.HANDLING_MANUAL
        }
      }
    val file =
      withContext(ioDispatcher) {
        runCatchingCancellable { UnrecognizedFieldLog.write(logsDir, entries) }
          .onFailure { Log.w(TAG, "log write failed: ${it.javaClass.simpleName}: ${it.message}") }
          .getOrNull()
      }
    if (file != null) {
      _unrecognizedLog.value = file
      _logPrompt.value =
        UnrecognizedLogPrompt(
          file = file,
          invoiceCount = entries.size,
          fieldCount = entries.sumOf { it.fields.size },
        )
      Log.i(TAG, "unrecognized log entries=${entries.size} file=${file.name}")
    }
  }

  /** UI 已展示日志提示。 */
  fun consumeLogPrompt() {
    _logPrompt.value = null
  }

  /**
   * 打开未识别字段日志：FileProvider + ACTION_VIEW（`text/csv`）。
   *
   * 设备上没有 CSV 查看器时退化为系统分享面板，保证用户总能看到文件；
   * 两条路径都失败只记日志，不弹异常。
   */
  fun openUnrecognizedLog() {
    val file = _unrecognizedLog.value ?: return
    val context = appContext
    if (context == null) {
      exportUnrecognizedLog()
      return
    }
    val opened =
      runCatchingCancellable {
          val uri =
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
          context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
              setDataAndType(uri, "text/csv")
              addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
          )
          true
        }
        .onFailure { error ->
          Log.w(TAG, "open log failed: ${error.javaClass.simpleName}: ${error.message}")
        }
        .getOrDefault(false)
    if (!opened) exportUnrecognizedLog()
  }

  /** 导出未识别字段日志：可选操作，文件留在私有目录也能一直不导出。 */
  fun exportUnrecognizedLog() {
    val file = _unrecognizedLog.value ?: return
    viewModelScope.launch {
      val outcome =
        runCatchingCancellable {
            shareCoordinator.share(
              file,
              mime = "text/csv",
              chooserTitle = "导出未识别字段日志",
            )
          }
          .getOrElse { error ->
            ShareOutcome(
              accepted = false,
              reason = "导出异常：${error.javaClass.simpleName}",
              message = "导出异常：${error.javaClass.simpleName}",
            )
          }
      _message.value =
        if (outcome.accepted) "已导出未识别字段日志"
        else "导出失败：${outcome.reason ?: "未知原因"}"
      Log.i(TAG, "export log accepted=${outcome.accepted} reason=${outcome.reason} file=${file.name}")
    }
  }

  /**
   * 把本次进入 ZIP 的发票写进报销统计。
   *
   * 只读 [BundleResult.plan] 里的行，不重新解析；失败只记日志，不影响打包与分享。
   * 取消发生在导入前时直接返回 0，避免取消后仍写库。
   */
  private suspend fun importIntoReimbursement(
    result: BundleResult,
    cancellation: ReadCancellation,
  ): Int {
    if (cancellation.isCancelled) return 0
    return try {
      reimbursementRepository.importSharedInvoices(result.plan.rows)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      Log.w(TAG, "reimbursement import failed: ${error.javaClass.simpleName}: ${error.message}")
      0
    }
  }

  /** 打包成功后立即分享；分享受理则 90 秒后删 ZIP，否则保留文件并提示原因。 */
  private fun shareAfterPack(result: BundleResult, cancellation: ReadCancellation, imported: Int) {
    if (cancellation.isCancelled) {
      result.file.delete()
      _state.value = ReviewUiState.Idle
      return
    }
    currentArchive = result.file
    val outcome =
      runCatchingCancellable { shareCoordinator.share(result.file) }
        .getOrElse { error ->
          ShareOutcome(
            accepted = false,
            reason = "分享异常：${error.javaClass.simpleName}",
            message = "分享异常：${error.javaClass.simpleName}",
          )
        }

    val count = result.plan.pdfCount
    val importText =
      if (imported > 0) "，已加入报销统计 $imported 张" else "（报销统计已是最新）"
    if (outcome.accepted) {
      ArchiveRetention.process.scheduleDeleteAfterShare(result.file)
      currentArchive = null
      _message.value = "已打包 $count 张$importText"
    } else {
      ArchiveRetention.process.keep(result.file)
      _message.value = "已打包 $count 张$importText，分享失败：${outcome.reason ?: "未知原因"}"
    }
    Log.i(
      TAG,
      "share accepted=${outcome.accepted} reason=${outcome.reason} imported=$imported " +
        "file=${result.fileName}",
    )
    _state.value = ReviewUiState.Idle
    scanner.endRun()
  }

  private fun formatBytes(bytes: Long): String =
    when {
      bytes >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
      bytes >= 1024 -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
      else -> "$bytes B"
    }

  companion object {
    const val TAG = "InvoiceReview"

    fun from(context: Context): InvoiceReviewViewModel =
      InvoiceReviewViewModel(
        scanner = InvoiceScanner.fromStore(context),
        filesDir = context.applicationContext.filesDir,
        shareCoordinator = shareCoordinator(context),
        scanSettingsStore = createInvoiceScanSettingsStore(context.applicationContext),
        reimbursementRepository = ReimbursementRepository.from(context.applicationContext),
        appContext = context.applicationContext,
      )
  }
}
