package com.example.assistant.ui.settings

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.common.runCatchingCancellable
import com.example.assistant.backup.OssConnectionProbe
import com.example.assistant.backup.OssProbe
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.data.settings.InvoiceScanSettingsStore
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.RecordSettingsStore
import com.example.assistant.data.settings.createInvoiceScanSettingsStore
import com.example.assistant.data.settings.createRecordSettingsStore
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.mail.ImapCredentialValidator
import com.example.assistant.mail.ImapCredentials
import com.example.assistant.mail.ImapValidator
import com.example.assistant.security.CredentialUnreadableException
import com.example.assistant.security.ImapCredentialStore
import com.example.assistant.security.createImapCredentialStore
import com.example.assistant.security.maskEmail
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class SettingsUiState(
  val loading: Boolean = true,
  val imapUser: String = "",
  val imapAuthCode: String = "",
  val imapBusy: Boolean = false,
  val imapMessage: String? = null,
  val imapMessageIsError: Boolean = false,
  val ossEndpoint: String = "",
  val ossBucket: String = "",
  val ossPrefix: String = "",
  val ossKeyId: String = "",
  val ossSecret: String = "",
  val ossSecretSaved: Boolean = false,
  val ossBusy: Boolean = false,
  val ossMessage: String? = null,
  val ossMessageIsError: Boolean = false,
  val scanRange: InvoiceScanRange = InvoiceScanRange.All,
  val scanLimitText: String = InvoiceScanSettings.DEFAULT_LIMIT.toString(),
  val scanLimitError: Boolean = false,
  val scanMessage: String? = null,
  val scanMessageIsError: Boolean = false,
)

/**
 * 设置页：IMAP 凭据 + OSS 配置 + 发票扫描范围。
 *
 * - IMAP 保存前先真实登录 imap.qq.com:993，成功才写 DataStore + Tink；
 * - OSS 保存前写 1 字节探针再删，成功才落库；
 * - Secret/授权码只存在于内存与加密存储，日志只打 maskEmail / endpoint / bucket / keyId。
 */
