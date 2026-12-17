package com.example.assistant.invoice

/**
 * 「发票邮件没有附件」的判定（诺诺网这类平台只发 HTML 通知 + 下载链接）。
 *
 * 只在第二阶段一枚目标附件都没枚举到时调用：先看标题有没有发票字样——标题不命中就不读
 * 正文，避免把订阅、快递回执算进来；再看正文有没有发票号码或价税合计。正文读不出、
 * 正文为空一律判否：只提示确定的情况，不猜。
 */
object InvoiceMailHint {
  private val SUBJECT_MARKERS = listOf("发票", "客票", "行程单", "报销")
  // 诺诺网正文用的是「数电号码」「合计金额」，不是「发票号码」「价税合计」。
  private val BODY_MARKERS = listOf("发票号码", "数电号码", "价税合计", "开票日期")

  fun subjectLooksLikeInvoice(subject: String?): Boolean {
    val text = subject.orEmpty()
    return text.isNotBlank() && SUBJECT_MARKERS.any { it in text }
  }

  fun isInvoiceMailWithoutAttachment(
    subject: String?,
    bodyText: String?,
    recognizedSender: Boolean = false,
  ): Boolean {
    if (!subjectLooksLikeInvoice(subject)) return false
    if (recognizedSender) return true
    val body = bodyText.orEmpty()
    return BODY_MARKERS.any { it in body }
  }
}
