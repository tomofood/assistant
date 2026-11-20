package com.example.assistant.invoice

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 只读诊断：对已落盘的发票 PDF 逐张跑 [PdfTextExtractor]，输出文本事实。
 *
 * 手动入口，默认跳过：
 * ```
 * adb shell am instrument -w -e class com.example.assistant.invoice.PdfTextDumpTest \
 *   -e assistant.pdf true com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 *
 * 不下载、不改文件、不解析金额；只打印页数、文本长度、NUL 数、关键词命中与「项目名称」上下文。
 */
@RunWith(AndroidJUnit4::class)
class PdfTextDumpTest {
  @Test
  fun dumpPdfText() {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.pdf true", args.getString("assistant.pdf") == "true")

    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val root = File(context.filesDir, "invoices")
    val extractor = PdfTextExtractor(context)
    val reader = InvoiceMetadataReader()
    val textDir = File(context.filesDir, "pdftext").apply { mkdirs() }
    textDir.listFiles()?.forEach { it.delete() }

    var index = 0
    root.listFiles().orEmpty().sortedBy { it.name }.forEach { dir ->
      val pdfs = dir.listFiles { file -> file.isFile && file.extension.equals("pdf", true) }.orEmpty()
      if (pdfs.isEmpty()) return@forEach

      val ofd =
        dir.listFiles { file -> file.isFile && file.extension.equals("ofd", true) }.orEmpty()
          .firstOrNull()
      val metadata = ofd?.let { reader.read(it) }
      val kind =
        when {
          ofd == null -> "PDF_ONLY"
          metadata?.seller == "12306" -> "RAIL"
          else -> "EINVOICE"
        }

      val file = pdfs.sortedBy { it.name }.first()
      index++

      val pdf = extractor.extract(file)
      if (pdf == null) {
        Log.w(TAG, "#$index $kind sid=${dir.name} file=${file.name} extract=FAILED")
        return@forEach
      }

      val text = pdf.text
      File(textDir, "${dir.name}.txt").writeText(text)
      val hasLabel = text.contains("项目名称")
      Log.i(
        TAG,
        "#$index $kind sid=${dir.name} file=${file.name} pages=${pdf.pageCount} " +
          "len=${pdf.length} nul=${pdf.nulCount} pdfCount=${pdfs.size} " +
          "label=$hasLabel amount=${hasAmount(text)} upper=${hasUpper(text)} " +
          "item=${itemOf(text)?.let(::escape) ?: "null"}",
      )

      if (hasLabel) {
        val at = text.indexOf("项目名称")
        val end = minOf(text.length, at + 80)
        Log.i(TAG, "#$index labelCtx=${escape(text.substring(at, end))}")
      }
    }

    Log.i(TAG, "done total=$index")
  }

  private fun hasAmount(text: String): Boolean = AMOUNT.containsMatchIn(text)

  private fun hasUpper(text: String): Boolean = UPPER.containsMatchIn(text)

  /** 税控明细名，形如 `*生产生活服务*餐饮费`；跨行的段落取不到，属预期。 */
  private fun itemOf(text: String): String? = ITEM.find(text)?.value

  private fun escape(value: String): String =
    value
      .replace("\u0000", "␀")
      .replace("\r", "␍")
      .replace("\n", "⏎")
      .replace("\t", "⇥")

  private companion object {
    const val TAG = "PdfTextDump"

    val AMOUNT = Regex("""\d+[.,]\d{2}""")
    val UPPER = Regex("""[零壹贰叁肆伍陆柒捌玖拾佰仟万亿圆元角分整]{2,}""")
    val ITEM = Regex("""\*[^*\s]{2,12}\*[^*\s]{1,20}""")
  }
}
