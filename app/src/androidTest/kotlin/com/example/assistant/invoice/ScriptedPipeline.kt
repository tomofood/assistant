package com.example.assistant.invoice

import android.util.Log
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.mail.ReadCancellation

/**
 * 真机诊断共用的脚本流程：扫描 → 强制补全（行程报销单放弃，其余补销售方保存）→ 返回保留票。
 *
 * 只给 androidTest 用；不写业务代码，避免诊断入口各自复制一份补全脚本。
 */
internal object ScriptedPipeline {
  suspend fun scanAndComplete(
    scanner: InvoiceScanner,
    limit: Int,
    range: InvoiceScanRange,
  ): List<InvoicePreview> {
    scanner.beginRun()
    val cancellation = ReadCancellation()
    val uids = scanner.fetchRecentMessages(limit = limit, range = range, cancellation = cancellation)
    val previews = scanner.uidFetchMessages(uids, cancellation).previews
    val downloaded = scanner.downloadAttachments(previews, cancellation)
    val group = scanner.groupAttachments(downloaded)
    val invoices = scanner.parsePdf(scanner.parseMetadata(group.invoices))

    val session = InvoiceEditSession(invoices)
    while (true) {
      val next = session.nextPending() ?: break
      Log.i(TAG, "dialog file=${next.fileName} missing=${next.missingFields().map { it.label }}")
      if (next.fileName.contains("行程报销单")) {
        session.abandon(next.stableId)
        Log.i(TAG, "decision=ABANDON file=${next.fileName}")
        continue
      }
      val seller = next.seller ?: sellerFor(next)
      val outcome =
        session.save(
          next.stableId,
          InvoiceEditDraft(
            invoiceNumber = next.invoiceNumber,
            displayDate = next.displayDate,
            project = next.project,
            amountCents = next.amountCents,
            seller = seller,
          ),
        )
      check(outcome is InvoiceSaveOutcome.Applied) { "保存失败：$outcome" }
      Log.i(TAG, "decision=SAVE file=${next.fileName} seller=$seller")
    }
    val rows = session.retained
    Log.i(TAG, "scan invoices=${invoices.size} retained=${rows.size} abandoned=${session.abandoned.size}")
    return rows
  }

  private fun sellerFor(invoice: InvoicePreview): String =
    when {
      invoice.fileName.contains("红谷滩") -> "红谷滩区宴归珍瓦罐汤店"
      invoice.fileName.contains("圣坤达") -> "江西圣坤达科技有限公司"
      invoice.fileName.contains("dzfp") || invoice.fileName.contains("南铁") ->
        "江西南铁商务旅行服务有限公司"
      else -> "滴滴出行科技有限公司"
    }

  private const val TAG = "ScriptedPipeline"
}
