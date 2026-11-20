package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * README §4.5.3 的金额回归，跑在真机上：样本 PDF → 提取（文本 + 按字体分组）→ 裁决。
 *
 * 两个值必须钉死：
 * - `cmap-conflict.pdf` → **582.00**（跨字体 CMap 字形冲突；纯文本裁决会得到 542.00）；
 * - `nul-between-glyphs.pdf` → **106.00**（字形间 NUL 把数字层拆成 `06.00` 伪数，靠大写兜住）。
 *
 * 手动入口：
 * ```
 * adb shell am instrument -w -e class com.example.assistant.invoice.RegressionSampleDeviceTest \
 *   -e assistant.regression true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class RegressionSampleDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()
  private val extractor = PdfTextExtractor(context)
  private val parser = InvoiceSummaryParser()

  @Test
  fun `跨字体CMap冲突样本取582而不是542`() {
    assumeTrue("需要 -e assistant.regression true", enabled())
    val file = RegressionSamples.file(context, RegressionSamples.CMAP_CONFLICT)
    assumeTrue("缺少回归样本，先跑一次扫描", file.exists())

    val pdf = extractor.extract(file)!!
    val summary = parser.parse(pdf.text, pdf.variants)
    logSummary("cmap-conflict", pdf, summary)

    // 不看字体分组时，两个大写都能被数字印证，只能退回第一个 542.00 —— 这正是当年
    // `发票-共5张-542.00.zip` 错 40 元的原因。
    assertEquals(54200, parser.parse(pdf.text).amountCents)

    assertEquals(58200, summary.amountCents)
    assertEquals(AmountSource.CMAP_UPPER, summary.amountSource)
    assertTrue(
      "应说明改判来自哪个字体，实际=${summary.warnings}",
      summary.warnings.any { it.contains("582.00") },
    )
  }

  @Test
  fun `字形间NUL样本仍靠大写拿到106`() {
    assumeTrue("需要 -e assistant.regression true", enabled())
    val file = RegressionSamples.file(context, RegressionSamples.NUL_BETWEEN_GLYPHS)
    assumeTrue("缺少回归样本，先跑一次扫描", file.exists())

    val pdf = extractor.extract(file)!!
    assertTrue("样本必须真的带 NUL，实际=${pdf.nulCount}", pdf.nulCount > 0)

    val summary = parser.parse(pdf.text, pdf.variants)
    logSummary("nul-between-glyphs", pdf, summary)

    // 数字层被 NUL 拆成 `06.00` 伪数，大写是唯一可信来源。
    assertEquals(10600, summary.amountCents)
    assertTrue(
      "应为大写类来源，实际=${summary.amountSource}",
      summary.amountSource == AmountSource.UPPER || summary.amountSource == AmountSource.CMAP_UPPER,
    )
    assertEquals(java.time.LocalDate.of(2026, 7, 1), summary.displayDate)
  }

  private fun enabled(): Boolean =
    InstrumentationRegistry.getArguments().getString("assistant.regression") == "true"

  private fun logSummary(label: String, pdf: PdfText, summary: InvoiceSummary) {
    Log.i(
      TAG,
      "$label pages=${pdf.pageCount} len=${pdf.length} nul=${pdf.nulCount} " +
        "amount=${summary.amountCents} source=${summary.amountSource} " +
        "candidates=${summary.amountCandidates} date=${summary.displayDate} " +
        "warnings=${summary.warnings} text=${escape(pdf.text)}",
    )
    pdf.variants.forEach { variant ->
      Log.i(TAG, "$label font=${variant.fontName} text=${escape(variant.text)}")
    }
    summary.cmapReadings.forEach { reading ->
      Log.i(
        TAG,
        "$label cmap font=${reading.fontName} uppers=${reading.uppers} figures=${reading.figures}",
      )
    }
  }

  private fun escape(value: String): String =
    value.replace("\u0000", "␀").replace("\n", "⏎").replace("\r", "␍")

  private companion object {
    const val TAG = "RegressionSampleDeviceTest"
  }
}
