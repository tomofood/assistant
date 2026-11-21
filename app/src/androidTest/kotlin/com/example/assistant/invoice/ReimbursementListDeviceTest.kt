package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.reimbursement.ReimbursementDatabase
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.reimbursement.ReimbursementDateMode
import com.example.assistant.reimbursement.ReimbursementExporter
import com.example.assistant.reimbursement.ReimbursementFilter
import com.example.assistant.ui.reimbursement.ReimbursementViewModel
import java.io.File
import java.time.LocalDate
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
 * 报销只读列表真机验收：34 条真实数据 → 列表行数/合计 → 本年 → 餐饮 → 恢复筛选自动展开。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.ReimbursementListDeviceTest \\
 *   -e assistant.list true -e limit 100 \\
 *   -e from 2026-06-01 -e to 2026-07-31 \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ReimbursementListDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun listAndFilter() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.list true", args.getString("assistant.list") == "true")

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
      assertEquals(34, ReimbursementRepository(dao).importSharedInvoices(rows))

      val vm =
        ReimbursementViewModel(
          repository = ReimbursementRepository(dao),
          filterStore = MemoryFilterStore(),
          categoryStore = MemoryCategoryStore(),
          exporter = ReimbursementExporter(File(context.filesDir, "exports")),
          backup = NoopBackup(),
          today = { LocalDate.of(2026, 8, 1) },
        )
      val all = withTimeout(10_000) { vm.state.first { !it.loading } }
      Log.i(
        TAG,
        "list all rows=${all.visible.size} total=${all.totals.totalCents} " +
          "missing=${all.totals.missingAmountCount} summary=${all.summary} " +
          "expanded=${all.filterExpanded}",
      )
      assertEquals(34, all.visible.size)
      assertEquals(255480L, all.totals.totalCents)
      assertEquals(0, all.totals.missingAmountCount)
      assertEquals("全部", all.summary)
      assertFalse(all.filterExpanded)

      vm.setDateMode(ReimbursementDateMode.CURRENT_YEAR)
      val currentYear = vm.state.value
      Log.i(
        TAG,
        "filter 本年 rows=${currentYear.visible.size} total=${currentYear.totals.totalCents} " +
          "summary=${currentYear.summary}",
      )
      assertEquals(34, currentYear.visible.size)
      assertEquals(255480L, currentYear.totals.totalCents)

      vm.setDateMode(ReimbursementDateMode.ALL)
      vm.setCategories(setOf("餐饮"))
      val dining = vm.state.value
      Log.i(
        TAG,
        "filter 餐饮 rows=${dining.visible.size} total=${dining.totals.totalCents} " +
          "summary=${dining.summary} active=${dining.filterActive}",
      )
      assertEquals(5, dining.visible.size)
      assertEquals(15880L, dining.totals.totalCents)
      assertEquals("种类：餐饮", dining.summary)

      vm.setCategories(emptySet())
      vm.setProjectQuery("车票")
      val railway = vm.state.value
      Log.i(
        TAG,
        "filter 项目=车票 rows=${railway.visible.size} total=${railway.totals.totalCents} " +
          "summary=${railway.summary}",
      )
      assertEquals(26, railway.visible.size)
      assertEquals(234050L, railway.totals.totalCents)

      vm.setProjectQuery("")
      vm.setDateMode(ReimbursementDateMode.LAST_YEAR)
      val lastYear = vm.state.value
      Log.i(
        TAG,
        "filter 上年 rows=${lastYear.visible.size} total=${lastYear.totals.totalCents}",
      )
      assertEquals(0, lastYear.visible.size)
      assertEquals(0L, lastYear.totals.totalCents)

      // 恢复上次筛选：启动即展开并应用。
      val restoredVm =
        ReimbursementViewModel(
          repository = ReimbursementRepository(dao),
          filterStore = MemoryFilterStore(ReimbursementFilter(dateMode = ReimbursementDateMode.CURRENT_YEAR)),
          categoryStore = MemoryCategoryStore(),
          exporter = ReimbursementExporter(File(context.filesDir, "exports")),
          backup = NoopBackup(),
          today = { LocalDate.of(2026, 8, 1) },
        )
      val restored = withTimeout(10_000) { restoredVm.state.first { !it.loading } }
      Log.i(
        TAG,
        "restored rows=${restored.visible.size} summary=${restored.summary} " +
          "expanded=${restored.filterExpanded}",
      )
      assertTrue("恢复筛选应自动展开", restored.filterExpanded)
      assertEquals(34, restored.visible.size)
      assertEquals("本年", restored.summary)
    } finally {
      runCatching { db.close() }
    }
  }

  private companion object {
    const val TAG = "ReimbursementListDeviceTest"
  }
}
