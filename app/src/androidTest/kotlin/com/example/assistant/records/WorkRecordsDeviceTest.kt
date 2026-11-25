package com.example.assistant.records

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.backup.UnconfiguredRecordsBackup
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.records.WorkbenchDatabase
import com.example.assistant.share.ShareCoordinator
import com.example.assistant.ui.records.RecordsViewModel
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 工作记录真机验收：录入 5 条 → 列表 / 合计 / 筛选 → 导出 xlsx。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.records.WorkRecordsDeviceTest \\
 *   -e assistant.records true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 *
 * 录入走 [RecordsViewModel] 的 openCreate/updateDraft/saveDraft（与编辑弹窗同一条保存路径）。
 */
@RunWith(AndroidJUnit4::class)
class WorkRecordsDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()
  private val today = LocalDate.of(2026, 11, 21)

  private data class Input(
    val date: LocalDate,
    val company: String,
    val location: String,
    val category: String,
    val reason: String,
    val feeText: String,
    val note: String,
  )

  private val inputs =
    listOf(
      Input(LocalDate.of(2026, 11, 20), "甲公司", "一号楼", RecordCategory.REPORT, "拍照", "1200", "现场拍照"),
      Input(LocalDate.of(2026, 11, 15), "甲公司", "二号楼", RecordCategory.BOOK, "评审会", "800.50", ""),
      Input(LocalDate.of(2026, 10, 31), "乙公司", "厂区", RecordCategory.REPORT, "送审", "300", ""),
      Input(LocalDate.of(2025, 12, 1), "乙公司", "厂区", RecordCategory.BOOK, "复核", "", ""),
      Input(LocalDate.of(2025, 6, 10), "丙公司", "项目部", RecordCategory.REPORT, "审核通过", "2400", ""),
    )

  @Test
  fun fiveRecordsThenFilterAndExport() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.records true", args.getString("assistant.records") == "true")

    val db = WorkbenchDatabase.create(context)
    val dao = db.workRecordDao()
    try {
      dao.clear()
      val exports = File(context.filesDir, "exports")
      val vm =
        RecordsViewModel(
          repository = WorkRecordRepository(dao),
          exporter = RecordExporter(exports),
          shareCoordinator = ShareCoordinator { _, _, _ -> true },
          backup = UnconfiguredRecordsBackup,
          templateStore = MemoryExportTemplateStore(),
          today = { today },
        )
      withTimeout(10_000) { vm.state.first { !it.loading } }

      inputs.forEach { input ->
        vm.openCreate()
        vm.updateDraft {
          it.copy(
            date = input.date,
            company = input.company,
            location = input.location,
            category = input.category,
            reason = input.reason,
            feeText = input.feeText,
            note = input.note,
          )
        }
        vm.saveDraft()
        withTimeout(10_000) { vm.state.first { state -> state.draft == null } }
      }
      assertEquals("应录入 5 条", 5, dao.count())
      Log.i(TAG, "entered rows=${dao.count()}")

      // 列表：日期倒序、费用分、合计
      vm.reload()
      withTimeout(10_000) { vm.state.first { !it.loading } }
      var state = vm.state.value
      assertEquals(5, state.visible.size)
      assertEquals(listOf("2026-11-20", "2026-11-15", "2026-10-31", "2025-12-01", "2025-06-10"),
        state.visible.map { it.date?.toString() })
      assertEquals(listOf(120000, 80050, 30000, 0, 240000), state.visible.map { it.feeCents })
      assertEquals(470050L, state.totals.feeCents)
      Log.i(
        TAG,
        "list rows=${state.visible.size} total=${state.totals.feeCents} " +
          "summary=${state.summary} fees=${state.visible.map { it.feeCents }}",
      )

      // 候选：企业按最近使用、地点按当前企业置顶
      assertEquals(listOf("甲公司", "乙公司", "丙公司"), state.companyOptions)
      vm.openCreate()
      vm.updateDraft { it.copy(company = "甲公司") }
      // 该企业的地点置顶并带徽章，其余企业的地点后置、不带徽章。
      assertEquals(
        listOf("一号楼", "二号楼", "厂区", "项目部"),
        vm.state.value.locationOptions.map { it.value },
      )
      assertEquals(
        listOf(true, true, false, false),
        vm.state.value.locationOptions.map { it.fromCompany },
      )
      vm.dismissDraft()
      Log.i(TAG, "suggest companies=${state.companyOptions}")

      // 筛选
      vm.setDateMode(RecordDateMode.THIS_MONTH)
      assertEquals(2, vm.state.value.visible.size)
      assertEquals(200050L, vm.state.value.totals.feeCents)
      Log.i(TAG, "filter 本月 rows=2 total=${vm.state.value.totals.feeCents}")

      vm.setDateMode(RecordDateMode.THIS_YEAR)
      assertEquals(3, vm.state.value.visible.size)
      assertEquals(230050L, vm.state.value.totals.feeCents)

      vm.setDateMode(RecordDateMode.LAST_YEAR)
      assertEquals(2, vm.state.value.visible.size)
      assertEquals(240000L, vm.state.value.totals.feeCents)
      Log.i(TAG, "filter 上年 rows=2 total=${vm.state.value.totals.feeCents}")

      vm.setDateMode(RecordDateMode.ALL)
      vm.setCompanyQuery("甲")
      assertEquals(2, vm.state.value.visible.size)
      vm.setCompanyQuery("")
      vm.setLocationQuery("厂区")
      assertEquals(2, vm.state.value.visible.size)
      vm.setLocationQuery("")
      vm.setCategories(setOf(RecordCategory.BOOK))
      assertEquals(2, vm.state.value.visible.size)
      assertEquals(80050L, vm.state.value.totals.feeCents)
      vm.setCategories(emptySet())
      vm.setReasons(setOf("评审会", "审核通过"))
      assertEquals(2, vm.state.value.visible.size)
      assertEquals(320050L, vm.state.value.totals.feeCents)
      Log.i(TAG, "filter 事由 rows=2 total=${vm.state.value.totals.feeCents}")
      vm.resetFilters()

      // 导出全部 5 条
      val before = exports.listFiles()?.map { it.name }?.toSet().orEmpty()
      vm.export()
      state = withTimeout(30_000) { vm.state.first { it.message != null && !it.exporting } }
      val message = state.message.orEmpty()
      assertTrue("导出提示应包含条数：$message", message.contains("已导出 5 条"))
      val file = exports.listFiles()?.filter { it.name !in before }?.maxByOrNull { it.lastModified() }
      assertTrue("应生成 xlsx", file != null && file.length() > 0)
      Log.i(TAG, "export file=${file!!.name} bytes=${file.length()} message=$message")
      assertEquals("xlsx", file.extension)

      // 关库重开验证持久化
      db.close()
      val reopened = WorkbenchDatabase.create(context)
      assertEquals(5, reopened.workRecordDao().count())
      reopened.close()
      Log.i(TAG, "reopen rows=5")
      assertNull(vm.state.value.draft)
    } finally {
      runCatching { if (db.isOpen) db.close() }
    }
  }

  private companion object {
    const val TAG = "WorkRecordsDeviceTest"
  }
}
