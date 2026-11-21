package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.backup.BackupOutcome
import com.example.assistant.backup.OssClient
import com.example.assistant.backup.ReimbursementBackupService
import com.example.assistant.backup.RestoreOutcome
import com.example.assistant.data.reimbursement.ReimbursementDatabase
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.createRecordSettingsStore
import com.example.assistant.mail.InvoiceScanner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 报销 OSS 备份/恢复真机验收：34 条 → 三份对象 → manifest → 清空本地 → 恢复 34 条且内容一致。
 *
 * 网络层用内存实现，验证对象键/JSON/清单/替换语义；真实 Bucket 需要 workload 统计模块的
 * record_settings（本轮只有数据层，无设置页）。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.ReimbursementBackupDeviceTest \\
 *   -e assistant.backup true -e limit 100 \\
 *   -e from 2026-06-01 -e to 2026-07-31 \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ReimbursementBackupDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  private class MemoryOss : OssClient {
    val objects = LinkedHashMap<String, String>()
    val deleted = mutableListOf<String>()

    override fun put(key: String, body: ByteArray, contentType: String): Int {
      objects[key] = body.decodeToString()
      return 200
    }

    override fun get(key: String): ByteArray? = objects[key]?.toByteArray()

    override fun delete(key: String): Int {
      deleted += key
      objects.remove(key)
      return 204
    }
  }

  @Test
  fun backupThenRestore() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.backup true", args.getString("assistant.backup") == "true")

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

      val settingsStore = createRecordSettingsStore(context)
      settingsStore.clear()
      val settings =
        RecordSettings(
          endpoint = "https://oss.example.com",
          bucket = "demo-bucket",
          prefix = "test",
          keyId = "test-key",
          secret = "test-secret",
        )
      settingsStore.save(settings)
      assertEquals("配置应能加解密读回", settings, settingsStore.read())

      val memory = MemoryOss()
      val service =
        ReimbursementBackupService(
          repository = repository,
          settingsStore = settingsStore,
          clientFactory = { memory },
          clock = { Instant.parse("2026-11-21T05:00:00Z") },
          zoneId = ZoneOffset.UTC,
        )

      val before = repository.getAll()
      val backedUp = service.backup()
      check(backedUp is BackupOutcome.Success) { "备份失败：$backedUp" }
      Log.i(
        TAG,
        "backup count=${backedUp.count} keys=${backedUp.keys} objects=${memory.objects.keys}",
      )
      assertEquals(34, backedUp.count)
      assertEquals(
        listOf(
          "test/reimbursements.json",
          "test/backups/reimbursements-20261121-050000.json",
          "test/reimbursements-manifest.json",
        ),
        backedUp.keys,
      )
      val manifestJson = memory.objects.getValue("test/reimbursements-manifest.json")
      Log.i(TAG, "manifest=$manifestJson")
      assertTrue(manifestJson.contains("reimbursements-20261121-050000.json"))

      // 清空本地，再从云端恢复。
      dao.clear()
      assertEquals(0, repository.getAll().size)
      val restored = service.restore()
      check(restored is RestoreOutcome.Success) { "恢复失败：$restored" }
      val after = repository.getAll()
      Log.i(TAG, "restore count=${after.size}")
      assertEquals(34, after.size)

      val beforeByKey = before.associateBy { it.key }
      after.forEach { record ->
        val original = beforeByKey[record.key] ?: error("恢复出未知 key=${record.key}")
        assertEquals(original, record)
      }
      Log.i(TAG, "restore content verified keys=${after.size}")

      settingsStore.clear()
      Log.i(TAG, "settings cleared")
    } finally {
      runCatching { db.close() }
    }
    Unit
  }

  private companion object {
    const val TAG = "ReimbursementBackupDeviceTest"
  }
}
