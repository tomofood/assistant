package com.example.assistant.invoice

import java.io.File
import java.util.zip.ZipFile

data class DuplicateHashSkip(
  val uid: Long,
  val attachmentIndex: Int,
  val fileName: String,
  val contentHash: String,
  val containerFileName: String? = null,
)

/**
 * 分组结果。
 *
 * [warnings] 是需要人工看一眼的异常（丢弃、混排、哈希重复）；
 * [infos] 是按规则“正常忽略”的冗余元数据，不产票、不影响结果。
 */
data class InvoiceGroupResult(
  val invoices: List<InvoicePreview>,
  val duplicateSkips: List<DuplicateHashSkip>,
  val warnings: List<String>,
  val extractedZipCount: Int,
  val preservedZipCount: Int,
  val infos: List<String> = emptyList(),
)

/**
 * 把已下载附件按发票分组，并生成最终 `invoices/<PDF哈希>/` 目录。
 *
 * 三条类型定义见 AGENTS.md「发票附件分组规则」，本类只按文件名/容器结构分组，
 * 不解读 PDF、OFD/XML 内容，不算金额。
 *
 * 与上一版的差别：不再有“其他组合”分支。多个 PDF 一律按类型 1 逐个产票；
 * 顶层 PDF 与 ZIP 混排不再跳过，而是各按各的类型分别处理。
 */
