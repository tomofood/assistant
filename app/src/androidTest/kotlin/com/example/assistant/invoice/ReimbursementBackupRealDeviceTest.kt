package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.backup.BackupOutcome
import com.example.assistant.backup.HttpOssClient
import com.example.assistant.backup.ReimbursementBackupService
import com.example.assistant.backup.RestoreOutcome
import com.example.assistant.data.reimbursement.ReimbursementDatabase
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.settings.createRecordSettingsStore
import com.example.assistant.mail.InvoiceScanner
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真实 OSS 备份/恢复：必须在设置页保存过完整配置后运行；未配置则跳过。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.ReimbursementBackupRealDeviceTest \\
 *   -e assistant.backup.real true -e limit 100 \\
 *   -e from 2026-06-01 -e to 2026-07-31 \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ReimbursementBackupRealDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun realBackupAndRestore() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.backup.real true",
      args.getString("assistant.backup.real") == "true",
    )
    val settingsStore = createRecordSettingsStore(context)
    val settings = settingsStore.read()
    assumeTrue("需要先在设置页保存完整的 OSS 配置", settings?.isComplete == true)

    val scanner = InvoiceScanner.fromStore(context)
    val limit = args.getString("limit")?.toIntOrNull() ?: 100
    val from = args.getString("from")?.let { LocalDate.parse(it) }
    val to = args.getString("to")?.let { LocalDate.parse(it) }
    val range =
      if (from != null && to != null) InvoiceScanRange.Between(from, to) else InvoiceScanRange.All

    val rows = ScriptedPipeline.scanAndComplete(scanner, limit, range)
    assertEquals("应保留 34 张", 34, rows.size)

    val db = ReimbursementDatabase.create(context)
    val dao = db.reimbursementDao()
    try {
      dao.clear()
      val repository = ReimbursementRepository(dao)
      assertEquals(34, repository.importSharedInvoices(rows))
      val before = repository.getAll()

      val service =
        ReimbursementBackupService(repository = repository, settingsStore = settingsStore)
      val backedUp = service.backup()
      check(backedUp is BackupOutcome.Success) { "真实备份失败：$backedUp" }
      Log.i(TAG, "real backup count=${backedUp.count} keys=${backedUp.keys}")

      val latestKey = backedUp.keys.first()
      val client = HttpOssClient(settings!!)
      val remote = client.get(latestKey) ?: error("云端读不到 $latestKey")
      Log.i(TAG, "real latest key=$latestKey bytes=${remote.size}")

      dao.clear()
      assertEquals(0, repository.getAll().size)
      val restored = service.restore()
      check(restored is RestoreOutcome.Success) { "真实恢复失败：$restored" }
      val after = repository.getAll()
      Log.i(TAG, "real restore count=${after.size}")
      assertEquals(34, after.size)

      val beforeByKey = before.associateBy { it.key }
      after.forEach { record ->
        val original = beforeByKey[record.key] ?: error("恢复出未知 key=${record.key}")
        assertEquals(original, record)
      }
      Log.i(TAG, "real restore content verified keys=${after.size}")
      assertTrue(remote.isNotEmpty())
    } finally {
      runCatching { db.close() }
    }
    Unit
  }

  private companion object {
    const val TAG = "ReimbursementBackupRealDeviceTest"
  }
}
