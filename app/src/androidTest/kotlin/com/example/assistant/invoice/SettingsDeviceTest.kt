package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.BuildConfig
import com.example.assistant.backup.OssConnectionProbe
import com.example.assistant.data.settings.createInvoiceScanSettingsStore
import com.example.assistant.data.settings.createRecordSettingsStore
import com.example.assistant.mail.ImapCredentialValidator
import com.example.assistant.security.createImapCredentialStore
import com.example.assistant.security.maskEmail
import com.example.assistant.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 设置页真机验收：用设备上已有的 IMAP 凭据走「先验服务器再写密钥库」；
 * 若 OSS 已配置，再走一次真实探针保存。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.SettingsDeviceTest \\
 *   -e assistant.settings true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class SettingsDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun resaveImapAndCheckOss() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.settings true", args.getString("assistant.settings") == "true")

    val imapStore = createImapCredentialStore(context)
    val existing = imapStore.read() ?: error("设备上没有已保存的 IMAP 凭据")
    val settingsStore = createRecordSettingsStore(context)
    val vm =
      SettingsViewModel(
        imapStore = imapStore,
        recordSettingsStore = settingsStore,
        scanSettingsStore = createInvoiceScanSettingsStore(context),
        imapValidator = ImapCredentialValidator(),
        ossProbe = OssConnectionProbe(),
        wechatAppId = BuildConfig.WECHAT_APP_ID,
      )

    val loaded = withTimeout(10_000) { vm.state.first { !it.loading } }
    assertEquals(existing.user, loaded.imapUser)

    // 授权码只从加密存储读进内存，交给设置页同一条保存路径；不写日志。
    vm.setImapAuthCode(existing.authCode)
    vm.saveImap()
    val afterImap = withTimeout(60_000) { vm.state.first { it.imapMessage != null } }
    Log.i(
      TAG,
      "imap save user=${maskEmail(existing.user)} message=${afterImap.imapMessage}",
    )
    assertFalse("IMAP 验证/保存应成功", afterImap.imapMessageIsError)
    assertTrue(afterImap.imapMessage!!.contains("验证通过"))

    val oss = settingsStore.read()
    if (oss == null || !oss.isComplete) {
      Log.i(TAG, "OSS 未配置：设置页已可用，真实探针与备份等待录入配置")
    } else {
      vm.saveOss()
      val afterOss = withTimeout(60_000) { vm.state.first { it.ossMessage != null } }
      Log.i(TAG, "oss probe message=${afterOss.ossMessage}")
      assertFalse("OSS 探针/保存应成功", afterOss.ossMessageIsError)
    }
    Unit
  }

  private companion object {
    const val TAG = "SettingsDeviceTest"
  }
}
