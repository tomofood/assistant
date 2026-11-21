package com.example.assistant.backup

import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.settings.RecordSettings
import com.example.assistant.data.settings.RecordSettingsStore
import com.example.assistant.reimbursement.ReimbursementRecord
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ReimbursementBackupRecord(
  val key: String,
  val invoiceNumber: String? = null,
  val fileName: String,
  val date: String? = null,
  val project: String? = null,
  val amountCents: Int? = null,
  val category: String,
  val note: String = "",
)

@Serializable
data class ReimbursementBackupPayload(
  val version: Int = 1,
  val updatedAt: String,
  val records: List<ReimbursementBackupRecord>,
)

@Serializable
data class ReimbursementManifestEntry(
  val key: String,
  val stamp: String,
  val records: Int,
  val updatedAt: String,
)

@Serializable
data class ReimbursementManifest(
  val version: Int = 1,
  val backups: List<ReimbursementManifestEntry> = emptyList(),
)

sealed interface BackupOutcome {
  data object Unconfigured : BackupOutcome

  data class Success(
    val keys: List<String>,
    val count: Int,
    val manifest: ReimbursementManifest,
  ) : BackupOutcome

  data class Failed(val message: String) : BackupOutcome
}

sealed interface RestoreOutcome {
  data object Unconfigured : RestoreOutcome

  /** 云端没有 reimbursements.json。 */
  data object Empty : RestoreOutcome

  data class Success(val count: Int) : RestoreOutcome

  data class Failed(val message: String) : RestoreOutcome
}

/** ViewModel 只依赖这个接口，便于用内存实现跑单测。 */
interface ReimbursementBackup {
  suspend fun isConfigured(): Boolean

  suspend fun backup(): BackupOutcome

  suspend fun restore(): RestoreOutcome
}

/**
 * 报销台账的 OSS 备份/恢复（README §4.11，键名与工作记录严格隔离）。
 *
 * 一次备份写三份：
 * - `reimbursements.json`：最新状态，恢复只读它；
 * - `backups/reimbursements-<stamp>.json`：不可变快照；
 * - `reimbursements-manifest.json`：快照清单，最多 [MAX_BACKUPS] 份，多出的删最旧。
 *
 * 恢复 = 下载 `reimbursements.json` → 解析 → **替换本地全部报销行**（事务），没有回退。
 * 自定义种类列表不随行数据走（本轮遗留项，见 AGENTS）。
 */
class ReimbursementBackupService(
  private val repository: ReimbursementRepository,
  private val settingsStore: RecordSettingsStore,
  private val clientFactory: (RecordSettings) -> OssClient = { HttpOssClient(it) },
  private val clock: () -> Instant = { Instant.now() },
  private val zoneId: ZoneId = ZoneId.systemDefault(),
) : ReimbursementBackup {
  override suspend fun isConfigured(): Boolean =
    settingsStore.read()?.isComplete == true

  override suspend fun backup(): BackupOutcome {
    val settings = settingsStore.read()
    if (settings == null || !settings.isComplete) return BackupOutcome.Unconfigured

    return try {
      val client = clientFactory(settings)
      val records = repository.getAll()
      val now = clock()
      val stamp = LocalDateTime.ofInstant(now, zoneId).format(STAMP_FORMAT)
      val updatedAt = DateTimeFormatter.ISO_INSTANT.format(now)

      val latestKey = objectKey(settings, LATEST_NAME)
      val snapshotKey = objectKey(settings, "backups/reimbursements-$stamp.json")
      val manifestKey = objectKey(settings, MANIFEST_NAME)

      val payload =
        ReimbursementBackupPayload(
          updatedAt = updatedAt,
          records = records.map(::toBackupRecord),
        )
      val body = JSON.encodeToString(ReimbursementBackupPayload.serializer(), payload)
        .toByteArray(Charsets.UTF_8)

      client.put(snapshotKey, body, CONTENT_TYPE)
      client.put(latestKey, body, CONTENT_TYPE)

      val previous = readManifest(client, manifestKey)
      val entry =
        ReimbursementManifestEntry(
          key = snapshotKey,
          stamp = stamp,
          records = records.size,
          updatedAt = updatedAt,
        )
      val kept =
        (listOf(entry) + previous.backups.filterNot { it.key == snapshotKey })
          .take(MAX_BACKUPS)
      val dropped = previous.backups.filter { old -> kept.none { it.key == old.key } }
      val manifest = ReimbursementManifest(backups = kept)
      val manifestBody =
        JSON.encodeToString(ReimbursementManifest.serializer(), manifest).toByteArray(Charsets.UTF_8)
      client.put(manifestKey, manifestBody, CONTENT_TYPE)

      // 清理超限快照；失败不影响本次备份成功。
      dropped.forEach { old -> runCatching { client.delete(old.key) } }

      BackupOutcome.Success(
        keys = listOf(latestKey, snapshotKey, manifestKey),
        count = records.size,
        manifest = manifest,
      )
    } catch (error: Exception) {
      BackupOutcome.Failed(error.message ?: error.javaClass.simpleName)
    }
  }

  override suspend fun restore(): RestoreOutcome {
    val settings = settingsStore.read()
    if (settings == null || !settings.isComplete) return RestoreOutcome.Unconfigured

    return try {
      val client = clientFactory(settings)
      val latestKey = objectKey(settings, LATEST_NAME)
      val bytes = client.get(latestKey) ?: return RestoreOutcome.Empty
      val payload =
        JSON.decodeFromString(ReimbursementBackupPayload.serializer(), bytes.decodeToString())
      if (payload.version != 1) {
        return RestoreOutcome.Failed("不支持的备份版本：${payload.version}")
      }
      if (payload.records.any { it.key.isBlank() || it.fileName.isBlank() }) {
        return RestoreOutcome.Failed("备份包含无效记录（key/文件名为空）")
      }
      val records = payload.records.map(::toRecord)
      val count = repository.replaceAll(records)
      RestoreOutcome.Success(count)
    } catch (error: Exception) {
      RestoreOutcome.Failed(error.message ?: error.javaClass.simpleName)
    }
  }

  private fun readManifest(client: OssClient, key: String): ReimbursementManifest =
    client.get(key)?.let { bytes ->
      runCatching {
          JSON.decodeFromString(ReimbursementManifest.serializer(), bytes.decodeToString())
        }
        .getOrNull()
    } ?: ReimbursementManifest()

  private fun objectKey(settings: RecordSettings, name: String): String {
    val prefix = settings.prefix.trim().trim('/')
    return if (prefix.isEmpty()) name else "$prefix/$name"
  }

  private fun toBackupRecord(record: ReimbursementRecord): ReimbursementBackupRecord =
    ReimbursementBackupRecord(
      key = record.key,
      invoiceNumber = record.invoiceNumber,
      fileName = record.fileName,
      date = record.date?.toString(),
      project = record.project,
      amountCents = record.amountCents,
      category = record.category,
      note = record.note,
    )

  private fun toRecord(record: ReimbursementBackupRecord): ReimbursementRecord =
    ReimbursementRecord(
      key = record.key,
      invoiceNumber = record.invoiceNumber,
      fileName = record.fileName,
      date = record.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
      project = record.project,
      amountCents = record.amountCents,
      category = record.category,
      note = record.note,
    )

  companion object {
    const val LATEST_NAME = "reimbursements.json"
    const val MANIFEST_NAME = "reimbursements-manifest.json"
    const val MAX_BACKUPS = 20
    private const val CONTENT_TYPE = "application/json; charset=utf-8"
    private val STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private val JSON = Json {
      ignoreUnknownKeys = true
      encodeDefaults = true
    }
  }
}
