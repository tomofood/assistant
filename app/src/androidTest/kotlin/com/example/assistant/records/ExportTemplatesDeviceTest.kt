package com.example.assistant.records

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.records.WorkbenchDatabase
import com.example.assistant.data.records.createExportTemplateStore
import com.example.assistant.ui.records.ExportTemplatesViewModel
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 导出模板真机流程：新建测试模板 → 导出 5 条 → 编辑默认日期格式 → 导出 →
 * 删除测试模板 → 重新创建 DataStore 验证持久化。
 *
 * adb shell am instrument -w \
 *   -e class com.example.assistant.records.ExportTemplatesDeviceTest \
 *   -e assistant.templates true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class ExportTemplatesDeviceTest {
  @Test
  fun templateFlow() {
    runBlocking {
      val args = InstrumentationRegistry.getArguments()
      assumeTrue(
        "需要 -e assistant.templates true",
        args.getString("assistant.templates") == "true",
      )
      val keepFiles = args.getString("assistant.templates.keep") == "true"

      val context = ApplicationProvider.getApplicationContext<Context>()
      val store = createExportTemplateStore(context)
      val originalTemplates = store.load()
      store.save(listOf(ExportTemplates.DEFAULT))

      val db = Room.inMemoryDatabaseBuilder(context, WorkbenchDatabase::class.java).build()
      val repository = WorkRecordRepository(db.workRecordDao())
      val exports = File(context.filesDir, "exports-template-test")
      val viewModel = ExportTemplatesViewModel(store)
      try {
        withTimeout(10_000) { viewModel.state.first { !it.loading } }

        // 1. 新建“测试模板”：序号 / 企业名称 / 备注列（默认值“无”）
        viewModel.startNew()
        viewModel.updateName("测试模板")
        viewModel.addColumn(
          TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号")
        )
        viewModel.addColumn(
          TemplateColumn(
            source = TemplateColumnSource.FIELD,
            fieldId = RecordFields.COMPANY,
            title = "企业名称",
          )
        )
        viewModel.addColumn(
          TemplateColumn(
            source = TemplateColumnSource.DEFAULT,
            title = "备注列",
            defaultValue = "无",
          )
        )
        awaitSave(viewModel)
        val testTemplate =
          viewModel.state.value.templates.firstOrNull { it.name == "测试模板" }
            ?: error("测试模板未保存")
        Log.i(TAG, "created template=${testTemplate.name} columns=${testTemplate.columns.size}")

        // 2. 5 条记录 → 测试模板导出
        repeat(5) { index ->
          repository.add(
            WorkRecord(
              date = LocalDate.of(2026, 11, 21 - index),
              company = "企业${'A' + index}",
              location = "现场",
              category = RecordCategory.REPORT,
              reason = RecordReason.PHOTO,
              feeCents = (index + 1) * 10000,
              note = "",
            )
          )
        }
        val records = repository.getAll()
        assertEquals(5, records.size)
        val exporter = RecordExporter(exports)
        val testFile = exporter.export(records, testTemplate)
        assertEquals("测试模板.xlsx", testFile.name)
        Log.i(TAG, "test export file=${testFile.name} bytes=${testFile.length()} rows=${records.size}")

        // 3. 编辑默认模板日期格式为 m月d日
        viewModel.startEdit(0)
        val draft = viewModel.state.value.draft ?: error("默认模板没有进入编辑")
        val dateIndex = draft.columns.indexOfFirst { it.fieldId == RecordFields.DATE }
        assertTrue(dateIndex >= 0)
        viewModel.updateColumn(dateIndex, draft.columns[dateIndex].copy(datePattern = "m月d日"))
        awaitSave(viewModel)
        val editedDefault = store.load().first()
        assertEquals("m月d日", editedDefault.columns.first { it.fieldId == RecordFields.DATE }.datePattern)
        val defaultFile = exporter.export(records, editedDefault)
        assertEquals("工作记录.xlsx", defaultFile.name)
        Log.i(TAG, "default export file=${defaultFile.name} bytes=${defaultFile.length()}")

        // 4. 删除测试模板
        val deleteIndex = viewModel.state.value.templates.indexOfFirst { it.name == "测试模板" }
        assertTrue(deleteIndex > 0)
        viewModel.delete(deleteIndex)
        withTimeout(10_000) {
          viewModel.state.first { current ->
            current.templates.none { it.name == "测试模板" } && current.message != null
          }
        }
        assertFalse(store.load().any { it.name == "测试模板" })
        Log.i(TAG, "deleted test template; store=${store.load().map { it.name }}")

        // 5. 模板列表持久化：关闭本地 DB，重新创建 store 读取
        repository.clear()
        db.close()
        val reopened = createExportTemplateStore(context).load()
        val reopenedDefault = reopened.first()
        assertEquals("工作记录", reopenedDefault.name)
        assertEquals("m月d日", reopenedDefault.columns.first { it.fieldId == RecordFields.DATE }.datePattern)
        assertFalse(reopened.any { it.name == "测试模板" })
        assertNotNull(reopened)
        Log.i(TAG, "reopened templates=${reopened.map { it.name }} datePattern=${reopenedDefault.columns.first { it.fieldId == RecordFields.DATE }.datePattern}")
      } finally {
        runCatching { store.save(originalTemplates) }
        runCatching { db.close() }
        if (!keepFiles) {
          listOf("测试模板.xlsx", "工作记录.xlsx").forEach { name ->
            runCatching { File(exports, name).delete() }
          }
          runCatching { exports.deleteRecursively() }
        }
      }
    }
  }

  private suspend fun awaitSave(viewModel: ExportTemplatesViewModel) {
    val done = CompletableDeferred<Unit>()
    viewModel.save(closeAfter = true) { done.complete(Unit) }
    withTimeout(10_000) { done.await() }
  }

  private companion object {
    const val TAG = "ExportTemplatesDeviceTest"
  }
}
