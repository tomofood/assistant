package com.example.assistant.mail

import jakarta.activation.DataHandler
import jakarta.activation.FileDataSource
import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import jakarta.mail.internet.MimeUtility
import java.io.File
import java.util.Date

/** 一封本地导入邮件里的原始附件；只允许暂存目录中的已校验文件。 */
data class LocalMailAttachment(
  val fileName: String,
  val file: File,
)

/**
 * 一张发票对应一封自寄邮件。
 *
 * [attachments] 只包含该张发票的 PDF 与配对 OFD/XML；把多张发票塞进同一封邮件会让
 * 邮箱扫描阶段的“一 PDF + 元数据”分组跨票错配。
 */
data class LocalInvoiceMail(
  val invoiceFileName: String,
  val invoiceNumber: String? = null,
  val attachments: List<LocalMailAttachment>,
)

/** 发送结果分三类：成功、明确未发出、已连接后中断（结果未知，不能盲目重发）。 */
sealed interface MailSendOutcome {
  data object Sent : MailSendOutcome

  data class Failed(
    val reason: String,
    val retryable: Boolean,
  ) : MailSendOutcome

  data class Unknown(val reason: String) : MailSendOutcome
}

/** 构造发给自己的 MIME 邮件；不碰网络，便于单测逐字节校验附件与文件名。 */
internal object LocalInvoiceMailBuilder {
  fun createMessage(
    session: Session,
    recipient: String,
    mail: LocalInvoiceMail,
  ): MimeMessage {
    val to = validateRecipient(recipient)
    require(mail.attachments.isNotEmpty()) { "邮件缺少附件" }

    val message = MimeMessage(session)
    message.setFrom(to)
    message.setRecipients(Message.RecipientType.TO, arrayOf(to))
    message.setSubject(subjectOf(mail), "UTF-8")
    message.setSentDate(Date())

    val text = MimeBodyPart()
    text.setText(bodyOf(mail), "UTF-8", "plain")
    val multipart = MimeMultipart("mixed")
    multipart.addBodyPart(text)
    mail.attachments.forEach { attachment ->
      require(attachment.file.isFile && attachment.file.length() > 0L) {
        "附件不存在或为空：${attachment.fileName}"
      }
      val part = MimeBodyPart()
      part.dataHandler = DataHandler(FileDataSource(attachment.file))
      part.setFileName(MimeUtility.encodeText(attachment.fileName, "UTF-8", "B"))
      multipart.addBodyPart(part)
    }
    message.setContent(multipart)
    message.saveChanges()
    return message
  }

  private fun validateRecipient(recipient: String): InternetAddress {
    val trimmed = recipient.trim()
    require(trimmed.isNotEmpty() && trimmed.none { it == '\r' || it == '\n' }) {
      "收件邮箱无效"
    }
    val address = InternetAddress(trimmed, false)
    address.validate()
    require(address.address == trimmed) { "收件邮箱必须是完整邮箱地址" }
    return address
  }

  private fun subjectOf(mail: LocalInvoiceMail): String {
    val suffix =
      mail.invoiceNumber
        ?.filterNot { it.isWhitespace() || it == '\r' || it == '\n' }
        ?.takeIf { it.isNotEmpty() }
        ?.let { "-$it" }
        .orEmpty()
    return "本地导入发票$suffix"
  }

  private fun bodyOf(mail: LocalInvoiceMail): String =
    buildString {
      append("这张发票由工作助手从微信/手机文件导入。\n")
      append("原文件：${mail.invoiceFileName.filterNot { it == '\r' || it == '\n' }}\n")
      append("请保留本邮件及其附件。")
    }
}
