package com.example.assistant.backup

import com.example.assistant.data.records.WorkRecordDao
import com.example.assistant.data.records.WorkRecordEntity
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.records.toEntity
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.RecordSettingsStore
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordFields
import com.example.assistant.records.RecordReason
import com.example.assistant.records.WorkRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordsBackupServiceTest {
  private class FakeDao(initial: List<WorkRecordEntity> = emptyList()) : WorkRecordDao {
    val rows = LinkedHashMap<Long, WorkRecordEntity>().apply { initial.forEach { put(it.id, it) } }

    override suspend fun getAll(): List<WorkRecordEntity> =
      rows.values.sortedWith(compareByDescending<WorkRecordEntity> { it.date ?: "" }.thenByDescending { it.id })

    override suspend fun getById(id: Long): WorkRecordEntity? = rows[id]

    override suspend fun count(): Int = rows.size

    override suspend fun insert(record: WorkRecordEntity): Long {
      val id = if (record.id > 0) record.id else (rows.keys.maxOrNull() ?: 0L) + 1
      rows[id] = record.copy(id = id)
      return id
    }

    override suspend fun insertAll(records: List<WorkRecordEntity>) {
      records.forEach { record ->
        require(record.id > 0) { "id 必须大于 0" }
        require(record.id !in rows) { "id 重复：${record.id}" }
        rows[record.id] = record
      }
    }

    override suspend fun replaceAll(records: List<WorkRecordEntity>) {
      val snapshot = rows.toMap()
      try {
        clear()
        insertAll(records)
      } catch (error: Exception) {
        rows.clear()
        rows.putAll(snapshot)
        throw error
      }
    }

    override suspend fun update(record: WorkRecordEntity): Int {
      if (record.id !in rows) return 0
      rows[record.id] = record
      return 1
    }

    override suspend fun deleteById(id: Long): Int = if (rows.remove(id) != null) 1 else 0

    override suspend fun deleteByIds(ids: List<Long>): Int {
      var removed = 0
      ids.forEach { if (rows.remove(it) != null) removed++ }
      return removed
    }

    override suspend fun clear() {
      rows.clear()
    }
  }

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
    val deleted = mutableListOf<String>()

    override fun put(key: String, body: ByteArray, contentType: String): Int {
      objects[key] = body.decodeToString()
      return 200
    }

    override fun get(key: String): ByteArray? = objects[key]?.toByteArray()

    override fun delete(key: String): Int {
      deleted += key
      objects.remove(key)
      return 204
    }
  }

  private val settings =
    RecordSettings(
      endpoint = "https://oss.example.com",
      bucket = "demo",
      prefix = "workload",
      keyId = "id",
      secret = "secret",
    )

  private fun record(
    id: Long,
    date: LocalDate? = LocalDate.of(2026, 11, 21),
    feeCents: Int = 120000,
    extras: Map<String, String> = mapOf("cf" to "值"),
  ) = WorkRecord(
    id = id,
    date = date,
    company = "甲公司",
    location = "现场",
    category = RecordCategory.REPORT,
    reason = RecordReason.PHOTO,
    feeCents = feeCents,
    note = "备注",
    extras = extras,
  )

  private fun service(
    dao: FakeDao,
    memory: MemoryOss,
    store: FakeSettingsStore = FakeSettingsStore(settings),
    clock: () -> Instant = { Instant.parse("2026-11-21T05:00:00Z") },
  ): RecordsBackupService =
    RecordsBackupService(
      repository = WorkRecordRepository(dao),
      settingsStore = store,
      clientFactory = { memory },
      clock = clock,
      zoneId = ZoneOffset.UTC,
    )

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  @Test
  fun `备份写 records 三对象且包含 settings 和 records`() = runBlocking {
    val dao = FakeDao(listOf(record(1).toEntity(), record(2, feeCents = 5000).toEntity()))
    val memory = MemoryOss()
    memory.objects["workload/reimbursements.json"] = "报销哨兵"

    val outcome = service(dao, memory).backup()

    assertTrue(outcome is RecordsBackupOutcome.Success)
    val success = outcome as RecordsBackupOutcome.Success
    assertEquals(2, success.count)
    assertEquals(
      listOf(
        "workload/records.json",
        "workload/backups/records-20261121-050000.json",
        "workload/records-manifest.json",
      ),
      success.keys,
    )
    assertEquals(3, success.keys.size)
    val reimbursementKeys = memory.objects.keys.filter { "reimbursements" in it }
    assertEquals(listOf("workload/reimbursements.json"), reimbursementKeys)
    assertEquals("报销哨兵", memory.objects.getValue("workload/reimbursements.json"))

    val payload =
      json.decodeFromString(
        RecordsBackupPayload.serializer(),
        memory.objects.getValue("workload/records.json"),
      )
    assertEquals(1, payload.version)
    assertEquals(7, payload.settings.fields.size)
    assertEquals(RecordFields.BUILT_IN.map { it.id }, payload.settings.fields.map { it.id })
    assertEquals(2, payload.records.size)
    val first = payload.records.associateBy { it.id }.getValue(1L)
    assertEquals(120000, first.feeCents)
    assertEquals("值", first.extras["cf"])
    assertEquals("2026-11-21T05:00:00Z", payload.updatedAt)

    val manifest =
      json.decodeFromString(
        RecordsManifest.serializer(),
        memory.objects.getValue("workload/records-manifest.json"),
      )
    assertEquals(1, manifest.backups.size)
    assertEquals("workload/backups/records-20261121-050000.json", manifest.backups.first().key)
    assertEquals(2, manifest.backups.first().records)
  }

  @Test
  fun `清单最多二十份并删除最旧快照`() = runBlocking {
    val dao = FakeDao(listOf(record(1).toEntity()))
    val memory = MemoryOss()
    var now = Instant.parse("2026-11-21T05:00:00Z")

    repeat(21) {
      service(dao, memory, clock = { now }).backup()
      now = now.plusSeconds(1)
    }

    val manifest =
      json.decodeFromString(
        RecordsManifest.serializer(),
        memory.objects.getValue("workload/records-manifest.json"),
      )
    assertEquals(20, manifest.backups.size)
    assertTrue(memory.deleted.contains("workload/backups/records-20261121-050000.json"))
    assertFalse(memory.objects.containsKey("workload/backups/records-20261121-050000.json"))
    assertTrue(memory.objects.containsKey("workload/backups/records-20261121-050020.json"))
  }

  @Test
  fun `恢复替换本地全部行并保留 id 与 extras`() = runBlocking {
    val dao =
      FakeDao(
        listOf(
          record(1).toEntity(),
          record(2).toEntity(),
          record(3).toEntity(),
        )
      )
    val memory = MemoryOss()
    val payload =
      RecordsBackupPayload(
        updatedAt = "2026-11-20T00:00:00Z",
        settings =
          RecordsBackupSettings(
            fields = RecordFields.BUILT_IN,
          ),
        records =
          listOf(
            RecordsBackupRecord(
              id = 10,
              date = "2026-07-16",
              company = "新公司",
              location = "新地点",
              category = "报告书",
              reason = "复核",
              feeCents = 120050,
              note = "恢复备注",
              extras = mapOf("cf" to "恢复值"),
            ),
            RecordsBackupRecord(
              id = 11,
              date = null,
              company = "乙",
              category = "报告表",
              reason = "拍照",
              feeCents = 0,
            ),
          ),
      )
    memory.objects["workload/records.json"] =
      json.encodeToString(RecordsBackupPayload.serializer(), payload)

    val outcome = service(dao, memory).restore()

    assertTrue(outcome is RecordsRestoreOutcome.Success)
    assertEquals(2, (outcome as RecordsRestoreOutcome.Success).count)
    assertEquals(setOf(10L, 11L), dao.rows.keys)
    val restored = dao.rows.getValue(10L)
    assertEquals("2026-07-16", restored.date)
    assertEquals("新公司", restored.company)
    assertEquals(120050, restored.feeCents)
    assertEquals("恢复备注", restored.note)
    assertTrue(restored.extras.contains("恢复值"))
  }

  @Test
  fun `重复 id 或无效版本整体失败且不改本地`() = runBlocking {
    val dao = FakeDao(listOf(record(1).toEntity()))
    val memory = MemoryOss()
    val duplicateIdPayload =
      RecordsBackupPayload(
        updatedAt = "2026-11-20T00:00:00Z",
        settings = RecordsBackupSettings(fields = RecordFields.BUILT_IN),
        records =
          listOf(
            RecordsBackupRecord(id = 1, date = "2026-07-16"),
            RecordsBackupRecord(id = 1, date = "2026-07-17"),
          ),
      )
    memory.objects["workload/records.json"] =
      json.encodeToString(RecordsBackupPayload.serializer(), duplicateIdPayload)

    val duplicateOutcome = service(dao, memory).restore()
    assertTrue(duplicateOutcome is RecordsRestoreOutcome.Failed)
    assertEquals(setOf(1L), dao.rows.keys)

    memory.objects["workload/records.json"] =
      json.encodeToString(
        RecordsBackupPayload.serializer(),
        duplicateIdPayload.copy(version = 2),
      )
    val versionOutcome = service(dao, memory).restore()
    assertTrue(versionOutcome is RecordsRestoreOutcome.Failed)
    assertEquals(setOf(1L), dao.rows.keys)
  }

  @Test
  fun `未配置时备份与恢复都返回 Unconfigured`() = runBlocking {
    val dao = FakeDao()
    val memory = MemoryOss()
    val service = service(dao, memory, store = FakeSettingsStore(null))

    assertEquals(RecordsBackupOutcome.Unconfigured, service.backup())
    assertEquals(RecordsRestoreOutcome.Unconfigured, service.restore())
  }

  @Test
  fun `云端没有 records json 时恢复返回 Empty`() = runBlocking {
    val dao = FakeDao(listOf(record(1).toEntity()))
    val memory = MemoryOss()

    val outcome = service(dao, memory).restore()

    assertEquals(RecordsRestoreOutcome.Empty, outcome)
    assertEquals(setOf(1L), dao.rows.keys)
  }
}
