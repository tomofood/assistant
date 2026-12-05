package com.example.assistant.mail

import com.example.assistant.security.maskEmail
import com.example.assistant.security.maskSecret
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** IMAP 端点与日志脱敏：只连 imap.qq.com:993，日志不出现完整授权码/邮箱。 */
class ImapConnectionTest {

  @Test
  fun `端点固定为 imap qq com 993`() {
    assertEquals("imap.qq.com", InvoiceScanner.HOST)
    assertEquals(993, InvoiceScanner.PORT)
  }

  @Test
  fun `授权码脱敏只保留首尾各两位`() {
    val masked = maskSecret("abcdef123456")

    assertEquals("ab***56", masked)
    assertFalse(masked.contains("abcdef123456"))
  }

  @Test
  fun `邮箱脱敏不出现完整地址`() {
    val masked = maskEmail("user@qq.com")

    assertEquals("u***@qq.com", masked)
    assertFalse(masked.contains("user@"))
    assertEquals("", maskEmail(""))
  }
}
