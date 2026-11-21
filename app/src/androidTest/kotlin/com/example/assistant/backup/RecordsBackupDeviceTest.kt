package com.example.assistant.backup

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.records.WorkRecordEntity
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.records.WorkbenchDatabase
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.RecordSettingsStore
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordReason
import com.example.assistant.records.WorkRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 手动真机复验：真实 Room + 内存 OSS，验证三对象键、settings/records JSON 与恢复一致性。
 *
 * adb shell am instrument -w \
 *   -e class com.example.assistant.backup.RecordsBackupDeviceTest \
 *   -e assistant.records.backup true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class RecordsBackupDeviceTest {
  private class FakeSettingsStore(var settings: RecordSettings?) : RecordSettingsStore {
    override suspend fun read(): RecordSettings? = settings

    override suspend fun save(settings: RecordSettings) {
      this.settings = settings
    }

    override suspend fun clear() {
      settings = null
    }
  }

  private class MemoryOss : OssClient {
    val objects = LinkedHashMap<String, String>()

    override fun put(key: String, body: ByteArray, contentType: String): Int {
      objects[key] = body.decodeToString()
      return 200
    }

    override fun get(key: String): ByteArray? = objects[key]?.toByteArray()

    override fun delete(key: String): Int {
      objects.remove(key)
      return 204
    }
  }

  @Test
  fun backupAndRestore() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.records.backup true",
      args.getString("assistant.records.backup") == "true",
    )

    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = WorkbenchDatabase.create(context)
    val repository = WorkRecordRepository(db.workRecordDao())
    repository.clear()

    val inputs =
      listOf(
        WorkRecord(
          date = LocalDate.of(2026, 11, 21),
          company = "甲公司",
          location = "现场",
          category = RecordCategory.REPORT,
          reason = RecordReason.PHOTO,
          feeCents = 120000,
          note = "备注 A",
          extras = mapOf("cf" to "自定义值"),
        ),
        WorkRecord(
          date = LocalDate.of(2026, 10, 31),
          company = "乙公司",
          location = "厂区",
          category = RecordCategory.BOOK,
          reason = "送审",
          feeCents = 5000,
          note = "",
        ),
        WorkRecord(
          date = null,
          company = "丙公司",
          location = "",
          category = RecordCategory.REPORT,
          reason = "评审会",
          feeCents = 0,
          note = "无日期",
        ),
      )
    inputs.forEach { repository.add(it) }
    val before = repository.getAll()

    val settings =
      RecordSettings(
        endpoint = "https://oss.example.com",
        bucket = "demo",
        prefix = "workload",
        keyId = "id",
        secret = "secret",
      )
    val memory = MemoryOss()
    memory.objects["workload/reimbursements.json"] = "报销哨兵"
    val service =
      RecordsBackupService(
        repository = repository,
        settingsStore = FakeSettingsStore(settings),
        clientFactory = { memory },
        clock = { Instant.parse("2026-11-21T05:00:00Z") },
        zoneId = ZoneOffset.UTC,
      )

    val backup = service.backup()
    assertTrue(backup is RecordsBackupOutcome.Success)
    val success = backup as RecordsBackupOutcome.Success
    Log.i(TAG, "backup keys=${success.keys} count=${success.count}")
    assertEquals(
      listOf(
        "workload/records.json",
        "workload/backups/records-20261121-050000.json",
        "workload/records-manifest.json",
      ),
      success.keys,
    )
    val reimbursementKeys = memory.objects.keys.filter { "reimbursements" in it }
    assertEquals(listOf("workload/reimbursements.json"), reimbursementKeys)
    assertEquals("报销哨兵", memory.objects.getValue("workload/reimbursements.json"))

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val payload =
      json.decodeFromString(
        RecordsBackupPayload.serializer(),
        memory.objects.getValue("workload/records.json"),
      )
    assertEquals(7, payload.settings.fields.size)
    assertEquals(before.size, payload.records.size)
    Log.i(TAG, "payload settings=${payload.settings.fields.map { it.id }} records=${payload.records.size}")

    repository.clear()
    assertEquals(0, repository.count())
    val restore = service.restore()
    assertTrue(restore is RecordsRestoreOutcome.Success)
    Log.i(TAG, "restore count=${(restore as RecordsRestoreOutcome.Success).count}")
    val after = repository.getAll().associateBy { it.id }
    assertEquals(before.size, after.size)
    before.forEach { original ->
      val restored = after.getValue(original.id)
      assertEquals(original.date, restored.date)
      assertEquals(original.company, restored.company)
      assertEquals(original.location, restored.location)
      assertEquals(original.category, restored.category)
      assertEquals(original.reason, restored.reason)
      assertEquals(original.feeCents, restored.feeCents)
      assertEquals(original.note, restored.note)
      assertEquals(original.extras, restored.extras)
      Log.i(
        TAG,
        "restored id=${original.id} company=${original.company} feeCents=${original.feeCents} extras=${original.extras}",
      )
    }

    repository.clear()
    db.close()
  }

  @Test
  fun replaceAllRollsBackOnInsertFailure() {
    runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.records.backup true",
      args.getString("assistant.records.backup") == "true",
    )

    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, WorkbenchDatabase::class.java).build()
    val dao = db.workRecordDao()
    try {
      dao.insert(
        WorkRecordEntity(
          id = 1L,
          date = "2026-11-21",
          company = "原记录",
          location = "",
          category = "报告表",
          reason = "拍照",
          feeCents = 100,
          note = "",
          extras = "{}",
        )
      )
      val before = dao.getAll()
      val duplicate = before + before.map { it.copy(company = "重复") }

      var failed = false
      runCatching { dao.replaceAll(duplicate) }.onFailure { failed = true }

      assertTrue("重复 id 必须让事务失败", failed)
      assertEquals(before, dao.getAll())
      Log.i(TAG, "replaceAll rollback preserved rows=${dao.count()}")
    } finally {
      db.close()
    }
    }
  }

  private companion object {
    const val TAG = "RecordsBackupDeviceTest"
  }
}
