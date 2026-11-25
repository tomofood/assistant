package com.example.assistant.records

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.backup.UnconfiguredRecordsBackup
import com.example.assistant.data.records.FileImportSnapshotWriter
import com.example.assistant.data.records.WorkbenchDatabase
import com.example.assistant.data.records.toRecord
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.export.XlsxCell
import com.example.assistant.export.XlsxWriter
import com.example.assistant.share.ShareCoordinator
import com.example.assistant.ui.records.RecordsViewModel
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 第二十三轮真机验收：导出 5 条 → 删除本地 → 导入导出的文件 → 逐字段对比 → 快照存在；
 * 再验证列顺序打乱、非工作记录文件明确报错。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.records.RecordsImportDeviceTest \
 *   -e assistant.records.import true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class RecordsImportDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()
  private val today = LocalDate.of(2026, 11, 21)

  private data class RowKey(
    val date: LocalDate?,
    val company: String,
    val location: String,
    val category: String,
    val reason: String,
    val feeCents: Int,
    val note: String,
  )

  private val seeds =
    listOf(
      RowKey(LocalDate.of(2026, 11, 20), "甲公司", "一号楼", RecordCategory.REPORT, "拍照", 120000, "现场拍照"),
      RowKey(LocalDate.of(2026, 11, 15), "甲公司", "二号楼", RecordCategory.BOOK, "评审会", 80050, ""),
      RowKey(LocalDate.of(2026, 10, 31), "乙公司", "厂区", RecordCategory.REPORT, "送审", 30000, ""),
      RowKey(LocalDate.of(2025, 12, 1), "乙公司", "厂区", RecordCategory.BOOK, "复核", 0, ""),
      RowKey(LocalDate.of(2025, 6, 10), "丙公司", "项目部", RecordCategory.REPORT, "审核通过", 240000, ""),
    )

  @Test
  fun exportDeleteImportAndVerify(): Unit = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.records.import true",
      args.getString("assistant.records.import") == "true",
    )

    val db = WorkbenchDatabase.create(context)
    try {
      db.workRecordDao().clear()
      val exports = File(context.filesDir, "exports")
      val vm =
        RecordsViewModel(
          repository = WorkRecordRepository(db.workRecordDao()),
          exporter = RecordExporter(exports),
          shareCoordinator = ShareCoordinator { _, _, _ -> true },
          backup = UnconfiguredRecordsBackup,
          templateStore = MemoryExportTemplateStore(),
          snapshotWriter = FileImportSnapshotWriter(context.filesDir),
          today = { today },
        )
      withTimeout(10_000) { vm.state.first { !it.loading } }

      // 1. 录入 5 条并导出默认模板
      seeds.forEach { seed ->
        vm.openCreate()
        vm.updateDraft {
          it.copy(
            date = seed.date ?: today,
            company = seed.company,
            location = seed.location,
            category = seed.category,
            reason = seed.reason,
            feeText = (seed.feeCents / 100.0).toString(),
            note = seed.note,
          )
        }
        vm.saveDraft()
        withTimeout(10_000) { vm.state.first { state -> state.draft == null } }
      }
      assertEquals(5, db.workRecordDao().count())
      val exported = RecordExporter(exports).export(vm.state.value.records, ExportTemplates.DEFAULT)
      val bytes = exported.readBytes()
      Log.i(TAG, "export file=${exported.name} bytes=${bytes.size}")
      val direct = RecordWorkbookImporter.import(bytes)
      Log.i(TAG, "direct import=$direct")
      assertTrue(
        "导出的文件应能被导入：$direct",
        direct is RecordWorkbookImporter.Result.Success,
      )

      // 2. 删除本地，再导入刚导出的文件（替换全部）
      db.workRecordDao().clear()
      assertEquals(0, db.workRecordDao().count())
      vm.importExcel(exported.name, bytes)
      val preview = withTimeout(10_000) { vm.state.first { it.importPreview != null } }
      assertEquals(5, preview.importPreview!!.outcome.rows.size)
      vm.confirmImport(replace = true)
      val done =
        withTimeout(10_000) {
          vm.state.first { it.importReport != null && !it.importBusy }
        }
      assertEquals("成功 5 条，跳过 0 条", done.importReport!!.message)
      assertEquals(5, db.workRecordDao().count())

      // 3. 与原始数据逐字段对比
      val restored = db.workRecordDao().getAll().map { it.toRecord() }.map(::keyOf)
      assertEquals(seeds.sortedByDescending { it.date }, restored.sortedByDescending { it.date })
      Log.i(TAG, "restored=$restored")

      // 4. 替换前快照存在（本地当时为空）
      val snapshot = File(context.filesDir, FileImportSnapshotWriter.FILE_NAME)
      assertTrue("应写入替换前快照", snapshot.exists())
      assertTrue(
        "快照应记录 0 条当时本地数据",
        snapshot.readText().contains("\"records\":[]"),
      )
      Log.i(TAG, "snapshot=${snapshot.name} bytes=${snapshot.length()}")

      // 5. 列顺序打乱再导入：两列互换，其余列保留
      val reordered =
        File(File(context.filesDir, "imports").apply { mkdirs() }, "reordered.xlsx")
      val headers = listOf("费用", "日期", "企业名称", "备注", "地点", "报告类别", "事由")
      XlsxWriter().write(
        reordered,
        "工作记录",
        headers,
        listOf(
          listOf(
            XlsxCell.Money(BigDecimal("12.50")),
            XlsxCell.DateCell(LocalDate.of(2026, 10, 25)),
            XlsxCell.Text("乱序公司"),
            XlsxCell.Text("乱序备注"),
            XlsxCell.Text("乱序地点"),
            XlsxCell.Text(RecordCategory.BOOK),
            XlsxCell.Text("送审"),
          )
        ),
      )
      val reorderedResult = RecordWorkbookImporter.import(reordered.readBytes())
      assertTrue(
        "乱序表头应能导入：$reorderedResult",
        reorderedResult is RecordWorkbookImporter.Result.Success,
      )
      val reorderedRow =
        (reorderedResult as RecordWorkbookImporter.Result.Success).outcome.rows.single()
      assertEquals("乱序公司", reorderedRow.company)
      assertEquals("乱序地点", reorderedRow.location)
      assertEquals(1250, reorderedRow.feeCents)
      assertEquals("乱序备注", reorderedRow.note)
      assertEquals(LocalDate.of(2026, 10, 25), reorderedRow.date)

      // 6. 非工作记录文件：明确报错，本地数据不变
      val foreign = File(File(context.filesDir, "imports"), "foreign.xlsx")
      XlsxWriter().write(
        foreign,
        "随便",
        listOf("姓名", "年龄"),
        listOf(listOf(XlsxCell.Text("张三"), XlsxCell.Number(BigDecimal(30)))),
      )
      val before = db.workRecordDao().count()
      vm.importExcel(foreign.name, foreign.readBytes())
      val failed = withTimeout(10_000) { vm.state.first { it.importError != null } }
      assertEquals(RecordWorkbookImporter.NOT_RECORD_FILE, failed.importError)
      assertEquals(before, db.workRecordDao().count())
      Log.i(TAG, "foreign rejected message=${failed.importError}")
    } finally {
      runCatching { if (db.isOpen) db.close() }
    }
  }

  private fun keyOf(record: WorkRecord): RowKey =
    RowKey(
      date = record.date,
      company = record.company,
      location = record.location,
      category = record.category,
      reason = record.reason,
      feeCents = record.feeCents,
      note = record.note,
    )

  private companion object {
    const val TAG = "RecordsImportDeviceTest"
  }
}
