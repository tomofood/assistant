package com.example.assistant.reimbursement

import com.example.assistant.invoice.InvoicePreview
import java.time.LocalDate

/**
 * 报销统计的一行（README §4.11）。
 *
 * [key] 是身份键，来自 [InvoicePreview.reimbursementKey]（`no:` → `hash:` → `fn:`）；
 * [invoiceNumber] 与 [fileName] 不显示但必须保留，导出→导入靠它们恢复去重键。
 * 读不出的日期/项目/金额保持 null，**不填今天、不当 0、不写「未识别」占位**。
 *
 * @property category 种类；默认 [ReimbursementCategory.OTHER]，自定义项原文保留。
 * @property note 备注；默认空串。
 */
data class ReimbursementRecord(
  val key: String,
  val invoiceNumber: String?,
  val fileName: String,
  val date: LocalDate?,
  val project: String?,
  val amountCents: Int?,
  val category: String = ReimbursementCategory.OTHER,
  val note: String = "",
) {
  companion object {
    /** 一张发票 → 一行报销记录；所有字段只读 [InvoicePreview]，不重新解析。 */
    fun fromInvoice(invoice: InvoicePreview): ReimbursementRecord =
      ReimbursementRecord(
        key = invoice.reimbursementKey(),
        invoiceNumber =
          invoice.invoiceNumber?.takeIf {
            it.isNotBlank() && it != InvoicePreview.UNRECOGNIZED
          },
        fileName = invoice.fileName,
        date = invoice.displayDate,
        project = invoice.project?.takeIf { it.isNotBlank() },
        amountCents = invoice.amountCents,
        category = ReimbursementCategory.guess(invoice.project),
        note = "",
      )
  }
}
