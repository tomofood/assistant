package com.example.assistant.reimbursement

import com.example.assistant.invoice.InvoicePreview

/**
 * 把一次分享确认的发票转换成报销行（README §4.11）。
 *
 * 纯内存转换，不写 Room/文件。按 [ReimbursementRecord.key] 去重：**同 key 只保留第一条**，
 * 后面的静默丢弃（同一张票分享两次只进一行）。号码缺失时 key 仍由
 * [InvoicePreview.reimbursementKey] 的 `hash:` / `fn:` 兜底，不会出现空 key。
 */
fun importSharedInvoices(invoices: List<InvoicePreview>): List<ReimbursementRecord> {
  val seen = HashSet<String>(invoices.size)
  val records = ArrayList<ReimbursementRecord>(invoices.size)
  invoices.forEach { invoice ->
    val record = ReimbursementRecord.fromInvoice(invoice)
    if (seen.add(record.key)) records += record
  }
  return records
}
