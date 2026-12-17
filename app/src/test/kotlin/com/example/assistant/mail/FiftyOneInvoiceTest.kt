package com.example.assistant.mail

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class FiftyOneInvoiceTest {
  private val sampleHtml =
    """
    <html><body>
    <a href="https://www.51fapiao.cn/tydl-login/index.html#/?type=1">登录</a>
    <a href="https://www.51fapiao.cn/">51发票</a>
    <div class="tip">点击以下网址，下载此发票</div>
    <div class="lan"><a href="https://dlj.51fapiao.cn/dlj/v7/6afbe591c1d9f0f04258ad0e411128e5770207">https://dlj.51fapiao.cn/dlj/v7/6afbe591c1d9f0f04258ad0e411128e5770207</a></div>
    <img src="https://dm-cn.aliyuncs.com/trace/v1/report?bid=1" />
    <a href="https://dlj.51fapiao.cn/dlj/v7/6afbe591c1d9f0f04258ad0e411128e5770207">下载</a>
    </body></html>
    """.trimIndent()

  @Test
  fun `发件人只认 51fapiao cloud 域名`() {
    assertTrue(FiftyOneInvoice.isFromFiftyOne(listOf("dzfp@51fapiao.cloud")))
    assertTrue(FiftyOneInvoice.isFromFiftyOne(listOf("DZFP@51FAPIAO.CLOUD")))
    assertFalse(FiftyOneInvoice.isFromFiftyOne(listOf("dzfp@51fapiao.cn")))
    assertFalse(FiftyOneInvoice.isFromFiftyOne(listOf("dzfp@51fapiao.cloud.evil.cn")))
    assertFalse(FiftyOneInvoice.isFromFiftyOne(emptyList()))
  }

  @Test
  fun `样本正文只取唯一白名单直链并忽略登录广告与重复链接`() {
    assertEquals(
      "https://dlj.51fapiao.cn/dlj/v7/6afbe591c1d9f0f04258ad0e411128e5770207",
      FiftyOneInvoice.extractSingleDownloadLink(sampleHtml),
    )
  }

  @Test
  fun `另一个白名单域名 a 51fapiao 也可识别`() {
    val html = "<a href='https://a.51fapiao.cn/v/dhmnltrximxfc'>https://a.51fapiao.cn/v/dhmnltrximxfc</a>"
    assertEquals("https://a.51fapiao.cn/v/dhmnltrximxfc", FiftyOneInvoice.extractSingleDownloadLink(html))
  }

  @Test
  fun `多个不同 51发票链接时不猜`() {
    val html =
      """
      <a href="https://dlj.51fapiao.cn/dlj/v7/one">下载</a>
      <a href="https://a.51fapiao.cn/v/two">下载</a>
      """.trimIndent()
    assertNull(FiftyOneInvoice.extractSingleDownloadLink(html))
  }

  @Test
  fun `非 HTTPS 或非白名单域名链接不采用`() {
    assertNull(FiftyOneInvoice.extractSingleDownloadLink("<a href='http://dlj.51fapiao.cn/dlj/v7/a'>x</a>"))
    assertNull(FiftyOneInvoice.extractSingleDownloadLink("<a href='https://evil.example/a.pdf'>x</a>"))
    assertNull(FiftyOneInvoice.extractSingleDownloadLink("<img src='https://dlj.51fapiao.cn/dlj/v7/a'>"))
  }

  @Test
  fun `从主题发票号码生成文件名 缺失时安全兜底`() {
    val subject = "【电子发票】您收到一张电子发票[购方名称:江西圣坤达科技有限公司 发票号码:13061331]"
    assertEquals("51fapiao-13061331.pdf", FiftyOneInvoice.fileNameFromSubject(subject, 9L))
    assertEquals("51fapiao-9.pdf", FiftyOneInvoice.fileNameFromSubject("电子发票", 9L))
    assertEquals("51fapiao-9.pdf", FiftyOneInvoice.fileNameFromSubject(null, 9L))
  }

  @Test
  fun `下载地址白名单并拒绝 APK EXE HTML 后缀`() {
    assertTrue(FiftyOneInvoice.isAllowedPageUrl("https://dlj.51fapiao.cn/dlj/v7/6afbe591c1d9f0f04258ad0e411128e5770207"))
    assertTrue(FiftyOneInvoice.isAllowedPageUrl("https://a.51fapiao.cn/v/dhmnltrximxfc"))
    assertFalse(FiftyOneInvoice.isAllowedPageUrl("http://dlj.51fapiao.cn/dlj/v7/a"))
    assertFalse(FiftyOneInvoice.isAllowedPageUrl("https://www.51fapiao.cn/v/a"))
    assertFalse(FiftyOneInvoice.isAllowedPageUrl("https://dlj.51fapiao.cn/a.apk"))
    assertFalse(FiftyOneInvoice.isAllowedPageUrl("https://dlj.51fapiao.cn/a.exe"))
    assertFalse(FiftyOneInvoice.isAllowedPageUrl("https://dlj.51fapiao.cn/a.html"))
  }

  @Test
  fun `落盘只接受 PDF 魔数 拒绝 HTML EXE ZIP`() {
    val dir = Files.createTempDirectory("fiftyone-test").toFile()
    try {
      val pdf = File(dir, "a.pdf").apply { writeBytes("%PDF-1.7\n".toByteArray()) }
      assertTrue(FiftyOneInvoice.matchesPdf(pdf))
      val html = File(dir, "a.html").apply { writeText("<html>请登录</html>") }
      assertFalse(FiftyOneInvoice.matchesPdf(html))
      val exe = File(dir, "a.exe").apply { writeBytes(byteArrayOf(0x4D, 0x5A, 0x00, 0x00)) }
      assertFalse(FiftyOneInvoice.matchesPdf(exe))
      val zip = File(dir, "a.apk").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04)) }
      assertFalse(FiftyOneInvoice.matchesPdf(zip))
      val empty = File(dir, "empty.pdf")
      assertFalse(FiftyOneInvoice.matchesPdf(empty))
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `稳定 ID 前缀与诺诺网隔离`() {
    val id = FiftyOneInvoice.stableId(42L, 0)
    assertEquals("51fapiao:42:0", id)
    assertTrue(FiftyOneInvoice.isStableId(id))
    assertFalse(FiftyOneInvoice.isStableId("nuonuo:42:0"))
    assertFalse(NuonuoInvoice.isNuonuoStableId(id))
  }

  @Test
  fun `真实链接下载校验（设置 FIFTYONE_LIVE_LINK 时运行）`() {
    val link = System.getenv("FIFTYONE_LIVE_LINK")?.trim().orEmpty()
    assumeTrue("未设置 FIFTYONE_LIVE_LINK，跳过真实网络验证", link.isNotEmpty())
    val dir = Files.createTempDirectory("fiftyone-live").toFile()
    try {
      val cancellation = ReadCancellation()
      val dest = File(dir, "live.pdf")
      val bytes = FiftyOneInvoiceFetcher().download(link, dest, cancellation)
      assertTrue(bytes > 0L)
      assertTrue("下载结果不是有效 PDF", FiftyOneInvoice.matchesPdf(dest))
      assertNotNull(dest.length())
    } finally {
      dir.deleteRecursively()
    }
  }
}
