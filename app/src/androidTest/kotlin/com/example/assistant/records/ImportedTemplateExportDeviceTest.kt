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
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 复验 SAF 导入后保存的「测试模板」，再用它导出 5 条。
 *
 * adb shell am instrument -w \
 *   -e class com.example.assistant.records.ImportedTemplateExportDeviceTest \
 *   -e assistant.templates.import true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class ImportedTemplateExportDeviceTest {
  @Test
  fun exportWithImportedTemplate() {
    runBlocking {
      val args = InstrumentationRegistry.getArguments()
      assumeTrue(
        "需要 -e assistant.templates.import true",
        args.getString("assistant.templates.import") == "true",
      )
      val context = ApplicationProvider.getApplicationContext<Context>()
      val templates = createExportTemplateStore(context).load()
      val imported =
        templates.firstOrNull { it.name == "测试模板" }
          ?: error("DataStore 里没有 SAF 导入保存的测试模板")
      assertEquals(
        listOf(TemplateColumnSource.AUTO_NUMBER, TemplateColumnSource.FIELD, TemplateColumnSource.DEFAULT),
        imported.columns.map { it.source },
      )
      assertEquals(listOf("序号", "企业名称", "备注列"), imported.columns.map { it.title })
      assertEquals(RecordFields.COMPANY, imported.columns[1].fieldId)
      assertEquals(null, imported.columns[2].defaultValue)
      Log.i(TAG, "imported template sources=${imported.columns.map { it.source }}")

      val db = Room.inMemoryDatabaseBuilder(context, WorkbenchDatabase::class.java).build()
      val repository = WorkRecordRepository(db.workRecordDao())
      val exports = File(context.filesDir, "exports-import-verify")
      try {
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
        val file = RecordExporter(exports).export(repository.getAll(), imported)
        assertEquals("测试模板.xlsx", file.name)
        assertTrue(file.length() > 0)
        Log.i(TAG, "imported export file=${file.name} bytes=${file.length()}")
      } finally {
        repository.clear()
        db.close()
      }
    }
  }

  private companion object {
    const val TAG = "ImportedTemplateExportDeviceTest"
  }
}
