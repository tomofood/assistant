package com.example.assistant.backup

import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.RecordSettingsStore
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordFieldDefinition
import com.example.assistant.records.RecordFields
import com.example.assistant.records.RecordReason
import com.example.assistant.records.WorkRecord
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class RecordsBackupSettings(
  val version: Int = 1,
  val fields: List<RecordFieldDefinition> = emptyList(),
)

@Serializable
data class RecordsBackupRecord(
  val id: Long,
  val date: String? = null,
  val company: String = "",
  val location: String = "",
  val category: String = RecordCategory.REPORT,
  val reason: String = RecordReason.PHOTO,
  val feeCents: Int = 0,
  val note: String = "",
  val extras: Map<String, String> = emptyMap(),
)

@Serializable
data class RecordsBackupPayload(
  val version: Int = 1,
  val updatedAt: String,
  val settings: RecordsBackupSettings = RecordsBackupSettings(),
  val records: List<RecordsBackupRecord> = emptyList(),
)

@Serializable
data class RecordsManifestEntry(
  val key: String,
  val stamp: String,
  val records: Int,
  val updatedAt: String,
)

@Serializable
data class RecordsManifest(
  val version: Int = 1,
  val backups: List<RecordsManifestEntry> = emptyList(),
)

sealed interface RecordsBackupOutcome {
  data object Unconfigured : RecordsBackupOutcome

  data class Success(
    val keys: List<String>,
    val count: Int,
    val manifest: RecordsManifest,
  ) : RecordsBackupOutcome

  data class Failed(val message: String) : RecordsBackupOutcome
}

sealed interface RecordsRestoreOutcome {
  data object Unconfigured : RecordsRestoreOutcome

  /** 云端没有 records.json。 */
  data object Empty : RecordsRestoreOutcome

  data class Success(val count: Int) : RecordsRestoreOutcome

  data class Failed(val message: String) : RecordsRestoreOutcome
}

/** ViewModel 只依赖这个接口，便于用内存实现跑单测。 */
interface RecordsBackup {
  suspend fun isConfigured(): Boolean

  suspend fun backup(): RecordsBackupOutcome

  suspend fun restore(): RecordsRestoreOutcome
}

/** 未配置/测试用空实现；正式入口不使用它。 */
object UnconfiguredRecordsBackup : RecordsBackup {
  override suspend fun isConfigured(): Boolean = false

  override suspend fun backup(): RecordsBackupOutcome = RecordsBackupOutcome.Unconfigured

  override suspend fun restore(): RecordsRestoreOutcome = RecordsRestoreOutcome.Unconfigured
}

/**
 * 工作记录的 OSS 备份/恢复，键名与报销严格隔离。
 *
 * 一次备份写三份：
 * - `records.json`：最新状态，恢复只读它；
 * - `backups/records-<stamp>.json`：不可变快照；
 * - `records-manifest.json`：快照清单，最多 [MAX_BACKUPS] 份，多出的删最旧。
 *
 * 恢复 = 下载 `records.json` → 校验 → 事务替换本地全部工作记录，没有回退。
 */
