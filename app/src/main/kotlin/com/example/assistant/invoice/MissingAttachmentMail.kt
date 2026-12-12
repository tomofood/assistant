package com.example.assistant.invoice

import java.time.LocalDate

/**
 * 扫描时发现的「像发票邮件、但没有任何可下载附件」的邮件（如诺诺网只发下载链接）。
 *
 * 只用于界面提示，不产票、不进打包、不进报销统计。
 */
data class MissingAttachmentMail(
  val uid: Long,
  val subject: String,
  val date: LocalDate?,
)
