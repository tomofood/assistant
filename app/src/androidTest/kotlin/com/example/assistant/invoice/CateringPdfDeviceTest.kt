package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 手动真机入口：解析 `files/catering/` 下的独立 PDF（`.餐饮发票` 那 3 张），验证
 * 类型 1 的金额裁决与 `project` 是否走 PDF 明细栏。
 *
 * PDF 由 adb 直接写进应用私有目录（不经外部存储，不需要存储权限）：
 * ```
 * adb exec-out run-as com.example.assistant sh -c 'cat > files/catering/xxx.pdf' < xxx.pdf
 * adb shell am instrument -w -e class com.example.assistant.invoice.CateringPdfDeviceTest \
 *   -e assistant.catering true com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class CateringPdfDeviceTest {
  @Test
  fun parseCateringPdfs() {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.catering true", args.getString("assistant.catering") == "true")

    val context = ApplicationProvider.getApplicationContext<Context>()
    val dir = File(context.filesDir, "catering")
    val files = dir.listFiles { file -> file.isFile && file.extension.equals("pdf", true) }
      .orEmpty()
      .sortedBy { it.name }
    assumeTrue("files/catering 下没有 PDF", files.isNotEmpty())

    val extractor = PdfTextExtractor(context)
    val parser = InvoiceSummaryParser()
    val numberParser = InvoiceNumberParser(parser)
    var parsed = 0

    files.forEach { file ->
      val pdf = extractor.extract(file)
      if (pdf == null) {
        Log.w(TAG, "extract=FAILED file=${file.name}")
        return@forEach
      }
      val summary = parser.parse(pdf.text, pdf.variants)
      val items = parser.itemNames(pdf.text)
      // 类型 1 口径（digitalInvoice=false）不会套固定兜底；true 只是对比「若按数电票处理」。
      val projectAsType1 = parser.resolveProject(pdf.text, digitalInvoice = false)
      val projectAsDigital = parser.resolveProject(pdf.text, digitalInvoice = true)
      val number = numberParser.parse(file.name, pdf.text)

      Log.i(
        TAG,
        "file=${file.name} pages=${pdf.pageCount} len=${pdf.length} nul=${pdf.nulCount} " +
          "number=${number.invoiceNumber} numberSource=${number.source} " +
          "numberCandidates=${number.candidates} numberWarnings=${number.warnings} " +
          "amount=${summary.amountCents} source=${summary.amountSource} " +
          "candidates=${summary.amountCandidates} date=${summary.displayDate} " +
          "items=$items projectType1=$projectAsType1 projectDigital=$projectAsDigital " +
          "warnings=${summary.warnings} " +
          "cmap=${summary.cmapReadings.joinToString { "${it.fontName}[u=${it.uppers} f=${it.figures}]" }}",
      )
      parsed++
    }

    assertEquals("每个 PDF 都应能提取文本", files.size, parsed)
    Log.i(TAG, "done total=${files.size} parsed=$parsed")
    assertTrue("至少要有一张", parsed > 0)
  }

  private companion object {
    const val TAG = "CateringPdfDeviceTest"
  }
}
