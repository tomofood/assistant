package com.example.assistant.data.records

import com.example.assistant.backup.RecordsBackupPayload
import com.example.assistant.backup.RecordsBackupRecord
import com.example.assistant.backup.RecordsBackupSettings
import com.example.assistant.records.RecordFields
import com.example.assistant.records.WorkRecord
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json

/** 替换导入前的本地快照；测试可注入假实现。 */
fun interface ImportSnapshotWriter {
  fun write(records: List<WorkRecord>)
}

/** 单测/未配置时使用。 */
val NoImportSnapshot: ImportSnapshotWriter = ImportSnapshotWriter { }

/**
 * 把替换前的全部记录写到 `filesDir/records.before-import.json`。
 *
 * 格式与 OSS 备份的 `records.json` 一致（同一个 payload），拿到文件即可人工核对或改回。
 * 先写 `.part` 再改名，避免写一半留下坏快照。
 */
class FileImportSnapshotWriter(
  private val directory: File,
  private val now: () -> Instant = { Instant.now() },
) : ImportSnapshotWriter {
  override fun write(records: List<WorkRecord>) {
    val file = File(directory, FILE_NAME)
    directory.mkdirs()
    val part = File(directory, "${FILE_NAME}.part")
    val payload =
      RecordsBackupPayload(
        updatedAt = DateTimeFormatter.ISO_INSTANT.format(now()),
        settings = RecordsBackupSettings(fields = RecordFields.BUILT_IN),
        records = records.map(::toBackupRecord),
      )
    part.writeText(JSON.encodeToString(RecordsBackupPayload.serializer(), payload), Charsets.UTF_8)
    if (file.exists() && !file.delete()) throw IllegalStateException("无法覆盖旧快照")
    if (!part.renameTo(file)) {
      part.copyTo(file, overwrite = true)
      part.delete()
    }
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

  companion object {
    const val FILE_NAME = "records.before-import.json"

    private val JSON = Json {
      ignoreUnknownKeys = true
      encodeDefaults = true
    }
  }
}
