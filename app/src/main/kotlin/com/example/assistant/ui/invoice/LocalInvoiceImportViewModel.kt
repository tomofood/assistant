package com.example.assistant.ui.invoice

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.mail.ImapCredentials
import com.example.assistant.mail.LocalImportWorkspace
import com.example.assistant.mail.LocalInvoiceItem
import com.example.assistant.mail.LocalInvoiceMailer
import com.example.assistant.mail.LocalInvoicePlan
import com.example.assistant.mail.LocalInvoiceProcessor
import com.example.assistant.mail.LocalInvoiceStager
import com.example.assistant.mail.LocalStagedFile
import com.example.assistant.mail.LocalStagingResult
import com.example.assistant.mail.MailSendOutcome
import com.example.assistant.mail.QqSmtpMailer
import com.example.assistant.security.createImapCredentialStore
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 确认页展示的一张待发送发票；字段只读自现有解析结果，缺失保持 null。 */
data class LocalImportItemView(
  val fileName: String,
  val invoiceNumber: String?,
  val amountCents: Int?,
  val displayDate: LocalDate?,
  val seller: String?,
  val project: String?,
  val attachmentNames: List<String>,
  val sizeBytes: Long,
)

enum class LocalImportFailureKind {
  RETRYABLE,
  PERMANENT,
  UNKNOWN,
}

data class LocalImportFailureView(
  val fileName: String,
  val message: String,
  val kind: LocalImportFailureKind,
)

/** 本地发票导入的状态机：读取 → 确认 → 逐张发送 → 结果/重试。 */
sealed interface LocalImportState {
  data object Idle : LocalImportState

  data class Preparing(val message: String) : LocalImportState

  /** 显示原因与明细；关闭后回 Idle。 */
  data class Problem(
    val message: String,
    val details: List<String> = emptyList(),
  ) : LocalImportState

  data class NeedsAccount(val message: String) : LocalImportState

  data class Confirm(
    val items: List<LocalImportItemView>,
    val notices: List<String>,
    val recipient: String,
    val totalBytes: Long,
  ) : LocalImportState

  data class Sending(
    val currentFile: String,
    val done: Int,
    val total: Int,
  ) : LocalImportState

  data class Result(
    val sentCount: Int,
    val total: Int,
    val failures: List<LocalImportFailureView>,
    val canRetry: Boolean,
  ) : LocalImportState
}

/**
 * 微信/手机文件导入编排。
 *
 * 只负责暂存、预检、确认和逐张 SMTP 自寄；不把结果直接加入发票列表，发送后由用户重新扫描
 * QQ 邮箱，沿用现有收信/分组/解析/打包/报销链路。暂存目录独立于 files/invoices，并在成功、
 * 取消或全部放弃后删除；失败重试期间保留。
 */
