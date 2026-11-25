package com.example.assistant.records

import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.backup.UnconfiguredRecordsBackup
import com.example.assistant.data.records.WorkRecordDao
import com.example.assistant.data.records.WorkRecordEntity
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.records.toEntity
import com.example.assistant.ui.records.RecordsScreen
import com.example.assistant.share.ShareCoordinator
import com.example.assistant.ui.records.RecordsViewModel
import com.example.assistant.ui.theme.Theme
import java.io.File
import java.time.LocalDate
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 工作记录页的渲染冒烟：列表、底部合计、点行弹编辑窗。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.records.RecordsScreenUiTest \\
 *   -e assistant.records.ui true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class RecordsScreenUiTest {
  @get:Rule val compose = createComposeRule()

  private class FakeDao(private val rows: MutableList<WorkRecordEntity>) : WorkRecordDao {
    override suspend fun getAll(): List<WorkRecordEntity> =
      rows.sortedWith(compareByDescending<WorkRecordEntity> { it.date ?: "" }.thenByDescending { it.id })

    override suspend fun getById(id: Long): WorkRecordEntity? = rows.firstOrNull { it.id == id }
    override suspend fun count(): Int = rows.size
    override suspend fun insert(record: WorkRecordEntity): Long {
      rows += record
      return record.id
    }
    override suspend fun insertAll(records: List<WorkRecordEntity>) {
      rows += records
    }
    override suspend fun update(record: WorkRecordEntity): Int = 0
    override suspend fun deleteById(id: Long): Int = 0
    override suspend fun deleteByIds(ids: List<Long>): Int {
      val before = rows.size
      rows.removeAll { it.id in ids }
      return before - rows.size
    }
    override suspend fun clear() = rows.clear()
  }

  @Test
  fun listTotalAndDialog() {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.records.ui true", args.getString("assistant.records.ui") == "true")

    val rows =
      mutableListOf(
        WorkRecord(id = 1, date = LocalDate.of(2026, 11, 20), company = "甲公司", location = "一号楼", feeCents = 120000)
          .toEntity(),
        WorkRecord(id = 2, date = LocalDate.of(2026, 10, 31), company = "乙公司", location = "厂区", reason = "送审", feeCents = 10000)
          .toEntity(),
      )
    val vm =
      RecordsViewModel(
        repository = WorkRecordRepository(FakeDao(rows)),
        exporter =
          object : RecordExportSink {
            override fun export(records: List<WorkRecord>): File = File("工作记录-ui.xlsx")
          },
        shareCoordinator = ShareCoordinator { _, _, _ -> true },
        backup = UnconfiguredRecordsBackup,
        templateStore = MemoryExportTemplateStore(),
        today = { LocalDate.of(2026, 11, 21) },
      )

    compose.setContent { Theme { RecordsScreen(vm) } }
    compose.waitUntil(timeoutMillis = 10_000) { vm.state.value.visible.size == 2 }
    compose.waitForIdle()

    compose.onNodeWithText("合计 · 共 2 条 · ¥1300.00").assertIsDisplayed()
    compose.onNodeWithText("导出").assertIsDisplayed()
    compose.onNodeWithText("新增").assertIsDisplayed()
    compose.onNodeWithText("甲公司").assertIsDisplayed()
    Log.i(TAG, "list rendered rows=${vm.state.value.visible.size}")

    compose.onNodeWithText("甲公司").performClick()
    compose.waitForIdle()
    compose.onNodeWithText("编辑工作记录").assertIsDisplayed()
    compose.onNodeWithText("企业名称").assertExists()
    compose.onNodeWithText("地点").assertExists()

    compose.onNodeWithText("取消").performClick()
    compose.waitForIdle()
    compose.onNodeWithText("编辑工作记录").assertDoesNotExist()
    Log.i(TAG, "dialog opened and dismissed")
  }

  private companion object {
    const val TAG = "RecordsScreenUiTest"
  }
}
