package com.example.assistant.invoice

import android.util.Log
import java.io.File

/**
 * 发票五字段解析：OFD/XML 优先、PDF 兜底，12306 内嵌 XML 只补 null。
 *
 * 只做纯解析与裁决，不碰 IMAP、不读写下载目录以外的文件；日志 tag 固定为
 * [TAG]，便于与 [com.example.assistant.mail.InvoiceScanner] 的流程日志区分。
 */
class InvoiceFieldResolver(
  private val invoicesDir: File,
  private val pdfTextExtractor: PdfTextExtractor,
  private val metadataReader: InvoiceMetadataReader = InvoiceMetadataReader(),
  private val summaryParser: InvoiceSummaryParser = InvoiceSummaryParser(),
  private val numberParser: InvoiceNumberParser = InvoiceNumberParser(summaryParser),
) {
  fun parseMetadata(previews: List<InvoicePreview>): List<InvoicePreview> {
    val parsed = previews.map { preview ->
      val parsedFrom = preview.parsedFrom
      if (parsedFrom == null) return@map preview

      val invoiceDir = File(invoicesDir, preview.stableId)
      val metadata = metadataReader.read(invoiceDir, parsedFrom)
      if (metadata == null) {
        Log.w(
          TAG,
          "metadata failed stableId=${preview.stableId} file=${preview.fileName} parsedFrom=$parsedFrom",
        )
        return@map preview
      }

      Log.i(
        TAG,
        "metadata stableId=${preview.stableId} type=${preview.sourceType} " +
          "parsedFrom=$parsedFrom ${metadata.describe()}",
      )
      preview.copy(
        invoiceNumber = metadata.invoiceNumber,
        displayDate = metadata.displayDate,
        amountCents = metadata.amountCents,
        seller = metadata.seller,
        project = metadata.project,
      )
    }

    Log.i(
      TAG,
      "metadata done total=${parsed.size} skipped=${parsed.count { it.parsedFrom == null }} " +
        "withNumber=${parsed.count { it.invoiceNumber != null }} " +
        "withDate=${parsed.count { it.displayDate != null }} " +
        "withAmount=${parsed.count { it.amountCents != null }} " +
        "withSeller=${parsed.count { it.seller != null }} " +
        "withProject=${parsed.count { it.project != null }}",
    )
    return parsed
  }

  /**
   * 从 PDF 文本补字段，**OFD/XML 优先、PDF 兜底**：
   * - **类型 1**（`parsedFrom == null`）：`invoiceNumber` 走 [InvoiceNumberParser] 的优先级
   *   （文件名 20 位数字 → PDF 全文唯一 20 位数字 → null），`amountCents` 走
   *   [InvoiceSummaryParser.parse] 的三层裁决（大写为主、数字印证），`displayDate` 取 PDF
   *   **开票日期**；出行日期优先只在 OFD/XML 分支实现；
   * - **有 `parsedFrom`**：OFD/XML 已读到的字段**不覆盖**，只补仍为 null 的字段；
   *   号码仍按文件名 → PDF 唯一 20 位数字；铁路票的 `project` 已由 XBRL 拼成「车票：A-B」，不覆盖。
   *
   * 纯视觉 OFD（只有页面/图片，`CustomData` 与 `CustomTag.xml` 都没有）读出来全 null，
   * 由 [InvoiceFallback.isDigitalInvoice] 判为「不是数电票」，按类型 1 走 PDF，避免五字段全空。
   *
   * PDF 打不开或文本为空时保留原字段并记 warning，不抛异常。
   */
  fun parsePdf(previews: List<InvoicePreview>): List<InvoicePreview> {
    var type1 = 0
    var cmapUpper = 0
    var upper = 0
    var digits = 0
    var fallback = 0
    var embeddedAmount = 0
    var unresolved = 0
    var numberFromName = 0
    var numberFromText = 0
    var numberEmbedded = 0
    var numberNull = 0
    var dropped = 0

    val result =
      previews.mapNotNull { preview ->
        val file = File(File(invoicesDir, preview.stableId), preview.fileName)
        val pdf =
          runCatching { if (file.isFile) pdfTextExtractor.extract(file) else null }.getOrNull()
        val text = pdf?.text
        val isType1 = preview.parsedFrom == null
        val digitalInvoice =
          InvoiceFallback.isDigitalInvoice(
            parsedFrom = preview.parsedFrom,
            seller = preview.seller,
            invoiceNumber = preview.invoiceNumber,
            amountCents = preview.amountCents,
          )
        // PDF 内嵌 XML（12306 铁路票）优先于票面文本；有 OFD/XML 时不走这条。
        val embedded = if (isType1) readEmbeddedMetadata(pdf?.embeddedFiles.orEmpty()) else null
        val base = applyEmbeddedMetadata(preview, embedded)
        if (text.isNullOrBlank()) {
          if (isType1 && base.amountCents == null) unresolved++
          Log.w(
            TAG,
            "pdf failed stableId=${preview.stableId} type=${preview.sourceType} " +
              "file=${preview.fileName} exists=${file.isFile} embedded=${embedded != null}",
          )
          // PDF 读不出时仍按销售方/文件名补餐饮票的项目，避免本可识别的票落到「未识别」。
          // digitalInvoice 固定 false：数电票的既有行为（PDF 读不出就留 null）不在这里改。
          val fallbackProject =
            if (base.project == null) {
              summaryParser.resolveProject(
                pdfText = null,
                digitalInvoice = false,
                seller = base.seller,
                fileName = base.fileName,
              )
            } else {
              null
            }
          return@mapNotNull if (fallbackProject != null) base.copy(project = fallbackProject)
          else base
        }

        // 完全依赖 PDF 文本的票（类型 1，或 OFD 读不出字段的纯视觉 OFD）先判一次
        // “像不像发票”：工行「历史明细」这类 PDF 也走类型 1，不能让它变成一张假票。
        if ((isType1 || !digitalInvoice) && !InvoiceDocumentText.shouldKeep(text)) {
          dropped++
          Log.w(
            TAG,
            "pdf 不像发票，已忽略 stableId=${preview.stableId} type=${preview.sourceType} " +
              "file=${preview.fileName} chars=${text.length}",
          )
          return@mapNotNull null
        }

        val summary = summaryParser.parse(text, pdf.variants)
        // 号码：OFD/XML 或内嵌 XML 已给出就不再用 PDF；否则走文件名 → PDF 唯一 20 位。
        val number =
          if (base.invoiceNumber == null) numberParser.parse(base.fileName, text) else null
        val seller = base.seller ?: summary?.seller
        val project =
          base.project
            ?: summaryParser.resolveProject(
              pdfText = text,
              digitalInvoice = digitalInvoice,
              seller = seller,
              fileName = base.fileName,
            )

        val updated =
          base.copy(
            invoiceNumber = base.invoiceNumber ?: number?.invoiceNumber,
            amountCents = base.amountCents ?: summary?.amountCents,
            amountSource = base.amountSource ?: summary?.amountSource,
            displayDate = base.displayDate ?: summary?.displayDate,
            project = project,
            seller = seller,
            sellerSource =
              if (base.seller == null && summary?.seller != null) summary.sellerSource
              else base.sellerSource,
          )

        if (isType1) {
          type1++
          when {
            updated.amountCents == null -> unresolved++
            embedded?.amountCents != null -> embeddedAmount++
            else ->
              when (summary?.amountSource) {
                AmountSource.CMAP_UPPER -> cmapUpper++
                AmountSource.UPPER -> upper++
                AmountSource.DIGITS -> digits++
                AmountSource.FALLBACK -> fallback++
                // MANUAL 只由打包前的编辑产生，扫描阶段不可能出现。
                AmountSource.MANUAL -> Unit
                null -> unresolved++
              }
          }
          when {
            embedded?.invoiceNumber != null -> numberEmbedded++
            number?.source == InvoiceNumberSource.FILE_NAME -> numberFromName++
            number?.source == InvoiceNumberSource.PDF_TEXT -> numberFromText++
            else -> numberNull++
          }
          number?.warnings?.forEach {
            Log.w(TAG, "pdf number warn stableId=${preview.stableId}: $it")
          }
        }

        Log.i(
          TAG,
          "pdf stableId=${preview.stableId} type=${preview.sourceType} file=${preview.fileName} " +
            "embedded=${embedded != null} number=${updated.invoiceNumber} " +
            "numberSource=${if (embedded?.invoiceNumber != null) "PDF_EMBEDDED" else number?.source} " +
            "amount=${updated.amountCents} " +
            "source=${if (embedded?.amountCents != null) "PDF_EMBEDDED" else summary?.amountSource} " +
            "candidates=${summary?.amountCandidates ?: emptyList<Int>()} " +
            "date=${updated.displayDate} project=${updated.project} " +
            "seller=${updated.seller} sellerSource=${updated.sellerSource} " +
            "cmap=${summary?.cmapReadings?.joinToString { "${it.fontName}[u=${it.uppers} f=${it.figures}]" } ?: "-"}",
        )
        summary?.warnings?.forEach { Log.w(TAG, "pdf warn stableId=${preview.stableId}: $it") }
        updated
      }

    Log.i(
      TAG,
      "pdf done total=${result.size} dropped=$dropped type1=$type1 amountCmap=$cmapUpper " +
        "amountUpper=$upper amountDigits=$digits " +
        "amountFallback=$fallback amountEmbedded=$embeddedAmount amountNull=$unresolved " +
        "numberFileName=$numberFromName numberPdfText=$numberFromText " +
        "numberEmbedded=$numberEmbedded numberNull=$numberNull " +
        "withNumber=${result.count { it.invoiceNumber != null }} " +
        "withProject=${result.count { it.project != null }} " +
        "withAmount=${result.count { it.amountCents != null }} " +
        "withSellerPdf=${result.count { it.sellerSource == SellerSource.PDF }} " +
        "withSellerEmbedded=${result.count { it.sellerSource == SellerSource.PDF_EMBEDDED }}",
    )
    return result
  }

  /**
   * 从 PDF 内嵌文件里找铁路 XML（12306 的 `rai_issuer_*.xml`）。
   *
   * 只认 `rai_issuer_*.xml`；其他内嵌 XML 不猜，交给 PDF 文本兜底。
   */
  private fun readEmbeddedMetadata(files: List<PdfEmbeddedFile>): InvoiceMetadata? {
    if (files.isEmpty()) return null
    val candidates =
      files.filter { file ->
        file.name.endsWith(".xml", ignoreCase = true) &&
          file.name.substringAfterLast('/').startsWith("rai_issuer", ignoreCase = true)
      }
    if (candidates.size != 1) {
      if (candidates.size > 1) {
        Log.w(
          TAG,
          "pdf 内嵌 XML 有 ${candidates.size} 个，无法确定，跳过：${candidates.map { it.name }}",
        )
      }
      return null
    }
    val file = candidates[0]
    return metadataReader.readEmbeddedXml("pdf-embedded:${file.name}", file.bytes)?.also { metadata ->
      Log.i(
        TAG,
        "pdf embedded ${file.name} ${metadata.describe()} sources=${metadata.sources.values}",
      )
    }
  }

  /** 内嵌 XML 只补 null，不覆盖已有字段（OFD/XML 优先）。 */
  private fun applyEmbeddedMetadata(
    preview: InvoicePreview,
    metadata: InvoiceMetadata?,
  ): InvoicePreview {
    if (metadata == null) return preview
    return preview.copy(
      invoiceNumber = preview.invoiceNumber ?: metadata.invoiceNumber,
      displayDate = preview.displayDate ?: metadata.displayDate,
      amountCents = preview.amountCents ?: metadata.amountCents,
      seller = preview.seller ?: metadata.seller,
      project = preview.project ?: metadata.project,
      sellerSource =
        if (preview.seller == null && metadata.seller != null) SellerSource.PDF_EMBEDDED
        else preview.sellerSource,
    )
  }

  private companion object {
    const val TAG = "InvoiceFieldResolver"
  }
}
