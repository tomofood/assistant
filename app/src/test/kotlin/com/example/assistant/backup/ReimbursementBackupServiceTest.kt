package com.example.assistant.backup

import com.example.assistant.data.reimbursement.ReimbursementDao
import com.example.assistant.data.reimbursement.ReimbursementEntity
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.RecordSettingsStore
import com.example.assistant.reimbursement.ReimbursementRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReimbursementBackupServiceTest {
  private class FakeDao(initial: List<ReimbursementEntity> = emptyList()) : ReimbursementDao() {
    val rows = LinkedHashMap<String, ReimbursementEntity>().apply { initial.forEach { put(it.key, it) } }

    override suspend fun countByKey(key: String): Int = if (key in rows) 1 else 0

    override suspend fun insert(record: ReimbursementEntity) {
      rows[record.key] = record
    }

    override suspend fun getAll(): List<ReimbursementEntity> = rows.values.toList()

    override suspend fun updateCategoryAndNote(key: String, category: String, note: String): Int {
      val existing = rows[key] ?: return 0
      rows[key] = existing.copy(category = category, note = note)
      return 1
    }

    override suspend fun deleteByKey(key: String) {
      rows.remove(key)
    }

    override suspend fun deleteByKeys(keys: List<String>): Int {
      var removed = 0
      keys.forEach { key -> if (rows.remove(key) != null) removed++ }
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
      prefix = "r",
      keyId = "id",
      secret = "secret",
    )

  private fun record(
    key: String,
    date: LocalDate? = LocalDate.of(2026, 7, 16),
    amountCents: Int? = 15300,
  ) = ReimbursementRecord(
    key = key,
    invoiceNumber = key.removePrefix("no:"),
    fileName = "发票-$key.pdf",
    date = date,
    project = "车票：南昌西-安庆",
    amountCents = amountCents,
    category = "交通运输",
    note = "",
  )

  private fun service(
    dao: FakeDao,
    memory: MemoryOss,
    store: FakeSettingsStore = FakeSettingsStore(settings),
    clock: () -> Instant = { Instant.parse("2026-11-21T05:00:00Z") },
  ): ReimbursementBackupService =
    ReimbursementBackupService(
      repository = ReimbursementRepository(dao),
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
  fun `备份写三份对象并记录清单`() = runBlocking {
    val dao = FakeDao((1..2).map { record("no:$it").let { r -> entity(r) } })
    val memory = MemoryOss()

    val outcome = service(dao, memory).backup()

    assertTrue(outcome is BackupOutcome.Success)
    val success = outcome as BackupOutcome.Success
    assertEquals(2, success.count)
    assertEquals(
      listOf(
        "r/reimbursements.json",
        "r/backups/reimbursements-20261121-050000.json",
        "r/reimbursements-manifest.json",
      ),
      success.keys,
    )
    assertEquals(3, memory.objects.size)

    val payload =
      json.decodeFromString(
        ReimbursementBackupPayload.serializer(),
        memory.objects.getValue("r/reimbursements.json"),
      )
    assertEquals(1, payload.version)
    assertEquals(2, payload.records.size)
    assertEquals("2026-11-21T05:00:00Z", payload.updatedAt)
    assertEquals("车票：南昌西-安庆", payload.records.first().project)

    val manifest =
      json.decodeFromString(
        ReimbursementManifest.serializer(),
        memory.objects.getValue("r/reimbursements-manifest.json"),
      )
    assertEquals(1, manifest.backups.size)
    assertEquals("backups/reimbursements-20261121-050000.json", manifest.backups.first().key.removePrefix("r/"))
    assertEquals(2, manifest.backups.first().records)
  }

  @Test
  fun `清单最多二十份并删除最旧快照`() = runBlocking {
    val dao = FakeDao(listOf(entity(record("no:1"))))
    val memory = MemoryOss()
    var now = Instant.parse("2026-11-21T05:00:00Z")

    repeat(21) {
      service(dao, memory, clock = { now }).backup()
      now = now.plusSeconds(1)
    }

    val manifest =
      json.decodeFromString(
        ReimbursementManifest.serializer(),
        memory.objects.getValue("r/reimbursements-manifest.json"),
      )
    assertEquals(20, manifest.backups.size)
    assertTrue(memory.deleted.contains("r/backups/reimbursements-20261121-050000.json"))
    assertFalse(memory.objects.containsKey("r/backups/reimbursements-20261121-050000.json"))
    assertTrue(memory.objects.containsKey("r/backups/reimbursements-20261121-050020.json"))
  }

  @Test
  fun `恢复替换本地全部行`() = runBlocking {
    val dao = FakeDao(listOf(entity(record("no:old1")), entity(record("no:old2")), entity(record("no:old3"))))
    val memory = MemoryOss()
    val payload =
      ReimbursementBackupPayload(
        updatedAt = "2026-11-20T00:00:00Z",
        records =
          listOf(
            ReimbursementBackupRecord(
              key = "no:new1",
              invoiceNumber = "26362000000974333356",
              fileName = "a.pdf",
              date = "2026-07-16",
              project = "车票：A-B",
              amountCents = 15300,
              category = "交通运输",
              note = "备注",
            ),
            ReimbursementBackupRecord(
              key = "no:new2",
              invoiceNumber = null,
              fileName = "b.pdf",
              date = null,
              project = null,
              amountCents = null,
              category = "其他",
              note = "",
            ),
          ),
      )
    memory.objects["r/reimbursements.json"] =
      json.encodeToString(ReimbursementBackupPayload.serializer(), payload)

    val outcome = service(dao, memory).restore()

    assertTrue(outcome is RestoreOutcome.Success)
    assertEquals(2, (outcome as RestoreOutcome.Success).count)
    assertEquals(setOf("no:new1", "no:new2"), dao.rows.keys)
    val restored = dao.rows.getValue("no:new1")
    assertEquals("26362000000974333356", restored.invoiceNumber)
    assertEquals("2026-07-16", restored.date)
    assertEquals(15300, restored.amountCents)
    assertEquals("备注", restored.note)
  }

  @Test
  fun `未配置时备份与恢复都返回 Unconfigured`() = runBlocking {
    val dao = FakeDao()
    val memory = MemoryOss()
    val backupService = service(dao, memory, store = FakeSettingsStore(null))

    assertEquals(BackupOutcome.Unconfigured, backupService.backup())
    assertEquals(RestoreOutcome.Unconfigured, backupService.restore())
  }

  private fun entity(record: ReimbursementRecord): ReimbursementEntity =
    ReimbursementEntity(
      key = record.key,
      invoiceNumber = record.invoiceNumber,
      fileName = record.fileName,
      date = record.date?.toString(),
      project = record.project,
      amountCents = record.amountCents,
      category = record.category,
      note = record.note,
    )
}
