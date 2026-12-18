package com.example.assistant.mail

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.RegressionSamples
import com.example.assistant.security.createImapCredentialStore
import com.example.assistant.security.maskEmail
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 手动真机验证：本地发票经 QQ SMTP 发给自己，再由现有 IMAP 扫描链路收回并解析。
 *
 * 会真的向当前配置邮箱发一封测试邮件，默认跳过：
 * adb shell am instrument -w -e class com.example.assistant.mail.LocalInvoiceSmtpDeviceTest \
 *   -e assistant.local.smtp true com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class LocalInvoiceSmtpDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun sendToSelf_thenScanAndParseSameInvoice() = runBlocking {
    assumeTrue(
      "需要 -e assistant.local.smtp true",
      InstrumentationRegistry.getArguments().getString("assistant.local.smtp") == "true",
    )
    val credentials =
      createImapCredentialStore(context).read()
        ?: error("请先在应用设置页配置 QQ 邮箱凭据")
    val stamp = System.currentTimeMillis()
    val root = File(context.cacheDir, "local-smtp-test-$stamp").apply { mkdirs() }
    val uniqueName = "本地导入验证-$stamp.pdf"
    try {
      val staged = File(root, uniqueName)
      RegressionSamples.file(context, RegressionSamples.CMAP_CONFLICT).copyTo(staged, overwrite = true)
      val mail = LocalInvoiceMail(uniqueName, attachments = listOf(LocalMailAttachment(uniqueName, staged)))

      val outcome = QqSmtpMailer().send(credentials, mail)
      assertTrue("SMTP 发送失败：$outcome", outcome is MailSendOutcome.Sent)
      Log.i(TAG, "smtp sent to=${maskEmail(credentials.user)} file=$uniqueName")

      val scanner = InvoiceScanner.fromStore(context)
      val matched = awaitInInbox(scanner, uniqueName)
      assertNotNull("60 秒内收件箱未出现测试邮件", matched)
      val target = requireNotNull(matched)
      Log.i(TAG, "inbox matched subject=${target.mailSubject} date=${target.mailDate}")

      scanner.beginRun()
      val downloaded = scanner.downloadAttachments(listOf(target))
      val grouped = scanner.groupAttachments(downloaded)
      assertEquals(1, grouped.invoices.size)
      assertEquals(uniqueName, grouped.invoices.single().fileName)
      assertEquals(16, grouped.invoices.single().contentHash.length)

      val parsed = scanner.parsePdf(scanner.parseMetadata(grouped.invoices))
      assertEquals(58200, parsed.single().amountCents)
      Log.i(TAG, "pipeline ok amount=${parsed.single().amountCents} date=${parsed.single().displayDate}")
    } finally {
      root.deleteRecursively()
    }
  }

  private suspend fun awaitInInbox(scanner: InvoiceScanner, fileName: String): InvoicePreview? {
    val deadline = System.currentTimeMillis() + 60_000L
    while (System.currentTimeMillis() < deadline) {
      val uids = scanner.fetchRecentMessages(limit = 20)
      val previews = scanner.uidFetchMessages(uids).previews
      previews.firstOrNull { it.fileName == fileName }?.let { return it }
      delay(3_000L)
    }
    return null
  }

  private companion object {
    const val TAG = "LocalSmtpDeviceTest"
  }
}
