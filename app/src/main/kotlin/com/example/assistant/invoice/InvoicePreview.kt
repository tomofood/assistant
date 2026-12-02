package com.example.assistant.invoice

import java.time.LocalDate

/**
 * 扫描阶段的发票预览。
 *
 * [stableId] 是批次内唯一身份，只用于磁盘子目录隔离，不进入报销模块；
 * [contentHash] 是分享原件 PDF 的 SHA-256 前 16 位十六进制；
 * [sourceType] 标记 PDF_ONLY / PDF_WITH_OFD / ZIP_WITH_PDF；
 * [parsedFrom] 是配对 OFD/XML 的相对路径，类型 1 为 null。
 * [invoiceNumber]、[seller]、[project]、[displayDate]、[amountCents] 由后续解析阶段填充；
 * [amountSource] 记金额是怎么来的（含 `MANUAL`：打包前用户手动改过）。
 */
data class InvoicePreview(
  val stableId: String,
  val contentHash: String,
  val fileName: String,
  val invoiceNumber: String? = null,
  val seller: String? = null,
  val project: String? = null,
  val displayDate: LocalDate? = null,
  val amountCents: Int? = null,
  /** 金额来源；`MANUAL` 表示打包前被用户改过，其它值见 [AmountSource]。 */
  val amountSource: AmountSource? = null,
  val sourceType: InvoiceSourceType = InvoiceSourceType.PDF_ONLY,
  val parsedFrom: String? = null,
  /** 销售方来源；本轮只记 PDF 提取（类型 1）。 */
  val sellerSource: SellerSource? = null,
  /** 所在邮件的标题；只给未识别字段日志用，不参与任何解析/裁决。 */
  val mailSubject: String? = null,
  /** 所在邮件的日期（sentDate 优先，退 receivedDate）；只给日志用。 */
  val mailDate: LocalDate? = null,
) {
  /**
   * 报销统计身份键：
   * 1. 有效发票号码 → `no:` + 规范化号码；
   * 2. 否则 contentHash 非空 → `hash:` + 规范化哈希；
   * 3. 否则 → `fn:` + 规范化文件名。
   */
  fun reimbursementKey(): String {
    val normalizedNumber = invoiceNumber?.let(::normalizeKeyPart).orEmpty()
    if (normalizedNumber.isNotEmpty() && normalizedNumber != UNRECOGNIZED) {
      return "no:$normalizedNumber"
    }

    val normalizedHash = normalizeKeyPart(contentHash)
    if (normalizedHash.isNotEmpty()) {
      return "hash:$normalizedHash"
    }

    return "fn:${normalizeKeyPart(fileName)}"
  }

  companion object {
    /** 解析阶段约定的“未识别”标记，不能作为有效发票号码。 */
    const val UNRECOGNIZED = "未识别"

    /** 规范化 = trim + 小写 + 去空白；去空白同时覆盖首尾与中间空白。 */
    internal fun normalizeKeyPart(value: String): String =
      value.filterNot { it.isWhitespace() }.lowercase()
  }
}

/**
 * 字段级解析优先级契约。
 *
 * OFD/XML 段由 [InvoiceMetadataReader] 读；PDF 段由 [InvoiceSummaryParser]（金额/日期/项目）
 * 与 [InvoiceNumberParser]（类型 1 号码）读：
 * - invoiceNumber：OFD/XML 的 `发票号码` 标签 → PDF 内嵌 XML → PDF 文件名 20 位数字 → PDF 全篇唯一 20 位数字；
 * - displayDate：OFD/XML 出行日期 → PDF 内嵌 XML 出行日期 → PDF 出行日期 → PDF 开票日期；
 * - amountCents：OFD/XML 结构化金额 → PDF 内嵌 XML 金额 → PDF 大写金额 → PDF 数字印证；
 * - seller / project：OFD/XML 优先 → PDF 内嵌 XML → PDF 文本兜底。
 */
object InvoiceFieldPriority {
  const val INVOICE_NUMBER =
    "OFD/XML 发票号码标签 → PDF 内嵌 XML → PDF 文件名 20 位数字 → 文件名旧版 12+8 → PDF 全篇唯一 20 位数字 → PDF 旧版 12+8"
  const val DISPLAY_DATE = "OFD/XML 出行日期 → PDF 内嵌 XML 出行日期 → PDF 出行日期 → PDF 开票日期"
  const val AMOUNT_CENTS = "OFD/XML 结构化金额 → PDF 内嵌 XML 金额 → PDF 大写金额 → PDF 数字印证"
  const val SELLER_PROJECT = "OFD/XML 优先 → PDF 内嵌 XML → PDF 文本兜底"
}
