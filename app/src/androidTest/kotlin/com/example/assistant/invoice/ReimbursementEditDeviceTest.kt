package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.reimbursement.ReimbursementDatabase
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.reimbursement.toRecord
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.reimbursement.ReimbursementExporter
import com.example.assistant.ui.reimbursement.ReimbursementViewModel
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 报销编辑真机验收：改一条的种类/备注 → Room 只改两列 → 列表与合计刷新 → 重复导入保留编辑。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.ReimbursementEditDeviceTest \\
 *   -e assistant.edit true -e limit 100 \\
 *   -e from 2026-06-01 -e to 2026-07-31 \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ReimbursementEditDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun editCategoryAndNote() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.edit true", args.getString("assistant.edit") == "true")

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

      val categoryStore = MemoryCategoryStore()
      val vm =
        ReimbursementViewModel(
          repository = repository,
          filterStore = MemoryFilterStore(),
          categoryStore = categoryStore,
          exporter = ReimbursementExporter(File(context.filesDir, "exports")),
          backup = NoopBackup(),
          today = { LocalDate.of(2026, 8, 1) },
        )
      val initial = withTimeout(10_000) { vm.state.first { !it.loading } }
      assertEquals(34, initial.visible.size)

      // 先在「餐饮」筛选下改一张交通票 → 行数与合计都应增加。
      vm.setCategories(setOf("餐饮"))
      val before = vm.state.value
      assertEquals(5, before.visible.size)
      assertEquals(15880L, before.totals.totalCents)

      val target =
        initial.records.first { it.category == "交通运输" && it.amountCents == 15300 }
      Log.i(
        TAG,
        "edit target key=${target.key} file=${target.fileName} amount=${target.amountCents} " +
          "category=${target.category}",
      )

      vm.updateEditable(target.key, "餐饮", "真机编辑备注")
      val after =
        withTimeout(10_000) {
          vm.state.first { state ->
            state.records.firstOrNull { it.key == target.key }?.note == "真机编辑备注"
          }
        }

      Log.i(
        TAG,
        "edit after rows=${after.visible.size} total=${after.totals.totalCents} " +
          "summary=${after.summary}",
      )
      assertEquals("餐饮筛选应多出这张票", 6, after.visible.size)
      assertEquals(15880L + 15300L, after.totals.totalCents)

      val edited = after.records.first { it.key == target.key }
      assertEquals("餐饮", edited.category)
      assertEquals("真机编辑备注", edited.note)
      assertEquals("其他字段不能被改", target.invoiceNumber, edited.invoiceNumber)
      assertEquals(target.fileName, edited.fileName)
      assertEquals(target.date, edited.date)
      assertEquals(target.project, edited.project)
      assertEquals(target.amountCents, edited.amountCents)

      val entity = dao.getAll().first { it.key == target.key }
      Log.i(
        TAG,
        "room key=${entity.key} category=${entity.category} note='${entity.note}' " +
          "number=${entity.invoiceNumber} date=${entity.date} amount=${entity.amountCents}",
      )
      assertEquals("餐饮", entity.category)
      assertEquals("真机编辑备注", entity.note)
      assertEquals(target.invoiceNumber, entity.invoiceNumber)
      assertEquals(target.fileName, entity.fileName)
      assertEquals(target.date?.toString(), entity.date)
      assertEquals(target.project, entity.project)
      assertEquals(target.amountCents, entity.amountCents)

      // 重复导入同一批发票：key 已存在，必须跳过并保留编辑值。
      val inserted = ReimbursementRepository(dao).importSharedInvoices(rows)
      val afterImport = dao.getAll().first { it.key == target.key }.toRecord()
      Log.i(
        TAG,
        "reimport inserted=$inserted category=${afterImport.category} note='${afterImport.note}' " +
          "stored=${dao.getAll().size}",
      )
      assertEquals(0, inserted)
      assertEquals("餐饮", afterImport.category)
      assertEquals("真机编辑备注", afterImport.note)
      assertEquals(34, dao.getAll().size)

      // 自定义种类入口（ViewModel 层）：新增后进入下拉选项并持久化。
      val added = vm.addCustomCategory("会议")
      withTimeout(5_000) {
        while (categoryStore.saved == null) delay(50)
      }
      Log.i(
        TAG,
        "custom added=$added saved=${categoryStore.saved} " +
          "options=${vm.state.value.categoryOptions}",
      )
      assertEquals("会议", added)
      assertTrue("会议" in vm.state.value.categoryOptions)
      assertEquals(setOf("会议"), categoryStore.saved)
    } finally {
      runCatching { db.close() }
    }
  }

  private companion object {
    const val TAG = "ReimbursementEditDeviceTest"
  }
}
