package com.example.assistant.ui.settings

import com.example.assistant.backup.OssProbe
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.data.settings.InvoiceScanSettingsStore
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.RecordSettingsStore
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.mail.ImapCredentials
import com.example.assistant.mail.ImapValidator
import com.example.assistant.security.CredentialUnreadableException
import com.example.assistant.security.ImapCredentialStore
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
  private val dispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private class FakeImapStore(var credentials: ImapCredentials? = null) : ImapCredentialStore {
    override suspend fun read(): ImapCredentials? = credentials

    override suspend fun save(credentials: ImapCredentials) {
      this.credentials = credentials
    }

    override suspend fun clear() {
      credentials = null
    }
  }

  private class UnreadableImapStore : ImapCredentialStore {
    override suspend fun read(): ImapCredentials? =
      throw CredentialUnreadableException(IllegalStateException("bad tag"))

    override suspend fun save(credentials: ImapCredentials) = Unit

    override suspend fun clear() = Unit
  }

  private class FakeSettingsStore(var settings: RecordSettings? = null) : RecordSettingsStore {
    override suspend fun read(): RecordSettings? = settings

    override suspend fun save(settings: RecordSettings) {
      this.settings = settings
    }

    override suspend fun clear() {
      settings = null
    }
  }

  private class FakeScanStore(var settings: InvoiceScanSettings = InvoiceScanSettings()) :
    InvoiceScanSettingsStore {
    override suspend fun read(): InvoiceScanSettings = settings

    override suspend fun save(settings: InvoiceScanSettings) {
      this.settings = settings
    }
  }

  private class FakeValidator(var result: Result<Unit> = Result.success(Unit)) : ImapValidator {
    var lastUser: String? = null
    var lastCode: String? = null

    override suspend fun validate(user: String, authCode: String): Result<Unit> {
      lastUser = user
      lastCode = authCode
      return result
    }
  }

  private class FakeProbe(var result: Result<Unit> = Result.success(Unit)) : OssProbe {
    var lastSettings: RecordSettings? = null

    override fun probe(settings: RecordSettings): Result<Unit> {
      lastSettings = settings
      return result
    }
  }

  private fun viewModel(
    imapStore: ImapCredentialStore = FakeImapStore(),
    settingsStore: FakeSettingsStore = FakeSettingsStore(),
    validator: FakeValidator = FakeValidator(),
    probe: FakeProbe = FakeProbe(),
    scanStore: FakeScanStore = FakeScanStore(),
  ) = SettingsViewModel(
    imapStore = imapStore,
    recordSettingsStore = settingsStore,
    scanSettingsStore = scanStore,
    imapValidator = validator,
    ossProbe = probe,
    ioDispatcher = dispatcher,
  )

  @Test
  fun `凭据无法解密时提示重新填写`() = runTest(dispatcher) {
    val vm = viewModel(imapStore = UnreadableImapStore())
    advanceUntilIdle()

    val state = vm.state.value
    assertFalse(state.loading)
    assertEquals("", state.imapUser)
    assertEquals("已保存的凭据无法解密，请重新填写", state.imapMessage)
    assertTrue(state.imapMessageIsError)
  }

  @Test
  fun `加载时回填邮箱与 OSS 配置，Secret 只显示已保存标记`() = runTest(dispatcher) {
    val vm =
      viewModel(
        imapStore = FakeImapStore(ImapCredentials("user@qq.com", "stored-code")),
        settingsStore =
          FakeSettingsStore(
            RecordSettings("https://oss.example.com", "bucket", "prefix", "key-id", "stored-secret")
          ),
      )
    advanceUntilIdle()

    val state = vm.state.value
    assertFalse(state.loading)
    assertEquals("user@qq.com", state.imapUser)
    assertEquals("", state.imapAuthCode)
    assertEquals("https://oss.example.com", state.ossEndpoint)
    assertEquals("bucket", state.ossBucket)
    assertEquals("prefix", state.ossPrefix)
    assertEquals("key-id", state.ossKeyId)
    assertEquals("", state.ossSecret)
    assertTrue(state.ossSecretSaved)
  }

  @Test
  fun `IMAP 验证通过后才写入密钥库并清空授权码`() = runTest(dispatcher) {
    val imapStore = FakeImapStore()
    val validator = FakeValidator()
    val vm = viewModel(imapStore = imapStore, validator = validator)
    advanceUntilIdle()

    vm.setImapUser(" user@qq.com ")
    vm.setImapAuthCode("auth-code")
    vm.saveImap()
    advanceUntilIdle()

    assertEquals("user@qq.com", validator.lastUser)
    assertEquals("auth-code", validator.lastCode)
    assertEquals(ImapCredentials("user@qq.com", "auth-code"), imapStore.credentials)
    assertEquals("验证通过，凭据已加密保存", vm.state.value.imapMessage)
    assertEquals("", vm.state.value.imapAuthCode)
    assertFalse(vm.state.value.imapMessageIsError)
  }

  @Test
  fun `IMAP 验证失败不写密钥库`() = runTest(dispatcher) {
    val imapStore = FakeImapStore()
    val validator = FakeValidator(Result.failure(IllegalStateException("邮箱或授权码不正确")))
    val vm = viewModel(imapStore = imapStore, validator = validator)
    advanceUntilIdle()

    vm.setImapUser("user@qq.com")
    vm.setImapAuthCode("bad-code")
    vm.saveImap()
    advanceUntilIdle()

    assertNull(imapStore.credentials)
    assertEquals("邮箱或授权码不正确", vm.state.value.imapMessage)
    assertTrue(vm.state.value.imapMessageIsError)
    assertEquals("bad-code", vm.state.value.imapAuthCode)
  }

  @Test
  fun `OSS 探测成功后才保存并把 Secret 清出界面`() = runTest(dispatcher) {
    val settingsStore = FakeSettingsStore()
    val probe = FakeProbe()
    val vm = viewModel(settingsStore = settingsStore, probe = probe)
    advanceUntilIdle()

    vm.setOssEndpoint("https://oss.example.com")
    vm.setOssBucket("bucket")
    vm.setOssPrefix("prefix")
    vm.setOssKeyId("key-id")
    vm.setOssSecret("secret")
    vm.saveOss()
    advanceUntilIdle()

    val expected =
      RecordSettings("https://oss.example.com", "bucket", "prefix", "key-id", "secret")
    assertEquals(expected, probe.lastSettings)
    assertEquals(expected, settingsStore.settings)
    assertEquals("连接成功，配置已保存", vm.state.value.ossMessage)
    assertEquals("", vm.state.value.ossSecret)
    assertTrue(vm.state.value.ossSecretSaved)
  }

  @Test
  fun `Secret 留空时沿用已保存的值`() = runTest(dispatcher) {
    val settingsStore =
      FakeSettingsStore(
        RecordSettings("https://oss.example.com", "bucket", "", "key-id", "saved-secret")
      )
    val probe = FakeProbe()
    val vm = viewModel(settingsStore = settingsStore, probe = probe)
    advanceUntilIdle()

    vm.setOssBucket("new-bucket")
    vm.saveOss()
    advanceUntilIdle()

    assertEquals("saved-secret", probe.lastSettings?.secret)
    assertEquals("new-bucket", settingsStore.settings?.bucket)
  }

  @Test
  fun `OSS 探测失败不保存`() = runTest(dispatcher) {
    val settingsStore = FakeSettingsStore()
    val probe = FakeProbe(Result.failure(IllegalStateException("HTTP 403")))
    val vm = viewModel(settingsStore = settingsStore, probe = probe)
    advanceUntilIdle()

    vm.setOssEndpoint("https://oss.example.com")
    vm.setOssBucket("bucket")
    vm.setOssKeyId("key-id")
    vm.setOssSecret("secret")
    vm.saveOss()
    advanceUntilIdle()

    assertNull(settingsStore.settings)
    assertEquals("连接失败：HTTP 403", vm.state.value.ossMessage)
    assertTrue(vm.state.value.ossMessageIsError)
    assertEquals("secret", vm.state.value.ossSecret)
  }

  @Test
  fun `必填缺失时直接提示且不发网络请求`() = runTest(dispatcher) {
    val imapStore = FakeImapStore()
    val validator = FakeValidator()
    val settingsStore = FakeSettingsStore()
    val probe = FakeProbe()
    val vm = viewModel(imapStore, settingsStore, validator, probe)
    advanceUntilIdle()

    vm.setImapUser("user@qq.com")
    vm.saveImap()
    vm.setOssEndpoint("https://oss.example.com")
    vm.saveOss()
    advanceUntilIdle()

    assertNull(validator.lastUser)
    assertNull(probe.lastSettings)
    assertEquals("请填写 QQ 邮箱和授权码", vm.state.value.imapMessage)
    assertEquals("请填写 Endpoint、Bucket、KeyId 和 Secret", vm.state.value.ossMessage)
  }

  @Test
  fun `加载时回填扫描范围与 N`() = runTest(dispatcher) {
    val vm =
      viewModel(scanStore = FakeScanStore(InvoiceScanSettings(InvoiceScanRange.Last7Days, 300)))
    advanceUntilIdle()

    assertEquals(InvoiceScanRange.Last7Days, vm.state.value.scanRange)
    assertEquals("300", vm.state.value.scanLimitText)
  }

  @Test
  fun `选范围立即写入 DataStore`() = runTest(dispatcher) {
    val scanStore = FakeScanStore()
    val vm = viewModel(scanStore = scanStore)
    advanceUntilIdle()

    vm.setScanRange(InvoiceScanRange.Last5Days)
    advanceUntilIdle()

    assertEquals(InvoiceScanSettings(InvoiceScanRange.Last5Days, 200), scanStore.settings)
    assertEquals("已保存", vm.state.value.scanMessage)
    assertFalse(vm.state.value.scanMessageIsError)
  }

  @Test
  fun `起止日期写入 DataStore`() = runTest(dispatcher) {
    val scanStore = FakeScanStore()
    val vm = viewModel(scanStore = scanStore)
    advanceUntilIdle()

    vm.setScanBetween(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 31))
    advanceUntilIdle()

    assertEquals(
      InvoiceScanSettings(
        InvoiceScanRange.Between(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 31)),
        200,
      ),
      scanStore.settings,
    )
  }

  @Test
  fun `N 越界只标错不落盘，合法值立即保存`() = runTest(dispatcher) {
    val scanStore = FakeScanStore()
    val vm = viewModel(scanStore = scanStore)
    advanceUntilIdle()

    vm.setScanLimit("10")
    advanceUntilIdle()
    assertTrue(vm.state.value.scanLimitError)
    assertEquals(InvoiceScanSettings(), scanStore.settings)

    vm.setScanLimit("900")
    advanceUntilIdle()
    assertFalse(vm.state.value.scanLimitError)
    assertEquals(InvoiceScanSettings(InvoiceScanRange.All, 900), scanStore.settings)
  }

  @Test
  fun `N 清空后选范围仍用上次合法值落盘`() = runTest(dispatcher) {
    val scanStore = FakeScanStore(InvoiceScanSettings(InvoiceScanRange.All, 300))
    val vm = viewModel(scanStore = scanStore)
    advanceUntilIdle()

    vm.setScanLimit("")
    advanceUntilIdle()
    vm.setScanRange(InvoiceScanRange.Last5Days)
    advanceUntilIdle()

    assertEquals(InvoiceScanSettings(InvoiceScanRange.Last5Days, 300), scanStore.settings)
  }
}