internal class SettingsViewModel(
  private val imapStore: ImapCredentialStore,
  private val recordSettingsStore: RecordSettingsStore,
  private val scanSettingsStore: InvoiceScanSettingsStore,
  private val imapValidator: ImapValidator,
  private val ossProbe: OssProbe,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val _state = MutableStateFlow(SettingsUiState())
  val state: StateFlow<SettingsUiState> = _state.asStateFlow()

  private var savedOssSecret: String = ""

  /** 最近一次合法的 N：输入清空/越界时选范围，仍用这个值落盘。 */
  private var lastValidScanLimit: Int = InvoiceScanSettings.DEFAULT_LIMIT

  /** 连续点 Chip / 改 N 时按到达顺序串行写，避免旧值后落盘覆盖新值。 */
  private val scanSaveMutex = Mutex()

  init {
    load()
  }

  fun load() {
    viewModelScope.launch {
      val imapResult = runCatchingCancellable { imapStore.read() }
      val imap = imapResult.getOrNull()
      val oss = runCatchingCancellable { recordSettingsStore.read() }.getOrNull()
      val scan = runCatchingCancellable { scanSettingsStore.read() }.getOrNull()
      savedOssSecret = oss?.secret.orEmpty()
      lastValidScanLimit = scan?.limit ?: InvoiceScanSettings.DEFAULT_LIMIT
      val imapUnreadable = imapResult.exceptionOrNull() is CredentialUnreadableException
      _state.update {
        it.copy(
          loading = false,
          imapMessage =
            if (imapUnreadable) "已保存的凭据无法解密，请重新填写" else it.imapMessage,
          imapMessageIsError = if (imapUnreadable) true else it.imapMessageIsError,
          imapUser = imap?.user.orEmpty(),
          ossEndpoint = oss?.endpoint.orEmpty(),
          ossBucket = oss?.bucket.orEmpty(),
          ossPrefix = oss?.prefix.orEmpty(),
          ossKeyId = oss?.keyId.orEmpty(),
          ossSecret = "",
          ossSecretSaved = savedOssSecret.isNotEmpty(),
          scanRange = scan?.range ?: InvoiceScanRange.All,
          scanLimitText =
            (scan?.limit ?: InvoiceScanSettings.DEFAULT_LIMIT).toString(),
          scanLimitError = false,
        )
      }
    }
  }

  fun setImapUser(value: String) {
    _state.update { it.copy(imapUser = value, imapMessage = null) }
  }

  fun setImapAuthCode(value: String) {
    _state.update { it.copy(imapAuthCode = value, imapMessage = null) }
  }

  fun setOssEndpoint(value: String) {
    _state.update { it.copy(ossEndpoint = value, ossMessage = null) }
  }

  fun setOssBucket(value: String) {
    _state.update { it.copy(ossBucket = value, ossMessage = null) }
  }

  fun setOssPrefix(value: String) {
    _state.update { it.copy(ossPrefix = value, ossMessage = null) }
  }

  fun setOssKeyId(value: String) {
    _state.update { it.copy(ossKeyId = value, ossMessage = null) }
  }

  fun setOssSecret(value: String) {
    _state.update { it.copy(ossSecret = value, ossMessage = null) }
  }

  /** 选“不限 / 近 5 天 / 近 7 天”；“起止日期”必须走 [setScanBetween]。 */
  fun setScanRange(range: InvoiceScanRange) {
    if (range is InvoiceScanRange.Between) return
    _state.update { it.copy(scanRange = range, scanMessage = null) }
    persistScanSettings()
  }

  /** 选定起止日期后立即生效；两端都包含由 [InvoiceScanRange.Between] 保证。 */
  fun setScanBetween(from: LocalDate, to: LocalDate) {
    if (from.isAfter(to)) {
      _state.update {
        it.copy(scanMessage = "起始日期不能晚于结束日期", scanMessageIsError = true)
      }
      return
    }
    _state.update {
      it.copy(scanRange = InvoiceScanRange.Between(from, to), scanMessage = null)
    }
    persistScanSettings()
  }

  /** 只接受纯数字；空串允许（清空重输），越界只标错不落盘。 */
  fun setScanLimit(text: String) {
    if (text.length > 4 || text.any { !it.isDigit() }) return
    val value = text.toIntOrNull()
    val outOfRange =
      text.isNotEmpty() &&
        (value == null ||
          value !in InvoiceScanSettings.MIN_LIMIT..InvoiceScanSettings.MAX_LIMIT)
    if (!outOfRange && value != null) lastValidScanLimit = value
    _state.update {
      it.copy(scanLimitText = text, scanLimitError = outOfRange, scanMessage = null)
    }
    persistScanSettings()
  }

  /** 把当前范围 + N 写进 DataStore；N 非法时不写，避免把半截输入存进去。 */
  private fun persistScanSettings() {
    viewModelScope.launch {
      // 抢到锁后再取 state：连续点击时最后落盘的总是最新一次选择。
      scanSaveMutex.withLock {
        val current = _state.value
        if (current.scanLimitError) return@withLock
        val limit = current.scanLimitText.toIntOrNull() ?: lastValidScanLimit
        val settings = InvoiceScanSettings(current.scanRange, limit)
        runCatchingCancellable {
            withContext(ioDispatcher) { scanSettingsStore.save(settings) }
          }
          .onSuccess {
            _state.update { it.copy(scanMessage = "已保存", scanMessageIsError = false) }
          }
          .onFailure { error ->
            _state.update {
              it.copy(
                scanMessage = "保存失败：${error.javaClass.simpleName}",
                scanMessageIsError = true,
              )
            }
          }
      }
    }
  }

  /** 先验服务器，成功后才写加密存储。 */
  fun saveImap() {
    val current = _state.value
    val user = current.imapUser.trim()
    val authCode = current.imapAuthCode
    if (user.isEmpty() || authCode.isBlank()) {
      _state.update {
        it.copy(imapMessage = "请填写 QQ 邮箱和授权码", imapMessageIsError = true)
      }
      return
    }
    if (current.imapBusy) return
    _state.update { it.copy(imapBusy = true, imapMessage = null) }

    viewModelScope.launch {
      val validation =
        runCatchingCancellable { withContext(ioDispatcher) { imapValidator.validate(user, authCode) } }
          .getOrElse { Result.failure(it) }
      val saveError =
        if (validation.isSuccess) {
          runCatchingCancellable { imapStore.save(ImapCredentials(user, authCode)) }.exceptionOrNull()
        } else {
          null
        }
      val saved = validation.isSuccess && saveError == null
      if (saved) {
        Log.i(TAG, "IMAP credentials saved user=${maskEmail(user)}")
      }
      _state.update {
        it.copy(
          imapBusy = false,
          imapAuthCode = if (saved) "" else it.imapAuthCode,
          imapMessageIsError = !saved,
          imapMessage =
            when {
              saved -> "验证通过，凭据已加密保存"
              validation.isFailure ->
                validation.exceptionOrNull()?.message ?: "验证失败"
              else -> "验证通过，但写入密钥库失败：${saveError?.javaClass?.simpleName}"
            },
        )
      }
    }
  }

  /** 先写 1 字节探针再删，成功后才保存配置。Secret 留空时沿用已保存的值。 */
  fun saveOss() {
    val current = _state.value
    // AccessKey Secret 不含空白；粘贴常带首尾空格/换行，必须去掉再做签名。
    val secret = current.ossSecret.trim().ifBlank { savedOssSecret }
    if (
      current.ossEndpoint.isBlank() ||
        current.ossBucket.isBlank() ||
        current.ossKeyId.isBlank() ||
        secret.isBlank()
    ) {
      _state.update {
        it.copy(
          ossMessage = "请填写 Endpoint、Bucket、KeyId 和 Secret",
          ossMessageIsError = true,
        )
      }
      return
    }
    if (current.ossBusy) return

    val settings =
      RecordSettings(
        endpoint = current.ossEndpoint.trim(),
        bucket = current.ossBucket.trim(),
        prefix = current.ossPrefix.trim(),
        keyId = current.ossKeyId.trim(),
        secret = secret,
      )
    _state.update { it.copy(ossBusy = true, ossMessage = null) }
    Log.i(
      TAG,
      "OSS probe start endpoint=${settings.endpoint} bucket=${settings.bucket} " +
        "prefix=${settings.prefix} keyId=${settings.keyId}",
    )

    viewModelScope.launch {
      val probe =
        runCatchingCancellable { withContext(ioDispatcher) { ossProbe.probe(settings) } }
          .getOrElse { Result.failure(it) }
      val saveError =
        if (probe.isSuccess) {
          runCatchingCancellable { recordSettingsStore.save(settings) }.exceptionOrNull()
        } else {
          null
        }
      val saved = probe.isSuccess && saveError == null
      if (!saved) {
        Log.w(
          TAG,
          "OSS probe failed endpoint=${settings.endpoint} bucket=${settings.bucket} " +
            "error=${probe.exceptionOrNull()?.message ?: saveError?.message}",
        )
      }
      if (saved) {
        savedOssSecret = secret
        Log.i(
          TAG,
          "OSS settings saved endpoint=${settings.endpoint} bucket=${settings.bucket} " +
            "prefix=${settings.prefix} keyId=${settings.keyId}",
        )
      }
      _state.update {
        it.copy(
          ossBusy = false,
          ossSecret = if (saved) "" else it.ossSecret,
          ossSecretSaved = saved || it.ossSecretSaved,
          ossMessageIsError = !saved,
          ossMessage =
            when {
              saved -> "连接成功，配置已保存"
              probe.isFailure -> "连接失败：${probe.exceptionOrNull()?.message ?: "未知错误"}"
              else -> "连接成功，但保存配置失败：${saveError?.javaClass?.simpleName}"
            },
        )
      }
    }
  }

  companion object {
    const val TAG = "Settings"

    fun from(context: Context): SettingsViewModel {
      val appContext = context.applicationContext
      return SettingsViewModel(
        imapStore = createImapCredentialStore(appContext),
        recordSettingsStore = createRecordSettingsStore(appContext),
        scanSettingsStore = createInvoiceScanSettingsStore(appContext),
        imapValidator = ImapCredentialValidator(),
        ossProbe = OssConnectionProbe(),
      )
    }
  }
}