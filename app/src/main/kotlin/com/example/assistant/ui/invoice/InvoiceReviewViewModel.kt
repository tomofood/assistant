package com.example.assistant.ui.invoice

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.invoice.AmountSource
import com.example.assistant.invoice.BundlePlan
import com.example.assistant.invoice.BundleOutcome
import com.example.assistant.invoice.BundleResult
import com.example.assistant.invoice.InvoiceBundler
import com.example.assistant.invoice.InvoiceEditDraft
import com.example.assistant.invoice.InvoiceEditSession
import com.example.assistant.invoice.InvoiceEditSession.Companion.MISSING_FIELDS_MESSAGE
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.invoice.InvoiceSaveOutcome
import com.example.assistant.invoice.missingFields
import com.example.assistant.mail.ArchiveRetention
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.mail.ReadCancellation
import com.example.assistant.mail.ReadCancelledException
import com.example.assistant.share.ShareChannel
import com.example.assistant.share.ShareCoordinator
import com.example.assistant.share.ShareOutcome
import com.example.assistant.share.shareCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 发票打包向导的状态：扫描 → 逐张补全 → 打包前列表 → 打包结果。 */
sealed interface ReviewUiState {
  data object Idle : ReviewUiState

  data class Scanning(val stage: String) : ReviewUiState

  /** 正在补全第 [ordinal]/[total] 张；[message] 非空表示保存被拦下。 */
  data class Editing(
    val invoice: InvoicePreview,
    val ordinal: Int,
    val total: Int,
    val message: String? = null,
  ) : ReviewUiState

  data class Preview(val rows: List<InvoicePreview>, val plan: BundlePlan) : ReviewUiState

  data object Packing : ReviewUiState

  data class Done(val result: BundleResult) : ReviewUiState

  data class Failed(val message: String) : ReviewUiState
}

/**
 * 打包向导的编排：扫描 → 强制补全 → 列表 → ZIP。
 *
 * 只做流程与状态，不含任何 UI；编辑规则、命名规则、ZIP 写法分别在
 * [InvoiceEditSession] 与 [InvoiceBundler] 里，可单独测。
 *
 * 临时文件生命周期（README §4.5.5）：`beginRun()` 在扫描前清 invoices/extracted/archives；
 * 分享成功 90 秒后删 ZIP、失败保留供再次分享、取消立即删；本轮结束 `endRun()` 清
 * invoices/extracted；`exports/` 永不触碰。编辑只改内存对象。
 */