class RecordsBackupService(
  private val repository: WorkRecordRepository,
  private val settingsStore: RecordSettingsStore,
  private val clientFactory: (RecordSettings) -> OssClient = { HttpOssClient(it) },
  private val clock: () -> Instant = { Instant.now() },
  private val zoneId: ZoneId = ZoneId.systemDefault(),
  private val fields: List<RecordFieldDefinition> = RecordFields.BUILT_IN,
) : RecordsBackup {
  override suspend fun isConfigured(): Boolean =
    settingsStore.read()?.isComplete == true

  override suspend fun backup(): RecordsBackupOutcome {
    val settings = settingsStore.read()
    if (settings == null || !settings.isComplete) return RecordsBackupOutcome.Unconfigured

    return try {
      val client = clientFactory(settings)
      val records = repository.getAll()
      val now = clock()
      val stamp = LocalDateTime.ofInstant(now, zoneId).format(STAMP_FORMAT)
      val updatedAt = DateTimeFormatter.ISO_INSTANT.format(now)

      val latestKey = objectKey(settings, LATEST_NAME)
      val snapshotKey = objectKey(settings, "backups/records-$stamp.json")
      val manifestKey = objectKey(settings, MANIFEST_NAME)

      val payload =
        RecordsBackupPayload(
          updatedAt = updatedAt,
          settings = RecordsBackupSettings(version = 1, fields = fields),
          records = records.map(::toBackupRecord),
        )
      val body =
        JSON.encodeToString(RecordsBackupPayload.serializer(), payload)
          .toByteArray(Charsets.UTF_8)

      client.put(snapshotKey, body, CONTENT_TYPE)
      client.put(latestKey, body, CONTENT_TYPE)

      val previous = readManifest(client, manifestKey)
      val entry =
        RecordsManifestEntry(
          key = snapshotKey,
          stamp = stamp,
          records = records.size,
          updatedAt = updatedAt,
        )
      val kept =
        (listOf(entry) + previous.backups.filterNot { it.key == snapshotKey })
          .take(MAX_BACKUPS)
      val dropped = previous.backups.filter { old -> kept.none { it.key == old.key } }
      val manifest = RecordsManifest(backups = kept)
      val manifestBody =
        JSON.encodeToString(RecordsManifest.serializer(), manifest).toByteArray(Charsets.UTF_8)
      client.put(manifestKey, manifestBody, CONTENT_TYPE)

      // 清理超限快照；失败不影响本次备份成功。
      dropped.forEach { old -> runCatching { client.delete(old.key) } }

      RecordsBackupOutcome.Success(
        keys = listOf(latestKey, snapshotKey, manifestKey),
        count = records.size,
        manifest = manifest,
      )
    } catch (error: Exception) {
      RecordsBackupOutcome.Failed(error.message ?: error.javaClass.simpleName)
    }
  }

  override suspend fun restore(): RecordsRestoreOutcome {
    val settings = settingsStore.read()
    if (settings == null || !settings.isComplete) return RecordsRestoreOutcome.Unconfigured

    return try {
      val client = clientFactory(settings)
      val latestKey = objectKey(settings, LATEST_NAME)
      val bytes = client.get(latestKey) ?: return RecordsRestoreOutcome.Empty
      val payload =
        JSON.decodeFromString(RecordsBackupPayload.serializer(), bytes.decodeToString())
      if (payload.version != 1) {
        return RecordsRestoreOutcome.Failed("不支持的备份版本：${payload.version}")
      }
      if (payload.settings.version != 1) {
        return RecordsRestoreOutcome.Failed("不支持的字段定义版本：${payload.settings.version}")
      }
      if (payload.settings.fields.isEmpty()) {
        return RecordsRestoreOutcome.Failed("备份缺少字段定义")
      }
      val validationError = validate(payload.records)
      if (validationError != null) return RecordsRestoreOutcome.Failed(validationError)

      val records = payload.records.map(::toRecord)
      val count = repository.replaceAll(records)
      RecordsRestoreOutcome.Success(count)
    } catch (error: Exception) {
      RecordsRestoreOutcome.Failed(error.message ?: error.javaClass.simpleName)
    }
  }

  private fun validate(records: List<RecordsBackupRecord>): String? {
    val ids = records.map { it.id }
    if (ids.any { it <= 0L }) return "备份包含无效记录 id（必须大于 0）"
    if (ids.toSet().size != ids.size) return "备份包含重复的记录 id"
    records.forEach { record ->
      if (record.date != null && runCatching { LocalDate.parse(record.date) }.isFailure) {
        return "备份包含无效日期：${record.date}"
      }
    }
    return null
  }

  private fun readManifest(client: OssClient, key: String): RecordsManifest =
    client.get(key)?.let { bytes ->
      runCatching {
          JSON.decodeFromString(RecordsManifest.serializer(), bytes.decodeToString())
        }
        .getOrNull()
    } ?: RecordsManifest()

  private fun objectKey(settings: RecordSettings, name: String): String {
    val prefix = settings.prefix.trim().trim('/')
    return if (prefix.isEmpty()) name else "$prefix/$name"
  }

  private fun toBackupRecord(record: WorkRecord): RecordsBackupRecord =
    RecordsBackupRecord(
      id = record.id,
      date = record.date?.toString(),
      company = record.company,
      location = record.location,
      category = record.category,
      reason = record.reason,
      feeCents = record.feeCents,
      note = record.note,
      extras = record.extras,
    )

  private fun toRecord(record: RecordsBackupRecord): WorkRecord =
    WorkRecord(
      id = record.id,
      date = record.date?.let(LocalDate::parse),
      company = record.company,
      location = record.location,
      category = RecordCategory.normalize(record.category),
      reason = record.reason.ifBlank { RecordReason.PHOTO },
      feeCents = record.feeCents,
      note = record.note,
      extras = record.extras,
    )

  companion object {
    const val LATEST_NAME = "records.json"
    const val MANIFEST_NAME = "records-manifest.json"
    const val MAX_BACKUPS = 20
    private const val CONTENT_TYPE = "application/json; charset=utf-8"
    private val STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private val JSON = Json {
      ignoreUnknownKeys = true
      encodeDefaults = true
    }
  }
}
