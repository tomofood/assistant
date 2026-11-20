package com.example.assistant.invoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AttachmentFileNameTest {
  @Test
  fun `单段 base64 编码名解码为中文 pdf 名`() {
    val raw = "=?UTF-8?b?5ru05ru055S15a2Q5Y+R56WoLnBkZg==?="
    assertEquals("滴滴电子发票.pdf", AttachmentFileName.decode(raw))
    assertEquals("pdf", AttachmentFileName.extension(AttachmentFileName.decode(raw)))
  }

  @Test
  fun `多段 Q 编码且折行时能拼回完整文件名`() {
    // UID 1090 的真实原始值：三段折行 + 末段的 .pdf 藏在编码字里
    val raw =
      "=?UTF-8?Q?dzfp=5F26364000000064324231=5F=E7=BA=A2=E8=B0=B7?=\r\n" +
        " =?UTF-8?Q?=E6=BB=A9=E5=8C=BA=E5=AE=B4=E5=BD=92=E7=8F=8D=E7=93=A6=E7=BD=90?=\r\n" +
        " =?UTF-8?Q?=E6=B1=A4=E5=BA=97=5F2026?= =?UTF-8?Q?0716162432.pdf?="
    val decoded = AttachmentFileName.decode(raw)

    assertEquals("dzfp_26364000000064324231_红谷滩区宴归珍瓦罐汤店_20260716162432.pdf", decoded)
    assertEquals("pdf", AttachmentFileName.extension(decoded))
  }

  @Test
  fun `末段编码字带 pdf 时不会取到问号等号`() {
    // 回归：未解码时 substringAfterLast('.') 会得到 "pdf?="
    val raw = "=?UTF-8?Q?=E6=B1=A4=E5=BA=97=5F2026?= =?UTF-8?Q?0716162432.pdf?="
    assertEquals("pdf", AttachmentFileName.extension(AttachmentFileName.decode(raw)))
  }

  @Test
  fun `普通文件名保持原样且保留空格`() {
    assertEquals("发票 2026-07.pdf", AttachmentFileName.decode("发票 2026-07.pdf"))
    assertEquals("a b.pdf", AttachmentFileName.decode("a b.pdf"))
  }

  @Test
  fun `空白与 null 回退为 null`() {
    assertNull(AttachmentFileName.decode(null))
    assertNull(AttachmentFileName.decode("   "))
    assertEquals("", AttachmentFileName.extension(null))
  }
}
