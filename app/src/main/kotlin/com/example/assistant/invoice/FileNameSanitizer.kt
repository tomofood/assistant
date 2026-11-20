package com.example.assistant.invoice

/**
 * 文件名净化：
 * 剥目录成分 → 替换非法/控制字符 → 折叠空白 → 截 96 字符 → 避开保留名。
 */
object FileNameSanitizer {
  private const val MAX_LENGTH = 96
  private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F\\u007F]")
  private val WHITESPACE = Regex("\\s+")
  private val RESERVED =
    setOf(
      "CON", "PRN", "AUX", "NUL",
      "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
      "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

  fun sanitize(raw: String): String {
    var name = raw.replace('\\', '/').substringAfterLast('/')
    name = ILLEGAL.replace(name, "_")
    name = WHITESPACE.replace(name, " ").trim()
    name = name.trimEnd('.', ' ')
    if (name.isEmpty() || name == "." || name == "..") return "attachment"

    name = truncate(name)
    val stem = name.substringBefore('.').uppercase()
    if (stem in RESERVED) name = "_$name"
    return name
  }

  private fun truncate(name: String): String {
    if (name.length <= MAX_LENGTH) return name
    val dot = name.lastIndexOf('.')
    val extension =
      if (dot > 0 && name.length - dot <= 16) name.substring(dot) else ""
    val maxBase = MAX_LENGTH - extension.length
    return name.substring(0, maxBase).trimEnd() + extension
  }
}
