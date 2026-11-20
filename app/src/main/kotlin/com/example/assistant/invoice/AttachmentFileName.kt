package com.example.assistant.invoice

import jakarta.mail.internet.MimeUtility

/**
 * 附件名解码。
 *
 * QQ 邮箱等发件方会把中文附件名写成 RFC 2047 编码字（`=?UTF-8?Q?...?=` /
 * `=?UTF-8?b?...?=`），并且按 76 字符折行。`Part.getFileName()` 返回的是**未解码
 * 的原始串**，直接取扩展名会得到 `pdf?=` 或空串，导致整封邮件的附件被静默丢弃。
 *
 * 处理顺序：折行归一（CRLF + 缩进 → 单个空格）→ [MimeUtility.decodeText] 解码 →
 * trim。折行先归一为空格而不是直接删掉，是因为 `decodeText` 依赖空白切分编码字；
 * 相邻编码字之间的空白会被它丢弃，合法的名字内空格会保留。
 */
object AttachmentFileName {
  private val FOLD = Regex("\\r?\\n[ \\t]*")

  /** 解码失败时退回“仅折行归一”的原文，绝不返回空串以外的意外值。 */
  fun decode(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val unfolded = FOLD.replace(raw, " ")
    val decoded = runCatching { MimeUtility.decodeText(unfolded) }.getOrElse { unfolded }
    return decoded.trim().ifBlank { null }
  }

  /** 扩展名（小写、不含点）；取不到时返回空串。 */
  fun extension(fileName: String?): String =
    fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
}
