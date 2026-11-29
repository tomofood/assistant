package com.example.assistant.invoice

/**
 * 数电票判定的唯一口径（README §4.5.1）。
 *
 * 「有 `parsedFrom`」不等于「OFD/XML 真的给出了数电字段」：部分 OFD 是纯视觉版，
 * 只有 `OFD.xml` + `Content.xml` + 图片，没有 `CustomData` / `CustomTag.xml`，
 * [InvoiceMetadataReader] 读出来全是 null。若仍按数电票处理，PDF 摘要会被整段跳过，
 * 五字段全空，`project` 还会被套上餐饮兜底（2026-11-29 滴滴样本）。
 *
 * 因此只有「有 OFD/XML、非铁路票、且号码或价税合计至少有一个」才算数电票；
 * 其余按类型 1 走 PDF 兜底。铁路票的销售方固定 `12306`，不在此列。
 */
object InvoiceFallback {
  fun isDigitalInvoice(
    parsedFrom: String?,
    seller: String?,
    invoiceNumber: String?,
    amountCents: Int?,
  ): Boolean =
    parsedFrom != null &&
      seller != InvoiceMetadataReader.RAILWAY_SELLER &&
      (invoiceNumber != null || amountCents != null)
}
