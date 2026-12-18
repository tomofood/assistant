package com.example.assistant.mail

import com.example.assistant.invoice.AttachmentFileName
import jakarta.activation.DataHandler
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import java.io.File
import java.nio.file.Files
import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 邮件构造与 SMTP 端点：不碰网络，校验收件人固定、附件字节与文件名往返。 */
class LocalInvoiceMailBuilderTest {
  @Test
  fun `SMTP 只走 smtp qq com 465 隐式 TLS`() {
    val properties = QqSmtpMailer.smtpProperties()

    assertEquals("smtp.qq.com", QqSmtpMailer.HOST)
    assertEquals(465, QqSmtpMailer.PORT)
    assertEquals("smtp.qq.com", properties.getProperty("mail.smtp.host"))
    assertEquals("465", properties.getProperty("mail.smtp.port"))
    assertEquals("true", properties.getProperty("mail.smtp.auth"))
    assertEquals("true", properties.getProperty("mail.smtp.ssl.enable"))
    assertEquals("true", properties.getProperty("mail.smtp.ssl.checkserveridentity"))
    assertTrue(properties.getProperty("mail.smtp.starttls.enable").isNullOrEmpty())
  }

  @Test
  fun `一封邮件固定发给自己，附件字节和名字往返一致`() {
    val dir = Files.createTempDirectory("mail-builder").toFile()
    try {
      val pdf = File(dir, "source.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2d, 1, 2, 3)) }
      val xml = File(dir, "source.xml").apply { writeText("<xml>发票</xml>") }
      val mail =
        LocalInvoiceMail(
          invoiceFileName = "电子发票（铁路电子客票）.pdf",
          invoiceNumber = "12345678901234567890",
          attachments =
            listOf(
              LocalMailAttachment("电子发票（铁路电子客票）.pdf", pdf),
              LocalMailAttachment("很长的中文附件名称_用于验证折行与编码还原_0123456789.xml", xml),
            ),
        )

      val message =
        LocalInvoiceMailBuilder.createMessage(Session.getInstance(Properties()), "me@qq.com", mail)

      assertEquals("me@qq.com", (message.from[0] as InternetAddress).address)
      assertEquals("me@qq.com", (message.getRecipients(MimeMessage.RecipientType.TO)[0] as InternetAddress).address)
      assertEquals("本地导入发票-12345678901234567890", message.subject)

      val multipart = message.content as MimeMultipart
      assertEquals(3, multipart.count)
      assertAttachment(multipart, 1, "电子发票（铁路电子客票）.pdf", pdf.readBytes())
      assertAttachment(
        multipart,
        2,
        "很长的中文附件名称_用于验证折行与编码还原_0123456789.xml",
        xml.readBytes(),
      )
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `拒绝空附件与缺失文件`() {
    val session = Session.getInstance(Properties())
    val empty =
      runCatching {
        LocalInvoiceMailBuilder.createMessage(session, "me@qq.com", LocalInvoiceMail("a.pdf", attachments = emptyList()))
      }
    assertTrue(empty.isFailure)

    val missing =
      runCatching {
        LocalInvoiceMailBuilder.createMessage(
          session,
          "me@qq.com",
          LocalInvoiceMail(
            "a.pdf",
            attachments = listOf(LocalMailAttachment("a.pdf", File("不存在-${System.nanoTime()}.pdf"))),
          ),
        )
      }
    assertTrue(missing.isFailure)
  }

  @Test
  fun `拒绝非法收件人与头注入`() {
    val session = Session.getInstance(Properties())
    val file = File.createTempFile("mail-invalid", ".pdf")
    try {
      file.writeBytes(byteArrayOf(1))
      listOf("", "not-an-email", "me@qq.com\r\nBcc: other@qq.com").forEach { recipient ->
        val result =
          runCatching {
            LocalInvoiceMailBuilder.createMessage(
              session,
              recipient,
              LocalInvoiceMail("a.pdf", attachments = listOf(LocalMailAttachment("a.pdf", file))),
            )
          }
        assertTrue("应拒绝收件人：$recipient", result.isFailure)
      }
    } finally {
      file.delete()
    }
  }

  private fun assertAttachment(
    multipart: MimeMultipart,
    index: Int,
    expectedName: String,
    expectedBytes: ByteArray,
  ) {
    val part = multipart.getBodyPart(index)
    val rawName = part.fileName
    assertEquals(expectedName, AttachmentFileName.decode(rawName))
    assertFalse(rawName.isNullOrBlank())
    assertTrue(part.dataHandler is DataHandler)
    assertTrue(part.inputStream.use { it.readBytes() }.contentEquals(expectedBytes))
  }
}
