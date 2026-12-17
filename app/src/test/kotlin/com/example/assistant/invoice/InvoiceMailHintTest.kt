package com.example.assistant.invoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceMailHintTest {
  @Test
  fun `诺诺网式通知邮件算缺附件发票邮件`() {
    val subject = "您收到一张【广州铁路悦享动车餐饮有限公司】开具的发票"
    val body =
      """
      尊敬的客户,您的发票已经成功开具！
      发票抬头：江西圣坤达科技有限公司
      数电号码：26442000014294793901
      开票日期：2026年12月11日
      合计金额：￥49.00
      点击链接查看发票：https://nnfp.jss.com.cn/a5I_z40dCe-16_HX
      """
        .trimIndent()

    assertTrue(InvoiceMailHint.isInvoiceMailWithoutAttachment(subject, body))
  }

  @Test
  fun `标题没有发票字样时不看正文`() {
    assertFalse(
      InvoiceMailHint.isInvoiceMailWithoutAttachment(
        subject = "每日悦读订阅",
        bodyText = "发票号码 26442000014294793901",
      )
    )
  }

  @Test
  fun `标题命中但正文没有发票号码不提示`() {
    assertFalse(
      InvoiceMailHint.isInvoiceMailWithoutAttachment(
        subject = "发票已开具通知",
        bodyText = "请登录官网查看详情，或联系开票方。",
      )
    )
  }

  @Test
  fun `空标题或空正文不提示`() {
    assertFalse(InvoiceMailHint.isInvoiceMailWithoutAttachment(null, "发票号码 123"))
    assertFalse(InvoiceMailHint.isInvoiceMailWithoutAttachment("电子发票", null))
    assertFalse(InvoiceMailHint.isInvoiceMailWithoutAttachment("  ", "价税合计 49.00"))
  }

  @Test
  fun `51发票白名单发件人无正文关键词时也提示`() {
    assertTrue(
      InvoiceMailHint.isInvoiceMailWithoutAttachment(
        subject = "【电子发票】您收到一张电子发票[购方名称:江西圣坤达科技有限公司 发票号码:13061331]",
        bodyText = "点击以下网址，下载此发票",
        recognizedSender = true,
      )
    )
    assertFalse(
      InvoiceMailHint.isInvoiceMailWithoutAttachment(
        subject = "每日悦读订阅",
        bodyText = "点击以下网址，下载此发票",
        recognizedSender = true,
      )
    )
  }

  @Test
  fun `标题判定覆盖客票行程单报销`() {
    assertTrue(InvoiceMailHint.subjectLooksLikeInvoice("铁路电子客票通知"))
    assertTrue(InvoiceMailHint.subjectLooksLikeInvoice("航空运输电子客票行程单"))
    assertTrue(InvoiceMailHint.subjectLooksLikeInvoice("报销单已生成"))
    assertFalse(InvoiceMailHint.subjectLooksLikeInvoice("顺丰历史快递查询"))
  }
}
