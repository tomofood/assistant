package com.example.assistant.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.assistant.backup.OssProbe
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.data.settings.InvoiceScanSettingsStore
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.RecordSettingsStore
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.mail.ImapCredentials
import com.example.assistant.mail.ImapValidator
import com.example.assistant.security.ImapCredentialStore
import com.example.assistant.ui.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 设置页「发票扫描」区：默认值与选范围即保存。 */
class SettingsScanSectionTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun scanSection_showsDefaultsAndSavesRange() {
    val scanStore = FakeScanStore()
    val vm = SettingsViewModel(
      imapStore = FakeImapStore,
      recordSettingsStore = FakeRecordStore,
      scanSettingsStore = scanStore,
      imapValidator = FakeValidator,
      ossProbe = FakeProbe,
      wechatAppId = "",
    )

    composeTestRule.setContent { Theme { SettingsScreen(onBack = {}, viewModel = vm) } }
    composeTestRule.waitUntil(5_000) {
      composeTestRule.onAllNodesWithText("发票扫描").fetchSemanticsNodes().isNotEmpty()
    }

    composeTestRule.onNodeWithText("扫描最近 N 封").assertExists()
    composeTestRule.onNodeWithText("扫描收件箱最近 200 封邮件").assertExists()

    composeTestRule.onNodeWithText("近 7 天").performScrollTo().performClick()
    composeTestRule.waitUntil(5_000) {
      scanStore.settings.range == InvoiceScanRange.Last7Days
    }
    assertEquals(200, scanStore.settings.limit)
  }

  private class FakeScanStore : InvoiceScanSettingsStore {
    var settings = InvoiceScanSettings()

    override suspend fun read(): InvoiceScanSettings = settings

    override suspend fun save(settings: InvoiceScanSettings) {
      this.settings = settings
    }
  }

  private object FakeImapStore : ImapCredentialStore {
    override suspend fun read(): ImapCredentials? = null

    override suspend fun save(credentials: ImapCredentials) = Unit

    override suspend fun clear() = Unit
  }

  private object FakeRecordStore : RecordSettingsStore {
    override suspend fun read(): RecordSettings? = null

    override suspend fun save(settings: RecordSettings) = Unit

    override suspend fun clear() = Unit
  }

  private object FakeValidator : ImapValidator {
    override suspend fun validate(user: String, authCode: String): Result<Unit> =
      Result.success(Unit)
  }

  private object FakeProbe : OssProbe {
    override fun probe(settings: RecordSettings): Result<Unit> = Result.success(Unit)
  }
}
