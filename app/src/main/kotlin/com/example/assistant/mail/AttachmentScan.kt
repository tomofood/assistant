package com.example.assistant.mail

import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.MissingAttachmentMail

/**
 * 第二阶段结果：候选附件 + 「像发票邮件却没有附件」的邮件。
 *
 * 后者只用于界面提示（诺诺网这类平台把发票放在正文链接里），不产票。
 */
data class AttachmentScan(
  val previews: List<InvoicePreview>,
  val missingAttachmentMails: List<MissingAttachmentMail> = emptyList(),
)
