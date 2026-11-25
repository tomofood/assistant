package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.reimbursement.ReimbursementDatabase
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.reimbursement.ReimbursementExporter
import com.example.assistant.ui.reimbursement.ReimbursementViewModel
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 报销批量导出真机验收：34 条全选 → 导出 → 文件/行数/表头。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.ReimbursementExportDeviceTest \\
 *   -e assistant.export true -e limit 100 \\
 *   -e from 2026-06-01 -e to 2026-07-31 \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ReimbursementExportDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun exportAll() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.export true", args.getString("assistant.export") == "true")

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

      val exportsDir = File(context.filesDir, "exports")
      exportsDir.mkdirs()
      val before = exportsDir.listFiles()?.map { it.name }?.toSet().orEmpty()
      val vm =
        ReimbursementViewModel(
          repository = repository,
          filterStore = MemoryFilterStore(),
          categoryStore = MemoryCategoryStore(),
          exporter = ReimbursementExporter(exportsDir),
          backup = NoopBackup(),
          today = { LocalDate.of(2026, 8, 1) },
        )
      val loaded = withTimeout(10_000) { vm.state.first { !it.loading } }
      assertEquals(34, loaded.visible.size)

      vm.setBatchMode(true)
      vm.selectAllVisible()
      assertEquals(34, vm.state.value.selectedVisible.size)

      vm.exportSelected()
      val done = withTimeout(30_000) { vm.state.first { !it.exporting } }
      Log.i(TAG, "export message=${done.actionMessage}")
      // 导出成功后不再显示「已导出 N 条」。
      assertNull(done.actionMessage)

      val file =
        exportsDir.listFiles()?.firstOrNull { it.name !in before }
          ?: error("没有找到新导出的 xlsx")
      Log.i(
        TAG,
        "export file=${file.name} size=${file.length()} path=${file.absolutePath}",
      )
      assertTrue("导出文件不能为空", file.length() > 0)

      ZipFile(file).use { zip ->
        val entry = zip.getEntry("xl/worksheets/sheet1.xml") ?: error("缺少 sheet1.xml")
        val sheet = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
        val rowCount = Regex("<row ").findAll(sheet).count()
        Log.i(TAG, "export rows=$rowCount headers=7")
        assertEquals("1 行表头 + 34 行数据", 35, rowCount)
        listOf("发票文件名", "发票号码", "日期", "项目", "金额", "种类", "备注").forEach { header ->
          assertTrue("缺少表头 $header", sheet.contains(header))
        }
        listOf("A1", "B1", "C1", "D1", "E1", "F1", "G1").forEach { cell ->
          assertTrue("缺少表头单元格 $cell", sheet.contains("r=\"$cell\""))
        }
        assertFalse("不应有第八列", sheet.contains("r=\"H1\""))
      }
    } finally {
      runCatching { db.close() }
    }
  }

  private companion object {
    const val TAG = "ReimbursementExportDeviceTest"
  }
}