class LocalInvoiceImportViewModel internal constructor(
  private val loadCredentials: suspend () -> ImapCredentials?,
  private val stageFiles: suspend (File, List<Uri>) -> LocalStagingResult,
  private val buildPlan: suspend (File, List<LocalStagedFile>) -> LocalInvoicePlan,
  private val mailer: LocalInvoiceMailer,
  private val cacheDir: File,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val _state = MutableStateFlow<LocalImportState>(LocalImportState.Idle)
  val state: StateFlow<LocalImportState> = _state.asStateFlow()

  private val _message = MutableStateFlow<String?>(null)
  val message: StateFlow<String?> = _message.asStateFlow()

  private var sessionDir: File? = null
  private var active: ActiveImport? = null
  private var importJob: Job? = null
  private var sendJob: Job? = null

  private data class ActiveImport(
    val plan: LocalInvoicePlan,
    val statuses: MutableList<ItemStatus>,
  )

  private sealed interface ItemStatus {
    data object Pending : ItemStatus

    data object Sent : ItemStatus

    data class RetryableFailure(val message: String) : ItemStatus

    data class PermanentFailure(val message: String) : ItemStatus

    data class Unknown(val message: String) : ItemStatus
  }

  fun start(uris: List<Uri>) {
    if (_state.value !is LocalImportState.Idle) {
      _message.value = "请先完成当前导入"
      return
    }
    _state.value = LocalImportState.Preparing("正在读取文件…")
    importJob =
      viewModelScope.launch {
        try {
          val credentials = loadCredentials()
          if (credentials == null) {
            _state.value =
              LocalImportState.NeedsAccount("请先在设置页配置 QQ 邮箱并开启 SMTP 服务，再导入本地发票")
            return@launch
          }

          val dir = withContext(ioDispatcher) { LocalImportWorkspace.newSession(cacheDir) }
          sessionDir = dir
          _state.value = LocalImportState.Preparing("正在校验并识别发票…")
          val staged = withContext(ioDispatcher) { stageFiles(dir, uris) }
          if (staged.files.isEmpty()) {
            discardSession()
            _state.value = LocalImportState.Problem("没有可发送的发票文件", staged.warnings)
            return@launch
          }

          val plan = withContext(ioDispatcher) { buildPlan(dir, staged.files) }
          val notices = staged.warnings + plan.notices
          if (plan.items.isEmpty()) {
            discardSession()
            _state.value = LocalImportState.Problem("没有识别到可发送的发票", notices)
            return@launch
          }

          active = ActiveImport(plan, plan.items.map { ItemStatus.Pending }.toMutableList())
          _state.value =
            LocalImportState.Confirm(
              items = plan.items.map(LocalInvoiceItem::toView),
              notices = notices,
              recipient = credentials.user,
              totalBytes = plan.items.sumOf { it.sizeBytes },
            )
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          Log.w(TAG, "prepare failed: ${error.javaClass.simpleName}")
          discardSession()
          _state.value =
            LocalImportState.Problem(
              "读取文件失败：${error.message ?: error.javaClass.simpleName}"
            )
        }
      }
  }

  /** 确认页点“发送到我的 QQ 邮箱”。一次只发尚未发送的项，不重复发已成功的票。 */
  fun confirm() {
    if (_state.value !is LocalImportState.Confirm) return
    sendPending()
  }

  /** 结果页只有可重试失败项时允许重试；成功项与结果未知项不会重发。 */
  fun retry() {
    if (_state.value !is LocalImportState.Result) return
    val current = active ?: return
    if (current.statuses.none { it is ItemStatus.RetryableFailure }) return
    sendPending()
  }

  fun cancelConfirm() {
    if (_state.value !is LocalImportState.Confirm) return
    discardSession()
    _state.value = LocalImportState.Idle
  }

  fun dismiss() {
    val current = _state.value
    if (current is LocalImportState.Preparing || current is LocalImportState.Sending) return
    when (current) {
      is LocalImportState.Confirm -> discardSession()
      is LocalImportState.Result -> {
        val sent = current.sentCount
        if (sent > 0) {
          _message.value = "已发送 $sent 张到你的 QQ 邮箱，请重新扫描邮箱收取"
        }
        discardSession()
      }
      else -> Unit
    }
    _state.value = LocalImportState.Idle
  }

  fun consumeMessage() {
    _message.value = null
  }

  private fun sendPending() {
    val current = active ?: return
    if (sendJob?.isActive == true) return
    val pending =
      current.statuses.indices.filter {
        val status = current.statuses[it]
        status is ItemStatus.Pending || status is ItemStatus.RetryableFailure
      }
    if (pending.isEmpty()) return
    _state.value = LocalImportState.Sending(currentFile = "准备发送…", done = 0, total = pending.size)
    sendJob =
      viewModelScope.launch {
        try {
          val credentials = loadCredentials()
          if (credentials == null) {
            discardSession()
            _state.value =
              LocalImportState.NeedsAccount("邮箱凭据不可用，请先在设置页重新配置 QQ 邮箱")
            return@launch
          }
          var done = 0
          for (index in pending) {
            val item = current.plan.items[index]
            _state.value =
              LocalImportState.Sending(
                currentFile = item.preview.fileName,
                done = done,
                total = pending.size,
              )
            current.statuses[index] = sendOne(credentials, item)
            done += 1
          }
          val result = buildResult(current)
          _state.value = result
          if (result.sentCount == result.total && result.failures.isEmpty()) {
            discardSession()
          }
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          Log.w(TAG, "send flow failed: ${error.javaClass.simpleName}")
          current.statuses.indices.forEach { index ->
            if (current.statuses[index] is ItemStatus.Pending) {
              current.statuses[index] = ItemStatus.RetryableFailure("尚未发送，请重试")
            }
          }
          _state.value = buildResult(current)
        }
      }
  }

  private suspend fun sendOne(
    credentials: ImapCredentials,
    item: LocalInvoiceItem,
  ): ItemStatus =
    try {
      when (val outcome = mailer.send(credentials, item.mail)) {
        MailSendOutcome.Sent -> ItemStatus.Sent
        is MailSendOutcome.Failed ->
          if (outcome.retryable) ItemStatus.RetryableFailure(outcome.reason)
          else ItemStatus.PermanentFailure(outcome.reason)
        is MailSendOutcome.Unknown -> ItemStatus.Unknown(outcome.reason)
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (error: Exception) {
      Log.w(TAG, "send threw invoice=${item.preview.fileName}: ${error.javaClass.simpleName}")
      ItemStatus.Unknown("发送异常，邮件可能已发出；请先扫描邮箱确认，不要直接重发")
    }

  private fun buildResult(current: ActiveImport): LocalImportState.Result {
    val failures =
      current.plan.items.mapIndexedNotNull { index, item ->
        when (val status = current.statuses[index]) {
          is ItemStatus.RetryableFailure ->
            LocalImportFailureView(item.preview.fileName, status.message, LocalImportFailureKind.RETRYABLE)
          is ItemStatus.PermanentFailure ->
            LocalImportFailureView(item.preview.fileName, status.message, LocalImportFailureKind.PERMANENT)
          is ItemStatus.Unknown ->
            LocalImportFailureView(item.preview.fileName, status.message, LocalImportFailureKind.UNKNOWN)
          ItemStatus.Sent, ItemStatus.Pending -> null
        }
      }
    val sentCount = current.statuses.count { it is ItemStatus.Sent }
    return LocalImportState.Result(
      sentCount = sentCount,
      total = current.plan.items.size,
      failures = failures,
      canRetry = current.statuses.any { it is ItemStatus.RetryableFailure },
    )
  }

  private fun discardSession() {
    active = null
    sessionDir?.deleteRecursively()
    sessionDir = null
  }

  override fun onCleared() {
    importJob?.cancel()
    sendJob?.cancel()
    sessionDir?.deleteRecursively()
    sessionDir = null
    active = null
    super.onCleared()
  }

  companion object {
    const val TAG = "LocalInvoiceImport"

    fun from(context: Context): LocalInvoiceImportViewModel {
      val appContext = context.applicationContext
      val credentialStore = createImapCredentialStore(appContext)
      val stager = LocalInvoiceStager(appContext)
      val processor = LocalInvoiceProcessor(appContext)
      return LocalInvoiceImportViewModel(
        loadCredentials = {
          runCatching { credentialStore.read() }
            .onFailure { error ->
              Log.w(TAG, "read credentials failed: ${error.javaClass.simpleName}")
            }
            .getOrNull()
        },
        stageFiles = { dir, uris -> stager.stage(dir, uris) },
        buildPlan = { dir, inputs -> processor.plan(dir, inputs) },
        mailer = QqSmtpMailer(),
        cacheDir = appContext.cacheDir,
      )
    }
  }
}

private fun LocalInvoiceItem.toView(): LocalImportItemView =
  LocalImportItemView(
    fileName = preview.fileName,
    invoiceNumber = preview.invoiceNumber,
    amountCents = preview.amountCents,
    displayDate = preview.displayDate,
    seller = preview.seller,
    project = preview.project,
    attachmentNames = mail.attachments.map { it.fileName },
    sizeBytes = sizeBytes,
  )
