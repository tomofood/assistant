package com.example.assistant.invoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FileNameSanitizerTest {
  @Test
  fun `剥掉目录成分`() {
    assertEquals("发票.pdf", FileNameSanitizer.sanitize("../a/发票.pdf"))
  }

  @Test
  fun `替换非法字符与控制字符`() {
    assertEquals("a_b_c_.pdf", FileNameSanitizer.sanitize("a:b*c?.pdf"))
    assertEquals("a_b.pdf", FileNameSanitizer.sanitize("a\u0000b.pdf"))
  }

  @Test
  fun `折叠空白并截到96字符且保留扩展名`() {
    val longName = "  发票   附件  " + "x".repeat(120) + ".pdf"
    val sanitized = FileNameSanitizer.sanitize(longName)

    assertEquals(96, sanitized.length)
    assertEquals(true, sanitized.endsWith(".pdf"))
    assertFalse(sanitized.contains("  "))
  }

  @Test
  fun `避开保留名`() {
    assertEquals("_CON.pdf", FileNameSanitizer.sanitize("CON.pdf"))
  }

  @Test
  fun `空名与纯点号回退为 attachment`() {
    assertEquals("attachment", FileNameSanitizer.sanitize(""))
    assertEquals("attachment", FileNameSanitizer.sanitize(".."))
  }
}
