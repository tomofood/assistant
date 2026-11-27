package com.example.assistant.invoice

import java.io.File

/** 扫描阶段下载到本地的附件；此时还不是一张发票。 */
data class DownloadedAttachment(
  val uid: Long,
  val attachmentIndex: Int,
  val fileName: String,
  val file: File,
  val contentHash: String,
  val sizeBytes: Long,
  val reused: Boolean = false,
  /** 所在邮件标题；下载阶段从 [Message] 回填，供未识别字段日志使用。 */
  val mailSubject: String? = null,
  /** 所在邮件日期；下载阶段从 [Message] 回填。 */
  val mailDate: java.time.LocalDate? = null,
)
