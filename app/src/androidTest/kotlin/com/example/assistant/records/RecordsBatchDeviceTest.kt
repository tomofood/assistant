package com.example.assistant.records

import android.content.Context
import android.util.Log
import androidx.room.Room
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
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 手动真机复验：批量全选/筛选/导出所选/删除所选。
 *
 * adb shell am instrument -w \
 *   -e class com.example.assistant.records.RecordsBatchDeviceTest \
 *   -e assistant.records.batch true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class RecordsBatchDeviceTest {
  @Test
  fun batchExportAndDelete() {
    runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.records.batch true",
      args.getString("assistant.records.batch") == "true",
    )

    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, WorkbenchDatabase::class.java).build()
    val repository = WorkRecordRepository(db.workRecordDao())
    val exports = File(context.filesDir, "exports")
    val today = LocalDate.of(2026, 11, 21)
    val vm =
      RecordsViewModel(
        repository = repository,
        exporter = RecordExporter(exports),
        shareCoordinator = ShareCoordinator { _, _, _ -> true },
        backup = UnconfiguredRecordsBackup,
        templateStore = MemoryExportTemplateStore(),
        today = { today },
      )

    try {
      repository.add(record(LocalDate.of(2026, 11, 20), "甲", 120000))
      repository.add(record(LocalDate.of(2026, 11, 21), "乙", 5000))
      repository.add(record(LocalDate.of(2026, 10, 31), "丙", 30000))
      repository.add(record(LocalDate.of(2025, 12, 1), "丁", 240000))
      repository.add(record(null, "戊", 0))
      vm.reload()
      withTimeout(10_000) { vm.state.first { !it.loading && it.visible.size == 5 } }

      vm.setBatchMode(true)
      vm.selectAllVisible()
      Log.i(TAG, "all selected=${vm.state.value.selectedVisible.size} records=${vm.state.value.records.size}")

      vm.setDateMode(RecordDateMode.THIS_YEAR)
      Log.i(
        TAG,
        "thisYear visible=${vm.state.value.visible.size} selectedVisible=${vm.state.value.selectedVisible.size} " +
          "selectedIds=${vm.state.value.selectedIds}",
      )
      assertEquals(3, vm.state.value.visible.size)
      assertEquals(3, vm.state.value.selectedVisible.size)

      val beforeFiles = exports.listFiles()?.map { it.name }?.toSet().orEmpty()
      vm.exportSelected()
      val exportedState =
        withTimeout(30_000) { vm.state.first { !it.exporting && it.actionMessage != null } }
      val file =
        exports.listFiles()
          ?.filter { it.name !in beforeFiles }
          ?.maxByOrNull { it.lastModified() }
      assertTrue("应生成导出文件", file != null)
      Log.i(
        TAG,
        "export file=${file?.name} bytes=${file?.length()} message=${exportedState.actionMessage}",
      )

      vm.deleteSelected()
      val afterDelete =
        withTimeout(30_000) {
          vm.state.first {
            !it.deleting && it.actionMessage == "已删除 3 条" && it.visible.isEmpty()
          }
        }
      Log.i(
        TAG,
        "delete remaining=${repository.count()} records=${afterDelete.records.size} " +
          "visible=${afterDelete.visible.size} selectedIds=${afterDelete.selectedIds} " +
          "message=${afterDelete.actionMessage}",
      )
      assertEquals(2, afterDelete.records.size)
      assertEquals("已删除 3 条", afterDelete.actionMessage)
      assertTrue(afterDelete.visible.isEmpty())
      assertEquals(2, repository.count())

      vm.setBatchMode(false)
      assertTrue(vm.state.value.selectedIds.isEmpty())
      Log.i(TAG, "batch off selected=${vm.state.value.selectedIds}")
    } finally {
      repository.clear()
      db.close()
    }
    }
  }

  private fun record(date: LocalDate?, company: String, feeCents: Int) =
    WorkRecord(
      date = date,
      company = company,
      location = "现场",
      category = RecordCategory.REPORT,
      reason = RecordReason.PHOTO,
      feeCents = feeCents,
      note = "",
    )

  private companion object {
    const val TAG = "RecordsBatchDeviceTest"
  }
}
