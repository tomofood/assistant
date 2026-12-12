package com.example.assistant.invoice

/**
 * 「这张 PDF 算不算发票」的唯一口径（只在完全依赖 PDF 文本时才用）。
 *
 * 银行流水、快递底单这类 PDF 只要扩展名是 .pdf 就会被当成发票（2026-12-09 工行
 * 「个人账户历史明细」样本），所以拿不到 OFD/XML 字段时必须先过这一关：
 * 文本里要出现至少一个发票或报销凭据本身的字样。
 *
 * 保守原则：文本为空（纯图片 PDF）一律保留——判不了就留给人工补全，不能静默漏票。
 * 特征词只认凭据名称，不放宽到「金额」「日期」「账户」这类通用词。
 */
object InvoiceDocumentText {
  private val MARKERS = listOf(
    "发票",
    "行程单",
    "客票",
    "报销单",
  )

  /** true = 保留（含文本为空、无法判断）；false = 明确不像发票。 */
  fun shouldKeep(text: String?): Boolean {
    if (text.isNullOrBlank()) return true
    return MARKERS.any { it in text }
  }
}
