package com.example.assistant.invoice

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [PdfTextExtractor] 的回归，跑在真机。
 *
 * 为什么不在 `src/test`：提取器依赖 PDFBox-Android 的 assets 资源（CMap/字体），
 * 必须先 `PDFBoxResourceLoader.init(context)`，纯 JVM 单测没有 Context 也拿不到 AAR 里的资源。
 *
 * 两份回归样本（`files/regression/`）已启用，样本随 androidTest assets 装载；
 * 其余三个用例仍 `@Ignore`，等提取器在正式流程里承担更多职责时再启用。
 * 金额样本（582.00 / 106.00）的裁决在 [RegressionSampleDeviceTest]，这里只管「字节 → 文本」。
 */
@RunWith(AndroidJUnit4::class)
class PdfTextExtractorTest {
  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
  private val extractor = PdfTextExtractor(context)

  @Test
  @Ignore("等提取器接入正式流程后启用")
  fun `单页发票PDF能取到页数与非空文本`() {
    val file = invoicePdf("811d24d83a193e98")
    assumeTrue("设备上没有类型 1 样本，先跑一次扫描", file != null)

    val pdf = extractor.extract(file!!)

    assertNotNull(pdf)
    assertEquals(1, pdf!!.pageCount)
    assertTrue("文本不应为空，实际长度=${pdf.length}", pdf.length > 0)
  }

  @Test
  @Ignore("等提取器接入正式流程后启用")
  fun `九张非铁路票PDF全部可提取`() {
    val missing = SAMPLES.filter { invoicePdf(it) == null }
    assumeTrue("缺少样本 $missing，先跑一次扫描", missing.isEmpty())

    val failures =
      SAMPLES.mapNotNull { stableId ->
        val file = invoicePdf(stableId)!!
        val pdf = extractor.extract(file)
        if (pdf == null || pdf.length == 0) "$stableId(${file.name})" else null
      }

    assertTrue("以下 PDF 提取失败：$failures", failures.isEmpty())
  }

  @Test
  @Ignore("等提取器接入正式流程后启用")
  fun `不可读文件返回null不抛异常`() {
    val broken = File(context.cacheDir, "broken-${System.nanoTime()}.pdf")
    try {
      broken.writeText("not a pdf at all")

      assertNull(extractor.extract(broken))
    } finally {
      broken.delete()
    }
  }

  @Test
  fun `跨字体CMap冲突样本的文本里同时存在542与582`() {
    val file = RegressionSamples.file(context, RegressionSamples.CMAP_CONFLICT)
    assumeTrue("需要把回归样本放到 files/regression/", file.exists())

    val pdf = extractor.extract(file)!!

    assertTrue("原文应同时含错误读数与大写", pdf.text.contains("542") && pdf.text.contains("582"))
    // 542 与 582 分属不同字体：按字体分组才分得开，这是 CMap 读数的前提。
    assertTrue("样本应有多个字体分组，实际=${pdf.variants.map { it.fontName }}", pdf.variants.size >= 2)
    val cjk = pdf.variants.filter { it.text.contains("圆") }
    assertEquals("两个大写应落在两个不同字体里，实际=$cjk", 2, cjk.size)
  }

  @Test
  fun `字形间NUL样本原样保留NUL不被替换`() {
    val file = RegressionSamples.file(context, RegressionSamples.NUL_BETWEEN_GLYPHS)
    assumeTrue("需要把回归样本放到 files/regression/", file.exists())

    val pdf = extractor.extract(file)!!

    // 提取层不做归一化：NUL 换空格是 InvoiceSummaryParser 的职责。
    assertTrue("应在文本中观察到 NUL，实际=${pdf.nulCount}", pdf.nulCount > 0)
  }

  /** 已落盘的九张非铁路票：类型 1 四张 + 数电票五张。 */
  private fun invoicePdf(stableId: String): File? =
    File(context.filesDir, "invoices/$stableId")
      .listFiles()
      ?.firstOrNull { it.isFile && it.extension.equals("pdf", true) }

  private companion object {
    val SAMPLES =
      listOf(
        "811d24d83a193e98",
        "7cb755968202ab89",
        "db7346a717788b3b",
        "ea5c800b1d71b038",
        "156ba61a3380346b",
        "53cfadc4e7b47db5",
        "139cd8cc355641b3",
        "74b27dce8fef80ac",
        "d3b8dbb10ca73f70",
      )
  }
}
