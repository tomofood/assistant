package com.example.assistant.camera

import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 一张已保存的现场拍照成品。 */
data class CameraPhoto(
  val file: File,
  val takenAt: LocalDateTime,
  val sizeBytes: Long,
) {
  val id: String
    get() = file.name
}

/** 删除结果；文件已不存在视为已删除，真正删不掉（权限/占用）才计失败。 */
data class CameraPhotoDeleteResult(
  val deleted: Int,
  val failed: Int,
)

/**
 * 拍照成品的文件索引。
 *
 * 成品直接落在 `files/photos/`，文件系统就是唯一数据源：
 * - 只认 jpg/jpeg，排除临时 `capture-*.jpg` 与 0 字节文件；
 * - 时间优先从 `现场拍照-yyyyMMdd-HHmmss.jpg` 解析，失败回退最后修改时间；
 * - 按时间倒序。不读写数据库，不搬动文件。
 */
object CameraPhotoStore {
  const val PREFIX = "现场拍照-"
  private const val TEMP_PREFIX = "capture-"
  private val NAME_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
  private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg")

  fun list(photosDir: File): List<CameraPhoto> =
    photosDir
      .listFiles()
      .orEmpty()
      .asSequence()
      .filter { file -> file.isFile && file.length() > 0 }
      .filter { file -> file.extension.lowercase() in IMAGE_EXTENSIONS }
      .filterNot { file -> file.name.startsWith(TEMP_PREFIX, ignoreCase = true) }
      .map { file -> CameraPhoto(file = file, takenAt = timeOf(file), sizeBytes = file.length()) }
      .sortedWith(compareByDescending<CameraPhoto> { it.takenAt }.thenByDescending { it.file.name })
      .toList()

  fun delete(photos: List<CameraPhoto>): CameraPhotoDeleteResult {
    var deleted = 0
    var failed = 0
    photos.forEach { photo ->
      if (!photo.file.exists() || photo.file.delete()) deleted++ else failed++
    }
    return CameraPhotoDeleteResult(deleted = deleted, failed = failed)
  }

  /** 文件名解析失败时回退最后修改时间，保证历史文件也能显示。 */
  fun timeOf(file: File): LocalDateTime {
    val raw = file.name.removePrefix(PREFIX).substringBeforeLast('.')
    return runCatching { LocalDateTime.parse(raw, NAME_TIME) }
      .getOrElse {
        LocalDateTime.ofInstant(
          Instant.ofEpochMilli(file.lastModified()),
          ZoneId.systemDefault(),
        )
      }
  }
}
