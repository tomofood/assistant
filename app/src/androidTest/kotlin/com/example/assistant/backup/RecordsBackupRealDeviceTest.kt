package com.example.assistant.backup

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.records.WorkbenchDatabase
import com.example.assistant.data.settings.createRecordSettingsStore
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordReason
import com.example.assistant.records.WorkRecord
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 可选真实 OSS 复验；未配置 record_settings 时自动跳过。
 *
 * adb shell am instrument -w \
 *   -e class com.example.assistant.backup.RecordsBackupRealDeviceTest \
 *   -e assistant.records.backup.real true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class RecordsBackupRealDeviceTest {
  @Test
  fun realBackupAndRestore() {
    runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.records.backup.real true",
      args.getString("assistant.records.backup.real") == "true",
    )

    val context = ApplicationProvider.getApplicationContext<Context>()
    val settingsStore = createRecordSettingsStore(context)
    val settings = settingsStore.read()
    assumeTrue("OSS 未配置，跳过真实备份", settings?.isComplete == true)

    val db = Room.inMemoryDatabaseBuilder(context, WorkbenchDatabase::class.java).build()
    val repository = WorkRecordRepository(db.workRecordDao())
    try {
      repository.add(
        WorkRecord(
          date = LocalDate.of(2026, 11, 21),
          company = "真实 OSS 甲",
          location = "现场",
          category = RecordCategory.REPORT,
          reason = RecordReason.PHOTO,
          feeCents = 120000,
          note = "真实备份",
          extras = mapOf("cf" to "真实值"),
        )
      )
      repository.add(
        WorkRecord(
          date = LocalDate.of(2026, 10, 31),
          company = "真实 OSS 乙",
          category = RecordCategory.BOOK,
          reason = "送审",
          feeCents = 5000,
        )
      )
      val before = repository.getAll()

      val service = RecordsBackupService(repository = repository, settingsStore = settingsStore)
      val backup = service.backup()
      assertTrue(backup is RecordsBackupOutcome.Success)
      val success = backup as RecordsBackupOutcome.Success
      Log.i(TAG, "real backup keys=${success.keys} count=${success.count} prefix=${settings?.prefix}")

      repository.clear()
      val restore = service.restore()
      assertTrue(restore is RecordsRestoreOutcome.Success)
      Log.i(TAG, "real restore count=${(restore as RecordsRestoreOutcome.Success).count}")
      assertEquals(before.size, repository.count())
      val after = repository.getAll().associateBy { it.id }
      before.forEach { original ->
        val restored = after.getValue(original.id)
        assertEquals(original.company, restored.company)
        assertEquals(original.feeCents, restored.feeCents)
        assertEquals(original.extras, restored.extras)
      }
      Log.i(TAG, "real restore content verified keys=${after.keys}")
    } finally {
      repository.clear()
      db.close()
    }
    }
  }

  private companion object {
    const val TAG = "RecordsBackupRealDeviceTest"
  }
}
