package com.example.assistant.mail

import android.content.Context
import com.example.assistant.invoice.AttachmentFileName
import com.example.assistant.invoice.DownloadedAttachment
import com.example.assistant.invoice.FileNameSanitizer
import com.example.assistant.invoice.InvoiceFieldResolver
import com.example.assistant.invoice.InvoiceGrouper
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.PdfTextExtractor
import java.io.File

/** 暂存后的一张可发送发票：预览来自现有分组/解析，附件是这张票的 PDF 与配对元数据。 */
internal data class LocalInvoiceItem(
  val preview: InvoicePreview,
  val mail: LocalInvoiceMail,
  val sizeBytes: Long,
)

/** 本地预检结果；[notices] 包括被拒绝/忽略的原因，不产票。 */
internal data class LocalInvoicePlan(
  val items: List<LocalInvoiceItem>,
  val notices: List<String>,
)

/**
 * 本地文件没有邮件信封，按“去扩展名同名（忽略大小写）”把 PDF 与 OFD/XML 归为同一组，
 * 让 [InvoiceGrouper] 按同一 uid 配对；ZIP 与不同名文件各自独立成组，不猜。
 */
internal object LocalImportInputGrouper {
  private val PAIRABLE_EXTENSIONS = setOf("pdf", "ofd", "xml")

  fun group(inputs: List<LocalStagedFile>): List<List<LocalStagedFile>> {
    val buckets = LinkedHashMap<String, MutableList<LocalStagedFile>>()
    inputs.forEachIndexed { index, input ->
      val extension = AttachmentFileName.extension(input.fileName).lowercase()
      val key =
        if (extension in PAIRABLE_EXTENSIONS) "stem:" + stemOf(input.fileName)
        else "single:$index"
      buckets.getOrPut(key) { mutableListOf() } += input
    }
    return buckets.values.toList()
  }

  private fun stemOf(fileName: String): String {
    val dot = fileName.lastIndexOf('.')
    return (if (dot > 0) fileName.substring(0, dot) else fileName).lowercase()
  }
}

/**
 * 只在独立暂存目录里复用现有分组与字段解析，不写当前发票列表、Room 或报销统计。
 *
 * 非发票 PDF 由 [InvoiceFieldResolver] 的现有口径拦截；它返回的列表少了哪些 stableId，
 * 这里补成提示，避免用户不知道文件为何没被发送。
 */
internal class LocalInvoiceProcessor(context: Context) {
  private val appContext = context.applicationContext

  fun plan(sessionDir: File, inputs: List<LocalStagedFile>): LocalInvoicePlan {
    val invoicesDir = File(sessionDir, "invoices")
    val extractedDir = File(sessionDir, "extracted")
    val grouper = InvoiceGrouper(invoicesDir, extractedDir)
    val downloaded = mutableListOf<DownloadedAttachment>()
    LocalImportInputGrouper.group(inputs).forEachIndexed { groupIndex, group ->
      group.forEachIndexed { memberIndex, input ->
        downloaded +=
          DownloadedAttachment(
            uid = (groupIndex + 1).toLong(),
            attachmentIndex = memberIndex,
            fileName = input.fileName,
            file = input.file,
            contentHash = "",
            sizeBytes = input.sizeBytes,
          )
      }
    }
    val grouped = grouper.group(downloaded)
    val notices = mutableListOf<String>()
    notices += grouped.warnings
    notices += grouped.infos

    val resolver = InvoiceFieldResolver(invoicesDir, PdfTextExtractor(appContext))
    val withMetadata = resolver.parseMetadata(grouped.invoices)
    val parsed = resolver.parsePdf(withMetadata)
    val parsedIds = parsed.map { it.stableId }.toSet()
    withMetadata
      .filter { it.stableId !in parsedIds }
      .forEach { dropped -> notices += "${dropped.fileName}：不像发票，已忽略" }

    val items =
      parsed.mapNotNull { preview ->
        val invoiceDir = File(invoicesDir, preview.stableId)
        val pdfFile = File(invoiceDir, FileNameSanitizer.sanitize(preview.fileName))
        if (!pdfFile.isFile) {
          notices += "${preview.fileName}：暂存文件缺失，未加入待发送"
          return@mapNotNull null
        }
        val attachments = mutableListOf<LocalMailAttachment>()
        attachments += LocalMailAttachment(preview.fileName, pdfFile)
        preview.parsedFrom?.let { metaName ->
          val metaFile = File(invoiceDir, metaName)
          if (metaFile.isFile) {
            attachments += LocalMailAttachment(metaName, metaFile)
          } else {
            notices += "${preview.fileName}：配对元数据缺失，仅发送 PDF"
          }
        }
        val sizeBytes = attachments.sumOf { it.file.length() }
        val mail =
          LocalInvoiceMail(
            invoiceFileName = preview.fileName,
            invoiceNumber = preview.invoiceNumber,
            attachments = attachments,
          )
        LocalInvoiceItem(preview = preview, mail = mail, sizeBytes = sizeBytes)
      }
    return LocalInvoicePlan(items = items, notices = notices)
  }
}