class InvoiceReviewViewModel(
  private val scanner: InvoiceScanner,
  filesDir: java.io.File,
  private val shareCoordinator: ShareCoordinator,
) : ViewModel() {
  private val bundler = InvoiceBundler(scanner.invoicesDir, java.io.File(filesDir, "archives"))

  private val _state = MutableStateFlow<ReviewUiState>(ReviewUiState.Idle)
  val state: StateFlow<ReviewUiState> = _state.asStateFlow()

  /** 最近一次扫描保留的发票；发票 tab 用它渲染简表，不参与打包逻辑。 */
  private val _scanned = MutableStateFlow<List<InvoicePreview>>(emptyList())
  val scanned: StateFlow<List<InvoicePreview>> = _scanned.asStateFlow()

  private val _shareOutcome = MutableStateFlow<ShareOutcome?>(null)
  val shareOutcome: StateFlow<ShareOutcome?> = _shareOutcome.asStateFlow()

  private val _sharing = MutableStateFlow(false)
  val sharing: StateFlow<Boolean> = _sharing.asStateFlow()

  private var session: InvoiceEditSession? = null
  private var dialogTotal = 0
  private var dialogShown = 0

  /** 本轮打包出的 ZIP；reset/onCleared 决定立即删还是等 90 秒定时器。 */
  private var currentArchive: java.io.File? = null

  /** 扫描并进入补全流程。重复调用会被忽略。 */
  fun start(limit: Int = DEFAULT_LIMIT, range: InvoiceScanRange = InvoiceScanRange.All) {
    if (_state.value is ReviewUiState.Scanning || _state.value is ReviewUiState.Packing) return
    viewModelScope.launch {
      try {
        _shareOutcome.value = null
        _sharing.value = false
        _scanned.value = emptyList()
        _state.value = ReviewUiState.Scanning("清理上次批次…")
        // 上一轮的 ZIP 会随 beginRun 一起清掉，先收掉可能还在跑的延迟删除定时器。
        currentArchive?.let { ArchiveRetention.process.keep(it) }
        currentArchive = null
        scanner.beginRun()
        val cancellation = ReadCancellation()

        _state.value = ReviewUiState.Scanning("连接邮箱…")
        val uids = scanner.fetchRecentMessages(limit = limit, range = range, cancellation = cancellation)

        _state.value = ReviewUiState.Scanning("下载附件…")
        val previews = scanner.uidFetchMessages(uids, cancellation)
        val downloaded = scanner.downloadAttachments(previews, cancellation)

        _state.value = ReviewUiState.Scanning("分组…")
        val group = scanner.groupAttachments(downloaded)

        _state.value = ReviewUiState.Scanning("读取 OFD/XML 字段…")
        val withMetadata = scanner.parseMetadata(group.invoices)

        _state.value = ReviewUiState.Scanning("解析 PDF 字段…")
        val invoices = scanner.parsePdf(withMetadata)
        _scanned.value = invoices

        val editSession = InvoiceEditSession(invoices)
        session = editSession
        dialogTotal = editSession.pendingCount()
        dialogShown = 0
        Log.i(
          TAG,
          "scan done invoices=${invoices.size} pending=$dialogTotal " +
            "abandoned=0 nullFields=${
              editSession.pending().joinToString { "${it.fileName}:${it.missingFields().map { f -> f.label }}" }
            }",
        )
        advance()
      } catch (cancelled: ReadCancelledException) {
        _state.value = ReviewUiState.Failed("已取消读取")
      } catch (cancelled: CancellationException) {
        _state.value = ReviewUiState.Failed("已取消读取")
      } catch (error: Exception) {
        Log.w(TAG, "scan failed: ${error.javaClass.simpleName}: ${error.message}")
        _state.value = ReviewUiState.Failed("扫描失败：${error.javaClass.simpleName}")
      }
    }
  }

  /** 保存当前编辑框。字段不全时留在原地并给出提示。 */
  fun save(draft: InvoiceEditDraft) {
    val current = _state.value as? ReviewUiState.Editing ?: return
    val editSession = session ?: return
    when (val outcome = editSession.save(current.invoice.stableId, draft)) {
      is InvoiceSaveOutcome.Incomplete -> {
        Log.i(
          TAG,
          "edit blocked file=${current.invoice.fileName} missing=${outcome.missing.map { it.label }}",
        )
        _state.value = current.copy(message = MISSING_FIELDS_MESSAGE)
      }
      is InvoiceSaveOutcome.Applied -> {
        if (outcome.changed.isNotEmpty() && outcome.invoice.amountSource == AmountSource.MANUAL) {
          Log.i(TAG, "用户手动修改 file=${outcome.invoice.fileName}")
        }
        advance()
      }
      is InvoiceSaveOutcome.Unknown -> _state.value = ReviewUiState.Failed("发票已不在队列：${outcome.stableId}")
    }
  }

  /** 放弃当前这张：不进打包列表，也不进 ZIP。 */
  fun abandon() {
    val current = _state.value as? ReviewUiState.Editing ?: return
    session?.abandon(current.invoice.stableId)
    advance()
  }

  /** 打包前列表确认后开始打包。 */
  fun pack() {
    val editSession = session ?: return
    val rows = editSession.retained
    _state.value = ReviewUiState.Packing
    viewModelScope.launch {
      try {
        when (val outcome = bundler.build(rows)) {
          is BundleOutcome.Success -> {
            currentArchive = outcome.result.file
            _state.value = ReviewUiState.Done(outcome.result)
          }
          is BundleOutcome.Rejected -> _state.value = ReviewUiState.Failed(outcome.reason)
          is BundleOutcome.Failed -> _state.value = ReviewUiState.Failed(outcome.reason)
        }
      } catch (cancelled: CancellationException) {
        _state.value = ReviewUiState.Failed("打包已取消，半成品已删除")
      } catch (error: Exception) {
        _state.value = ReviewUiState.Failed("打包失败：${error.javaClass.simpleName}")
      }
    }
  }

  /** 分享当前 ZIP：优先微信会话，失败回退系统面板；结果写进 [shareOutcome]。 */
  fun share() {
    val done = _state.value as? ReviewUiState.Done ?: return
    if (_sharing.value) return
    _sharing.value = true
    viewModelScope.launch {
      try {
        // 分享在主线程执行：sendReq 是轻量 binder 调用，系统 chooser 的 startActivity 也应在主线程。
        val outcome =
          runCatching { shareCoordinator.share(done.result.file) }
            .getOrElse { error ->
              ShareOutcome(
                channel = ShareChannel.SYSTEM,
                accepted = false,
                reason = "分享异常：${error.javaClass.simpleName}",
                message = "分享异常：${error.javaClass.simpleName}",
              )
            }
        _shareOutcome.value = outcome
        // 受理成功 → 90 秒后删（微信/面板返回后才读）；失败 → 留文件供「再次分享」。
        if (outcome.accepted) {
          ArchiveRetention.process.scheduleDeleteAfterShare(done.result.file)
        } else {
          ArchiveRetention.process.keep(done.result.file)
        }
        Log.i(
          TAG,
          "share channel=${outcome.channel} accepted=${outcome.accepted} " +
            "reason=${outcome.reason} file=${done.result.fileName}",
        )
      } finally {
        _sharing.value = false
        // 本轮结束：invoices/extracted 是运行期暂存，archives 留给保留策略。
        scanner.endRun()
      }
    }
  }

  /** 回到起点，重新扫描。取消本轮：没分享过的 ZIP 立即删，已分享的交给 90 秒定时器。 */
  fun reset() {
    val archive = currentArchive
    if (archive != null) {
      if (_shareOutcome.value == null) {
        ArchiveRetention.process.deleteNow(archive)
      } else {
        ArchiveRetention.process.keep(archive)
      }
    }
    currentArchive = null
    scanner.endRun()
    session = null
    dialogTotal = 0
    dialogShown = 0
    _shareOutcome.value = null
    _sharing.value = false
    _scanned.value = emptyList()
    _state.value = ReviewUiState.Idle
  }

  /** 页面销毁即离开本轮：未分享的 ZIP 立即删，已分享的等 90 秒定时器（进程级 scope 不受影响）。 */
  override fun onCleared() {
    val archive = currentArchive
    if (archive != null && _shareOutcome.value == null) {
      ArchiveRetention.process.deleteNow(archive)
    }
    currentArchive = null
    scanner.endRun()
    super.onCleared()
  }

  private fun advance() {
    val editSession = session ?: return
    val next = editSession.nextPending()
    if (next == null) {
      val rows = editSession.retained
      val leftover = rows.filter { it.missingFields().isNotEmpty() }
      if (leftover.isNotEmpty()) {
        Log.w(TAG, "preview 仍有 ${leftover.size} 张字段为 null：${leftover.map { it.fileName }}")
      }
      _scanned.value = rows
      val plan = bundler.plan(rows)
      Log.i(
        TAG,
        "preview rows=${rows.size} planned=${plan.fileName} total=${plan.totalCents} " +
          "missingAmount=${plan.missingAmountCount} abandoned=${editSession.abandoned.size}",
      )
      _state.value = ReviewUiState.Preview(rows, plan)
      return
    }
    dialogShown++
    Log.i(
      TAG,
      "edit dialog $dialogShown/$dialogTotal file=${next.fileName} " +
        "missing=${next.missingFields().map { it.label }}",
    )
    _state.value = ReviewUiState.Editing(next, dialogShown, dialogTotal, null)
  }

  companion object {
    const val TAG = "InvoiceReview"

    /** 应用内一次最多看最近这么多封邮件，够覆盖一个季度。 */
    const val DEFAULT_LIMIT = 200

    fun from(context: Context): InvoiceReviewViewModel =
      InvoiceReviewViewModel(
        scanner = InvoiceScanner.fromStore(context),
        filesDir = context.applicationContext.filesDir,
        shareCoordinator = shareCoordinator(context),
      )
  }
}
