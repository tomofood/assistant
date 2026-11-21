package com.example.assistant.invoice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.mail.InvoiceScanner
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 报销 Room 持久化真机验证：34 张真实数据 → 导入 → 关库重开 → 重复导入 → 用户编辑保留。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.ReimbursementRoomDeviceTest \\
 *   -e assistant.room true -e limit 100 \\
 *   -e from 2026-06-01 -e to 2026-07-31 \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ReimbursementRoomDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun persistImportAndSkipExisting() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.room true", args.getString("assistant.room") == "true")

    val scanner = InvoiceScanner.fromStore(context)
    val limit = args.getString("limit")?.toIntOrNull() ?: 100
    val from = args.getString("from")?.let { LocalDate.parse(it) }
    val to = args.getString("to")?.let { LocalDate.parse(it) }
    val range =
      if (from != null && to != null) InvoiceScanRange.Between(from, to) else InvoiceScanRange.All

    val rows = ScriptedPipeline.scanAndComplete(scanner, limit, range)
    assertEquals("应保留 34 张", 34, rows.size)
    ReimbursementRoomChecks.verify(context, rows)
  }
}
