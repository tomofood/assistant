package com.example.assistant.invoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 类型 1 号码提取。优先级：文件名 20 位数字 → PDF 全文唯一 20 位数字 → null。
 *
 * 样本取自真机那 4 张类型 1：`dzfp_26364000000064324231_…pdf` 文件名带号码；
 * `滴滴电子发票.pdf` 文件名没有号码，只能从票面取。
 */
class InvoiceNumberParserTest {
  private val parser = InvoiceNumberParser()

  @Test
  fun `文件名里的20位数字优先于PDF全文`() {
    val result =
      parser.parse(
        fileName = "dzfp_26364000000064324231_红谷滩区宴归珍瓦罐汤店_20260716162432.pdf",
        pdfText = "发票号码：99999999999999999999 开票日期：2026年07月16日",
      )

    assertEquals("26364000000064324231", result.invoiceNumber)
    assertEquals(InvoiceNumberSource.FILE_NAME, result.source)
    assertEquals(listOf("26364000000064324231"), result.candidates)
    assertTrue(result.warnings.isEmpty())
  }

  @Test
  fun `文件名没有号码时取PDF全文唯一的20位数字`() {
    val result =
      parser.parse(
        fileName = "滴滴电子发票.pdf",
        pdfText =
          """
          电子发票（普通发票）
          发票号码：26364000000064324231
          开票日期：2026年06月03日
          价税合计（大写）贰拾叁圆陆角整
          """
            .trimIndent(),
      )

    assertEquals("26364000000064324231", result.invoiceNumber)
    assertEquals(InvoiceNumberSource.PDF_TEXT, result.source)
  }

  @Test
  fun `文件名旧版代码加号码按20位合并`() {
    val result = parser.parse("031002500111_13061331.pdf", pdfText = null)

    assertEquals("03100250011113061331", result.invoiceNumber)
    assertEquals(InvoiceNumberSource.FILE_NAME, result.source)
  }

  @Test
  fun `文件名没有号码时从PDF旧版代码加号码取20位`() {
    val result = parser.parse("发票.pdf", pdfText = "031002500111\n13061331")

    assertEquals("03100250011113061331", result.invoiceNumber)
    assertEquals(InvoiceNumberSource.PDF_TEXT, result.source)
  }

  @Test
  fun `PDF全文有多个不同20位数字时返回null并写warning`() {
    val result =
      parser.parse(
        fileName = "滴滴出行行程报销单.pdf",
        pdfText = "发票号码：26364000000064324231 关联单号：26364000000064324232",
      )

    assertNull("多个不同号码不能猜", result.invoiceNumber)
    assertNull(result.source)
    assertEquals(
      listOf("26364000000064324231", "26364000000064324232"),
      result.candidates,
    )
    assertTrue(
      "应提示号码留空，实际=${result.warnings}",
      result.warnings.any { it.contains("2 个不同的 20 位数字") && it.contains("号码留空") },
    )
  }

  @Test
  fun `文件名有多个不同号码时退回PDF全文`() {
    val result =
      parser.parse(
        fileName = "a_26364000000064324231_b_26364000000064324232.pdf",
        pdfText = "发票号码：26364000000064324233",
      )

    assertEquals("26364000000064324233", result.invoiceNumber)
    assertEquals(InvoiceNumberSource.PDF_TEXT, result.source)
    assertTrue(
      "应说明文件名不可用，实际=${result.warnings}",
      result.warnings.any { it.contains("文件名里有 2 个不同的 20 位数字") },
    )
  }

  @Test
  fun `19位与21位数字都不能截成20位`() {
    assertEquals(emptyList<String>(), parser.numbersIn("1234567890123456789"))
    assertEquals(emptyList<String>(), parser.numbersIn("123456789012345678901"))
    assertEquals(emptyList<String>(), parser.numbersIn("9123456789012345678901"))
    // 正好 20 位仍要认出来
    assertEquals(listOf("12345678901234567890"), parser.numbersIn("x12345678901234567890y"))
  }

  @Test
  fun `长小数与金额不会拼成20位号码`() {
    // 餐饮票的 45.2830188679245 / 13%42.48 这类串由点号、百分号分隔，不能拼成号码。
    val text = "1 45.2830188679245 45.28 6% 2.72 13%42.48 5.5242.47787610619471"

    assertEquals(emptyList<String>(), parser.numbersIn(text))
  }

  @Test
  fun `全角数字归一化后能识别`() {
    assertEquals(
      listOf("26364000000064324231"),
      parser.numbersIn("发票号码：２６３６４０００００００６４３２４２３１"),
    )
  }

  @Test
  fun `文件名为空且PDF没有号码时返回null且不写warning`() {
    val blank = parser.parse(fileName = "滴滴电子发票.pdf", pdfText = "价税合计 ¥23.90")
    assertNull(blank.invoiceNumber)
    assertNull(blank.source)
    assertTrue("没号码不算是异常，不要制造噪声，实际=${blank.warnings}", blank.warnings.isEmpty())

    val nulls = parser.parse(fileName = null, pdfText = null)
    assertNull(nulls.invoiceNumber)
    assertTrue(nulls.candidates.isEmpty())
  }
}