class InvoiceGrouper(
  private val invoicesDir: File,
  private val extractedDir: File,
) {
  private data class Candidate(
    val uid: Long,
    val attachmentIndex: Int,
    val fileName: String,
    val file: File,
    val mailSubject: String? = null,
    val mailDate: java.time.LocalDate? = null,
  )

  private data class InvoiceGroup(
    val pdf: Candidate,
    val metadata: Candidate?,
    val sourceType: InvoiceSourceType,
  )

  private data class ExtractedZip(
    val files: List<Candidate>,
    val preserved: Boolean,
  )

  fun group(downloaded: List<DownloadedAttachment>): InvoiceGroupResult {
    val invoices = mutableListOf<InvoicePreview>()
    val duplicates = mutableListOf<DuplicateHashSkip>()
    val warnings = mutableListOf<String>()
    val infos = mutableListOf<String>()
    val seenHashes = mutableSetOf<String>()
    var extractedZipCount = 0
    var preservedZipCount = 0

    downloaded.groupBy { it.uid }.forEach { (uid, attachments) ->
      val pdfs = attachments.filter { isPdf(it.fileName) }.map { it.toCandidate() }
      val metadata = attachments.filter { isMetadata(it.fileName) }.map { it.toCandidate() }
      val zips = attachments.filter { isZip(it.fileName) }

      if (pdfs.isNotEmpty() && zips.isNotEmpty()) {
        warnings += "UID $uid 同一封邮件存在顶层 PDF 与 ZIP 混排，已按各自类型分别处理"
      }

      groupTopLevel(pdfs, metadata, uid, infos).forEach { group ->
        emit(
          pdf = group.pdf,
          metadata = group.metadata,
          sourceType = group.sourceType,
          uid = uid,
          attachmentIndex = group.pdf.attachmentIndex,
          containerFileName = null,
          invoices = invoices,
          duplicates = duplicates,
          seenHashes = seenHashes,
          warnings = warnings,
        )
      }

      zips.forEach { zip ->
        val extracted = extractZip(zip, warnings)
        if (extracted.preserved) {
          preservedZipCount++
          return@forEach
        }
        extractedZipCount++

        val zipPdfs = extracted.files.filter { isPdf(it.fileName) }
        val zipMetadata = extracted.files.filter { isMetadata(it.fileName) }

        if (zipPdfs.isEmpty()) {
          warnings += "ZIP ${zip.fileName} 内只有 XML 无 PDF，已丢弃"
          return@forEach
        }

        if (zipPdfs.size == 1) {
          val (chosen, rest) = pickMetadata(zipMetadata)
          rest.forEach { infos += "ZIP ${zip.fileName} 内多余的元数据未采用：${it.fileName}" }
          emit(
            pdf = zipPdfs.single(),
            metadata = chosen,
            sourceType =
              if (chosen != null) InvoiceSourceType.ZIP_WITH_PDF else InvoiceSourceType.PDF_ONLY,
            uid = uid,
            attachmentIndex = zip.attachmentIndex,
            containerFileName = zip.fileName,
            invoices = invoices,
            duplicates = duplicates,
            seenHashes = seenHashes,
            warnings = warnings,
          )
        } else {
          // 多个 PDF：无论有无 OFD/XML，一律按类型 1 逐个产票，元数据不采用。
          zipMetadata.forEach {
            infos += "ZIP ${zip.fileName} 内有多个 PDF，元数据 ${it.fileName} 未采用"
          }
          zipPdfs.forEach { pdf ->
            emit(
              pdf = pdf,
              metadata = null,
              sourceType = InvoiceSourceType.PDF_ONLY,
              uid = uid,
              attachmentIndex = zip.attachmentIndex,
              containerFileName = zip.fileName,
              invoices = invoices,
              duplicates = duplicates,
              seenHashes = seenHashes,
              warnings = warnings,
            )
          }
        }
      }
    }

    return InvoiceGroupResult(
      invoices = invoices,
      duplicateSkips = duplicates,
      warnings = warnings,
      extractedZipCount = extractedZipCount,
      preservedZipCount = preservedZipCount,
      infos = infos,
    )
  }

  /** 顶层附件：1 个 PDF 配元数据走类型 2，其余 PDF 一律类型 1。 */
  private fun groupTopLevel(
    pdfs: List<Candidate>,
    metadata: List<Candidate>,
    uid: Long,
    infos: MutableList<String>,
  ): List<InvoiceGroup> {
    if (pdfs.isEmpty()) {
      metadata.forEach { infos += "UID $uid 顶层元数据没有 PDF 可配对，已忽略：${it.fileName}" }
      return emptyList()
    }
    if (pdfs.size == 1) {
      val (chosen, rest) = pickMetadata(metadata)
      rest.forEach { infos += "UID $uid 多余的元数据未采用：${it.fileName}" }
      return listOf(
        InvoiceGroup(
          pdf = pdfs.single(),
          metadata = chosen,
          sourceType =
            if (chosen != null) InvoiceSourceType.PDF_WITH_OFD else InvoiceSourceType.PDF_ONLY,
        )
      )
    }
    metadata.forEach { infos += "UID $uid 顶层有多个 PDF，元数据 ${it.fileName} 未采用" }
    return pdfs.map {
      InvoiceGroup(pdf = it, metadata = null, sourceType = InvoiceSourceType.PDF_ONLY)
    }
  }

  /** parsedFrom 二选一：OFD 优先，XML 兜底；多个时取第一个。返回选中项与其余项。 */
  private fun pickMetadata(metadata: List<Candidate>): Pair<Candidate?, List<Candidate>> {
    if (metadata.isEmpty()) return null to emptyList()
    val ofdIndex = metadata.indexOfFirst { isOfd(it.fileName) }
    val xmlIndex = metadata.indexOfFirst { isXml(it.fileName) }
    val index = if (ofdIndex >= 0) ofdIndex else if (xmlIndex >= 0) xmlIndex else 0
    val chosen = metadata[index]
    return chosen to metadata.filterIndexed { i, _ -> i != index }
  }

  private fun emit(
    pdf: Candidate,
    metadata: Candidate?,
    sourceType: InvoiceSourceType,
    uid: Long,
    attachmentIndex: Int,
    containerFileName: String?,
    invoices: MutableList<InvoicePreview>,
    duplicates: MutableList<DuplicateHashSkip>,
    seenHashes: MutableSet<String>,
    warnings: MutableList<String>,
  ) {
    val hash =
      runCatching { pdf.file.sha256Prefix16() }
        .getOrElse { error ->
          warnings += "UID $uid 附件 ${pdf.fileName} 计算哈希失败：${error.javaClass.simpleName}"
          return
        }

    if (!seenHashes.add(hash)) {
      val where =
        if (containerFileName != null) "ZIP $containerFileName 内 ${pdf.fileName}" else pdf.fileName
      warnings += "PDF 哈希重复，跳过 UID $uid 附件 #$attachmentIndex $where（hash=$hash）"
      duplicates +=
        DuplicateHashSkip(
          uid = uid,
          attachmentIndex = attachmentIndex,
          fileName = pdf.fileName,
          contentHash = hash,
          containerFileName = containerFileName,
        )
      return
    }

    val invoiceDir = File(invoicesDir, hash).apply { mkdirs() }
    val pdfName = FileNameSanitizer.sanitize(pdf.fileName)
    runCatching { pdf.file.copyTo(File(invoiceDir, pdfName), overwrite = true) }
      .getOrElse { error ->
        warnings += "UID $uid 附件 ${pdf.fileName} 写入发票目录失败：${error.javaClass.simpleName}"
        seenHashes.remove(hash)
        return
      }

    val parsedFrom =
      metadata?.let { meta ->
        val metaName = FileNameSanitizer.sanitize(meta.fileName)
        val copied =
          runCatching { meta.file.copyTo(File(invoiceDir, metaName), overwrite = true) }
            .getOrNull()
        if (copied == null) {
          warnings += "UID $uid 的 OFD/XML ${meta.fileName} 写入发票目录失败"
          null
        } else {
          metaName
        }
      }

    invoices +=
      InvoicePreview(
        stableId = hash,
        contentHash = hash,
        fileName = pdf.fileName,
        sourceType = sourceType,
        parsedFrom = parsedFrom,
        mailSubject = pdf.mailSubject,
        mailDate = pdf.mailDate,
      )
  }

  private fun extractZip(zip: DownloadedAttachment, warnings: MutableList<String>): ExtractedZip {
    val zipHash =
      runCatching { zip.file.sha256Prefix16() }
        .getOrElse { error ->
          warnings += "ZIP ${zip.fileName} 计算哈希失败：${error.javaClass.simpleName}"
          return ExtractedZip(emptyList(), preserved = true)
        }
    val directory = File(extractedDir, zipHash).apply { mkdirs() }
    val files = mutableListOf<Candidate>()
    var targetEntryCount = 0

    try {
      ZipFile(zip.file).use { archive ->
        val usedNames = mutableSetOf<String>()
        archive.entries().asSequence().forEach { entry ->
          if (entry.isDirectory) return@forEach
          val rawName = entry.name.replace('\\', '/').substringAfterLast('/')
          if (rawName.isBlank()) return@forEach
          val extension = extension(rawName)
          if (extension != "pdf" && extension != "ofd" && extension != "xml") return@forEach

          targetEntryCount++
          val safeName = FileNameSanitizer.sanitize(rawName)
          if (!usedNames.add(safeName)) {
            warnings += "ZIP ${zip.fileName} 内同名条目 ${rawName} 取第一份"
            return@forEach
          }
          val target = File(directory, safeName)
          val complete = target.isFile && entry.size >= 0L && target.length() == entry.size
          if (!complete) {
            target.delete()
            archive.getInputStream(entry).use { input ->
              target.outputStream().use { output -> input.copyTo(output) }
            }
          }
          files +=
            Candidate(
              uid = zip.uid,
              attachmentIndex = zip.attachmentIndex,
              fileName = rawName,
              file = target,
              mailSubject = zip.mailSubject,
              mailDate = zip.mailDate,
            )
        }
      }
    } catch (error: Exception) {
      warnings += "ZIP ${zip.fileName} 解压失败（损坏/加密？）：${error.javaClass.simpleName}"
      directory.deleteRecursively()
      directory.mkdirs()
      preserveZip(zip, directory, warnings)
      return ExtractedZip(emptyList(), preserved = true)
    }

    if (targetEntryCount == 0) {
      warnings += "ZIP ${zip.fileName} 中没有 .pdf/.ofd/.xml，原样保留"
      preserveZip(zip, directory, warnings)
      return ExtractedZip(emptyList(), preserved = true)
    }

    return ExtractedZip(files, preserved = false)
  }

  private fun preserveZip(zip: DownloadedAttachment, directory: File, warnings: MutableList<String>) {
    val target = File(directory, FileNameSanitizer.sanitize(zip.fileName))
    runCatching {
      if (!target.exists()) zip.file.copyTo(target)
    }.onFailure {
      warnings += "ZIP ${zip.fileName} 保留失败：${it.javaClass.simpleName}"
    }
  }

  private fun DownloadedAttachment.toCandidate() =
    Candidate(
      uid = uid,
      attachmentIndex = attachmentIndex,
      fileName = fileName,
      file = file,
      mailSubject = mailSubject,
      mailDate = mailDate,
    )

  private fun extension(fileName: String): String =
    fileName.substringAfterLast('.', "").lowercase()

  private fun isPdf(fileName: String): Boolean = extension(fileName) == "pdf"

  private fun isOfd(fileName: String): Boolean = extension(fileName) == "ofd"

  private fun isXml(fileName: String): Boolean = extension(fileName) == "xml"

  private fun isMetadata(fileName: String): Boolean = isOfd(fileName) || isXml(fileName)

  private fun isZip(fileName: String): Boolean = extension(fileName) == "zip"
}
