package com.example.assistant.mail

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class NuonuoInvoiceTest {
  private val sampleHtml =
    """
    <html><body>
    <a href="https://www.nuonuo.com/nuonuo/web/aboutone/index/index.html">了解诺诺</a>
    <a href="https://nnfp.jss.com.cn/a5I_z40dCe-16_HX">下载发票</a>
    <img src="https://nnfp.jss.com.cn/allow/service/getEwmImg.do?content=https://nnfp.jss.com.cn/a5I_z40dCe-16_HX" />
    <a href="https://nnfp.jss.com.cn/a5I_z40dCe-16_HX">https://nnfp.jss.com.cn/a5I_z40dCe-16_HX</a>
    <a href="https://tn6.cn/xxx">广告</a>
    <img src="https://track.msg.nuonuo.com/track/open.gif?p=abc" />
    </body></html>
    """.trimIndent()

  @Test
  fun `发件人只认 msg nuonuo com 域名`() {
    assertTrue(NuonuoInvoice.isFromNuonuo(listOf("invoice@msg.nuonuo.com")))
    assertTrue(NuonuoInvoice.isFromNuonuo(listOf("INVOICE@MSG.NUONUO.COM")))
    assertFalse(NuonuoInvoice.isFromNuonuo(listOf("invoice@nuonuo.com")))
    assertFalse(NuonuoInvoice.isFromNuonuo(listOf("invoice@msg.nuonuo.com.evil.cn")))
    assertFalse(NuonuoInvoice.isFromNuonuo(emptyList()))
  }

  @Test
  fun `按钮和文本同一链接去重为一个且忽略站外广告与埋点`() {
    assertEquals(
      "https://nnfp.jss.com.cn/a5I_z40dCe-16_HX",
      NuonuoInvoice.extractSingleDownloadLink(sampleHtml),
    )
  }

  @Test
  fun `多个不同诺诺网链接时不猜`() {
    val html =
      """
      <a href="https://nnfp.jss.com.cn/one">下载发票</a>
      <a href="https://nnfp.jss.com.cn/two">点击链接查看发票</a>
      """.trimIndent()
    assertNull(NuonuoInvoice.extractSingleDownloadLink(html))
  }

  @Test
  fun `没有 href 或非 HTTPS 链接不采用`() {
    assertNull(NuonuoInvoice.extractSingleDownloadLink("<img src='https://nnfp.jss.com.cn/a.png'>"))
    assertNull(NuonuoInvoice.extractSingleDownloadLink("<a href='http://nnfp.jss.com.cn/abc'>x</a>"))
    assertNull(NuonuoInvoice.extractSingleDownloadLink("<a href='https://evil.example/abc.pdf'>x</a>"))
  }

  @Test
  fun `解析跳转后的 paramList 与开关`() {
    val url =
      "https://nnfp.jss.com.cn/scan-invoice/printQrcode?paramList=91440113MAE8R0146B!!!26121117352943986818!false&aliView=true&shortLinkSource=1&wxApplet=0"
    val request = NuonuoInvoice.parseScanRequest(url)
    assertNotNull(request)
    assertEquals("91440113MAE8R0146B!!!26121117352943986818!false", request!!.paramList)
    assertEquals("true", request.aliView)
    assertEquals("1", request.shortLinkSource)
    assertNull(NuonuoInvoice.parseScanRequest("https://nnfp.jss.com.cn/scan-invoice/invoiceShow"))
  }

  @Test
  fun `详情响应提取 PDF 与 OFD 地址`() {
    val json =
      """
      {
        "status": "0000",
        "routeView": "INVOICE_TEMPLATE_VIEW",
        "data": {
          "invoiceSimpleVo": {
            "fphm": "26442000014294793901",
            "url": "https://inv.jss.com.cn/fp2/abc.pdf",
            "ofdDownloadUrl": "https://inv.jss.com.cn/fp2/abc.ofd",
            "xmlUrl": "https://storage.nuonuo.com/linkDownload/abc.xml"
          }
        }
      }
      """.trimIndent()
    val links = NuonuoInvoice.parseDetailResponse(json)
    assertNotNull(links)
    assertEquals("26442000014294793901", links!!.invoiceNumber)
    assertEquals(listOf(NuonuoFileKind.PDF, NuonuoFileKind.OFD), links.files.map { it.kind })
    assertEquals("26442000014294793901.pdf", links.files[0].fileName)
    assertEquals("26442000014294793901.ofd", links.files[1].fileName)
  }

  @Test
  fun `详情结果只接受 PDF OFD 拒绝 APK EXE HTML 与非白名单域名`() {
    fun response(url: String, ofd: String = ""): String =
      """
      {"status":"0000","routeView":"INVOICE_TEMPLATE_VIEW","data":{"invoiceSimpleVo":{
        "fphm":"26442000014294793901","url":"$url","ofdDownloadUrl":"$ofd"}}}
      """.trimIndent()

    assertNull(NuonuoInvoice.parseDetailResponse(response("https://inv.jss.com.cn/fp2/a.apk")))
    assertNull(NuonuoInvoice.parseDetailResponse(response("https://inv.jss.com.cn/fp2/a.exe")))
    assertNull(NuonuoInvoice.parseDetailResponse(response("https://inv.jss.com.cn/fp2/a.html")))
    assertNull(NuonuoInvoice.parseDetailResponse(response("https://evil.example/a.pdf")))
    assertNull(NuonuoInvoice.parseDetailResponse(response("http://inv.jss.com.cn/fp2/a.pdf")))
    assertNull(NuonuoInvoice.parseDetailResponse(response("")))
    val links =
      NuonuoInvoice.parseDetailResponse(
        response(
          "https://inv.jss.com.cn/fp2/a.pdf",
          "https://inv.jss.com.cn/fp2/a.apk",
        )
      )
    assertNotNull(links)
    assertEquals(listOf(NuonuoFileKind.PDF), links!!.files.map { it.kind })
  }

  @Test
  fun `接口失败或业务视图不符时不产票`() {
    assertNull(
      NuonuoInvoice.parseDetailResponse(
        """{"status":"9999","routeView":"INVOICE_TEMPLATE_VIEW","data":null}"""
      )
    )
    assertNull(
      NuonuoInvoice.parseDetailResponse(
        """{"status":"0000","routeView":"VALID_CODE_VIEW","data":{}}"""
      )
    )
  }

  @Test
  fun `落盘校验 PDF 魔数 OFD 结构并丢弃 APK EXE HTML`() {
    val dir = Files.createTempDirectory("nuonuo-test").toFile()
    try {
      val pdf = File(dir, "a.pdf").apply { writeBytes("%PDF-1.7\n".toByteArray()) }
      assertTrue(NuonuoInvoice.matchesKind(pdf, NuonuoFileKind.PDF))
      val html = File(dir, "a.html").apply { writeText("<html>not pdf</html>") }
      assertFalse(NuonuoInvoice.matchesKind(html, NuonuoFileKind.PDF))
      assertFalse(NuonuoInvoice.matchesKind(html, NuonuoFileKind.OFD))
      val exe = File(dir, "a.exe").apply { writeBytes(byteArrayOf(0x4D, 0x5A, 0x00, 0x00)) }
      assertFalse(NuonuoInvoice.matchesKind(exe, NuonuoFileKind.PDF))
      assertFalse(NuonuoInvoice.matchesKind(exe, NuonuoFileKind.OFD))

      val ofd = zipFile(dir, "a.ofd", mapOf("OFD.xml" to "<ofd/>", "Doc_0/Content.xml" to "<x/>"))
      assertTrue(NuonuoInvoice.matchesKind(ofd, NuonuoFileKind.OFD))
      assertFalse(NuonuoInvoice.matchesKind(pdf, NuonuoFileKind.OFD))

      val apk = zipFile(dir, "a.apk", mapOf("AndroidManifest.xml" to "x", "classes.dex" to "x"))
      assertFalse(NuonuoInvoice.matchesKind(apk, NuonuoFileKind.OFD))
      assertFalse(NuonuoInvoice.matchesKind(apk, NuonuoFileKind.PDF))
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `稳定 ID 前缀可区分诺诺网合成预览`() {
    val id = NuonuoInvoice.stableId(42L, 0)
    assertEquals("nuonuo:42:0", id)
    assertTrue(NuonuoInvoice.isNuonuoStableId(id))
    assertFalse(NuonuoInvoice.isNuonuoStableId("42:0"))
  }

  @Test
  fun `真实链接下载校验（设置 NUONUO_LIVE_LINK 时运行）`() {
    val link = System.getenv("NUONUO_LIVE_LINK")?.trim().orEmpty()
    assumeTrue("未设置 NUONUO_LIVE_LINK，跳过真实网络验证", link.isNotEmpty())
    val dir = Files.createTempDirectory("nuonuo-live").toFile()
    try {
      val cancellation = ReadCancellation()
      val fetcher = NuonuoInvoiceFetcher()
      val links = fetcher.resolve(link, cancellation)
      assertNotNull(links)
      assertTrue(links!!.files.any { it.kind == NuonuoFileKind.PDF })
      links.files.forEach { file ->
        val dest = File(dir, file.fileName)
        val bytes = fetcher.download(file, dest, cancellation)
        assertTrue(bytes > 0L)
        assertTrue("${file.kind} 落盘校验失败", NuonuoInvoice.matchesKind(dest, file.kind))
      }
    } finally {
      dir.deleteRecursively()
    }
  }

  private fun zipFile(dir: File, name: String, entries: Map<String, String>): File {
    val file = File(dir, name)
    ZipOutputStream(file.outputStream()).use { zip ->
      entries.forEach { (entryName, content) ->
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(content.toByteArray())
        zip.closeEntry()
      }
    }
    return file
  }
}
