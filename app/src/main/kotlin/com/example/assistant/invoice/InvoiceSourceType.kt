package com.example.assistant.invoice

/** 发票来源类型；类型 1/2/3 对应 PDF_ONLY / PDF_WITH_OFD / ZIP_WITH_PDF。 */
enum class InvoiceSourceType {
  PDF_ONLY,
  PDF_WITH_OFD,
  ZIP_WITH_PDF,
}
