package com.example.assistant.invoice

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 两封真实邮件样本（2026-11-29）的票面文本回归。
 *
 * 只入库**提取后的文本**，不放 PDF/OFD 原件：
 * - 邮件1（江西南铁）：仅有 PDF，明细名被分栏版式的空行拆成两行；
 * - 邮件2（滴滴）：OFD 是纯视觉版（五字段全 null），必须回落到 PDF。
 *
 * 文本由 pdftotext 从原件提取，保留了空行与原始列位；空行正是邮件1 丢项目的触发条件。
 * 回归目标：五字段（号码/日期/金额/销售方/项目）都能从 PDF 文本取出，且项目不被截断。
 */
class InvoiceSampleTextTest {
  private val parser = InvoiceSummaryParser()
  private val numberParser = InvoiceNumberParser()

  private fun sample(name: String): String =
    checkNotNull(javaClass.getResourceAsStream("/invoice-samples/$name")) {
        "缺少样本 $name"
      }
      .use { it.readBytes().toString(Charsets.UTF_8) }

  @Test
  fun `邮件1 五字段都能从 PDF 文本取出`() {
    val text = sample("mail1.txt")
    val summary = parser.parse(text)

    assertEquals(5800, summary.amountCents)
    assertEquals(AmountSource.UPPER, summary.amountSource)
    assertEquals(LocalDate.of(2026, 10, 30), summary.displayDate)
    assertEquals("江西南铁商务旅行服务有限公司", summary.seller)

    val number =
      numberParser.parse(
        "dzfp_26362000001907715376_江西南铁商务旅行服务有限公司_20261030121523.pdf",
        text,
      )
    assertEquals("26362000001907715376", number.invoiceNumber)
    assertEquals(InvoiceNumberSource.FILE_NAME, number.source)

    // 分栏空行把「餐（南昌西热链）」与上一行拆开；续行规则必须跨一个空行把它接回来。
    assertEquals(
      "*方便食品*红烧肉虾仁套餐(南昌西热链)",
      parser.resolveProject(text, digitalInvoice = false, seller = summary.seller),
    )
  }

  @Test
  fun `邮件2 纯视觉 OFD 回落后五字段都能从 PDF 文本取出`() {
    val text = sample("mail2.txt")
    val summary = parser.parse(text)

    assertEquals(2790, summary.amountCents)
    assertEquals(AmountSource.UPPER, summary.amountSource)
    assertEquals(LocalDate.of(2026, 5, 26), summary.displayDate)
    assertEquals("江西滴滴出行科技有限公司", summary.seller)

    val number = numberParser.parse("滴滴电子发票.pdf", text)
    assertEquals("26367000000156785482", number.invoiceNumber)
    assertEquals(InvoiceNumberSource.PDF_TEXT, number.source)

    assertEquals(
      "*运输服务*客运服务费",
      parser.resolveProject(text, digitalInvoice = false, seller = summary.seller),
    )
  }

  @Test
  fun `旧版发票代码加号码、空格日期与密文项目都能识别`() {
    val text = sample("mail3.txt")
    val summary = parser.parse(text)

    assertEquals(3900, summary.amountCents)
    assertEquals(AmountSource.UPPER, summary.amountSource)
    assertEquals(LocalDate.of(2026, 12, 1), summary.displayDate)
    assertEquals("上海华铁旅客服务有限公司", summary.seller)

    val number = numberParser.parse("031002500111_13061331.pdf", text)
    assertEquals("03100250011113061331", number.invoiceNumber)
    assertEquals(InvoiceNumberSource.FILE_NAME, number.source)

    // 密码区密文也含星号，项目必须跳过它们，取真正的明细名。
    assertEquals(
      "*方便食品*(长沙南)39元香菇蒸肉",
      parser.resolveProject(text, digitalInvoice = false, seller = summary.seller),
    )
  }

  @Test
  fun `明细名最多跨一个空行续行`() {
    assertEquals(
      listOf("*方便食品*红烧肉虾仁套餐(南昌西热链)"),
      parser.itemNames("*方便食品*红烧肉虾仁套\n\n餐（南昌西热链）\n"),
    )
    assertEquals(
      listOf("*方便食品*红烧肉虾仁套"),
      parser.itemNames("*方便食品*红烧肉虾仁套\n\n\n餐（南昌西热链）\n"),
    )
  }
}
