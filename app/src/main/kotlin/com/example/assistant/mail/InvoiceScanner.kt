package com.example.assistant.mail

import android.content.Context
import android.util.Log
import com.example.assistant.invoice.AttachmentFileName
import com.example.assistant.invoice.AmountSource
import com.example.assistant.invoice.DownloadedAttachment
import com.example.assistant.invoice.FileNameSanitizer
import com.example.assistant.invoice.InvoiceFallback
import com.example.assistant.invoice.InvoiceGroupResult
import com.example.assistant.invoice.InvoiceGrouper
import com.example.assistant.invoice.InvoiceMetadata
import com.example.assistant.invoice.InvoiceMetadataReader
import com.example.assistant.invoice.InvoiceNumberParser
import com.example.assistant.invoice.InvoiceNumberSource
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.invoice.InvoiceSummaryParser
import com.example.assistant.invoice.PdfEmbeddedFile
import com.example.assistant.invoice.PdfTextExtractor
import com.example.assistant.invoice.SellerSource
import com.example.assistant.invoice.sha256Prefix16
import com.example.assistant.security.createImapCredentialStore
import com.example.assistant.security.maskEmail
import jakarta.mail.AuthenticationFailedException
import jakarta.mail.FetchProfile
import jakarta.mail.Folder
import jakarta.mail.FolderClosedException
import jakarta.mail.Message
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.Store
import jakarta.mail.UIDFolder
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Properties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.angus.mail.imap.IMAPFolder

/**
 * 发票邮件的两阶段 IMAP 扫描、附件下载与分组骨架。
 *
 * 第一阶段 [fetchRecentMessages]：只取最近 N 封的 UID / FLAGS / HEADER，
 * 按时间范围筛出候选 UID；第二阶段 [uidFetchMessages]：只对候选 UID 取
 * `BODY.PEEK[]` 全文，枚举 .pdf/.zip/.ofd/.xml 附件名。
 *
 * [downloadAttachments] 下载第二阶段命中的附件；[groupAttachments] 再按
 * PDF/OFD/XML/ZIP 结构分组为发票；[parseMetadata] 只从 `parsedFrom` 的 OFD/XML
 * 读结构化字段；[parsePdf] 按「OFD/XML 优先、PDF 兜底」补齐仍为 null 的字段
 * （类型 1 全部从 PDF 取，纯视觉 OFD 也走这条）。
 *
 * 约束：
 * - 全程 READ_ONLY + BODY.PEEK，不把邮件标已读；
 * - 第一阶段不按附件类型过滤（TODO），避免因筛错而漏票；
 * - 取标题/日期失败时保留候选（fail-open）。
 */
class InvoiceScanner internal constructor(
  private val credentials: suspend () -> ImapCredentials?,
  private val filesDir: File,
  private val today: () -> LocalDate = { LocalDate.now() },
  private val retryPolicy: RetryPolicy = RetryPolicy(),
  context: Context? = null,
) {
  private val workspace = DownloadWorkspace(filesDir)
  private val grouper = InvoiceGrouper(workspace.invoicesDir, workspace.extractedDir)
  private val metadataReader = InvoiceMetadataReader()
  private val summaryParser = InvoiceSummaryParser()
  private val numberParser = InvoiceNumberParser(summaryParser)

  /** PDFBox 的 CMap 资源要先 `init`，所以必须带 Context；null 时只用于不解析 PDF 的路径。 */
  private val pdfTextExtractor = PdfTextExtractor(context)

  /** 最终发票目录 `invoices/`（含隐藏的 `.downloads` 暂存）。 */
  val invoicesDir: File
    get() = workspace.invoicesDir

  /** ZIP 解压目录 `extracted/`。 */
  val extractedDir: File
    get() = workspace.extractedDir

  /** 每次新扫描/新分享批次开始时调用；清空 invoices/extracted/archives。 */
  fun beginRun() {
    workspace.beginRun()
    Log.i(TAG, "beginRun cleared invoices/extracted/archives")
  }

  /**
   * 本轮结束：删 `invoices/` 与 `extracted/` 运行期暂存。
   *
   * `archives/` 由 [ArchiveRetention] 决定（成功 90 秒、失败保留、取消立即），
   * 统计模块的 `exports/` 永不触碰。
   */
  fun endRun() {
    workspace.endRun()
    Log.i(TAG, "endRun cleared invoices/extracted")
  }

  /** 用户主动清理临时文件；返回释放的字节数。见 [DownloadWorkspace.clearTemporaryFiles]。 */
  fun clearTemporaryFiles(): Long = workspace.clearTemporaryFiles()

  /** 分组并生成最终 `invoices/<PDF哈希>/`；warning 与 info 分别落到对应日志级别。 */
  fun groupAttachments(downloaded: List<DownloadedAttachment>): InvoiceGroupResult {
    val result = grouper.group(downloaded)
    result.warnings.forEach { Log.w(TAG, "group warning: $it") }
    result.infos.forEach { Log.i(TAG, "group info: $it") }
    Log.i(
      TAG,
      "group invoices=${result.invoices.size} warnings=${result.warnings.size} " +
        "infos=${result.infos.size} extractedZips=${result.extractedZipCount}",
    )
    return result
  }

  /**
   * 从每张发票的 `parsedFrom` 读 OFD/XML 字段并回填。
   *
   * 类型 1（`parsedFrom == null`）直接跳过；结构不可读时保留空字段并记 warning，
   * 不抛异常。读不到的字段留给 [parsePdf] 用 PDF 兜底，这里不做二次猜测。
   * 逐字段来源由 [InvoiceMetadataReader] 记在 `sources`。
   */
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

    val result =
      previews.map { preview ->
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
          return@map if (fallbackProject != null) base.copy(project = fallbackProject) else base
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
      "pdf done total=${result.size} type1=$type1 amountCmap=$cmapUpper " +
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

  /**
   * 第一阶段：只拉最近 [limit] 封邮件的头部，返回时间范围内的候选 UID。
   *
   * 实际 FETCH 项为 `UID FLAGS BODY.PEEK[HEADER]`（Angus 的 HEADERS profile）。
   */
  suspend fun fetchRecentMessages(
    limit: Int,
    range: InvoiceScanRange = InvoiceScanRange.All,
    cancellation: ReadCancellation = ReadCancellation(),
  ): List<Long> =
    withContext(Dispatchers.IO) {
      require(limit > 0) { "limit 必须大于 0" }
      val account = credentials() ?: throw IllegalStateException("IMAP 凭据未配置")

      val session = createSession()
      val store = session.getStore("imaps")
      val cancelRegistration = cancellation.onCancel { runCatching { store.close() } }
      var folder: Folder? = null

      try {
        retryOnce(cancellation) {
          store.connect(HOST, PORT, account.user, account.authCode)
        }
        Log.i(TAG, "connected host=$HOST port=$PORT user=${maskEmail(account.user)}")

        folder = store.getFolder("INBOX")
        folder.open(Folder.READ_ONLY)
        val total = folder.messageCount
        if (total == 0) return@withContext emptyList()

        val start = maxOf(1, total - limit + 1)
        val messages: Array<Message> = folder.getMessages(start, total)
        val imapFolder = folder as IMAPFolder
        val headerProfile =
          FetchProfile().apply {
            add(FetchProfile.Item.FLAGS)
            add(UIDFolder.FetchProfileItem.UID)
            add(IMAPFolder.FetchProfileItem.HEADERS)
          }
        fetchWithProfile(imapFolder, messages, headerProfile, cancellation)

        val uidFolder = folder as UIDFolder
        val todayDate = today()
        val candidates =
          messages
            .mapNotNull { message ->
              cancellation.throwIfCancelled()

              val uid =
                runCatching { uidFolder.getUID(message) }.getOrNull()
              if (uid == null || uid <= 0L) {
                Log.w(TAG, "UID 读取失败，无法进入第二阶段，跳过")
                return@mapNotNull null
              }

              // 标题本轮不参与筛选；解析失败只记日志，绝不影响候选。
              runCatching { message.subject }
                .onFailure { Log.w(TAG, "uid=$uid 标题解析失败，保留候选") }

              if (!matchesRange(message, uid, range, todayDate)) return@mapNotNull null
              uid
            }
            .distinct()

        Log.i(
          TAG,
          "phase1 total=$total start=$start limit=$limit fetched=${messages.size} " +
            "range=$range candidates=${candidates.size}",
        )
        candidates
      } finally {
        cancelRegistration.close()
        runCatching { if (folder?.isOpen == true) folder.close(false) }
        runCatching { store.close() }
      }
    }

  /**
   * 第二阶段：逐个 UID 拉 `UID FLAGS BODY.PEEK[]`，枚举 .pdf/.zip/.ofd/.xml 附件。
   *
   * 每个 UID 前都经 [ImapSession.ensureInboxSelected]（folder 被关就地重连 + 重新 SELECT）；
   * 抛 [FolderClosedException] 时关掉 session，换新 session 重试该 UID **一次**，仍失败记
   * warning 并继续下一封。不再一次 FETCH 全部邮件：QQ IMAP 约每 60 秒关一次 folder，整段
   * FETCH 会静默返回 `attachments=0`。
   *
   * 返回的 [InvoicePreview] 只有 stableId / fileName 有值；contentHash 为空占位，等下载环节
   * 计算；stableId 先用“UID:附件索引”占位。
   */
  suspend fun uidFetchMessages(
    uids: List<Long>,
    cancellation: ReadCancellation = ReadCancellation(),
  ): List<InvoicePreview> =
    withContext(Dispatchers.IO) {
      val targets = uids.filter { it > 0L }.distinct()
      if (targets.isEmpty()) return@withContext emptyList()
      val account = credentials() ?: throw IllegalStateException("IMAP 凭据未配置")

      val session = ImapSession(account, cancellation, retryPolicy)
      val cancelRegistration = cancellation.onCancel { session.close() }
      try {
        val attachments = mutableListOf<InvoicePreview>()
        targets.forEach { uid ->
          cancellation.throwIfCancelled()
          attachments += fetchAttachmentsForUid(session, uid, cancellation)
        }
        Log.i(TAG, "phase2 requested=${targets.size} attachments=${attachments.size}")
        attachments
      } finally {
        cancelRegistration.close()
        session.close()
      }
    }

  /** 单个 UID 的附件枚举：folder 关闭时换新 session 重试一次。 */
  private suspend fun fetchAttachmentsForUid(
    session: ImapSession,
    uid: Long,
    cancellation: ReadCancellation,
  ): List<InvoicePreview> {
    try {
      return fetchAttachmentsOnce(session, uid, cancellation)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (closed: FolderClosedException) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(TAG, "phase2 uid=$uid folder 已关闭，重连后重试一次：${closed.message}")
      session.close()
      return try {
        val found = fetchAttachmentsOnce(session, uid, cancellation)
        Log.i(TAG, "phase2 uid=$uid 重试成功 attachments=${found.size}")
        found
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (cancellation.isCancelled) throw ReadCancelledException()
        Log.w(
          TAG,
          "phase2 uid=$uid 重试仍失败，跳过：${error.javaClass.simpleName}: ${error.message}",
        )
        emptyList<InvoicePreview>()
      }
    } catch (error: Exception) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(
        TAG,
        "phase2 uid=$uid 附件枚举失败，跳过：${error.javaClass.simpleName}: ${error.message}",
      )
      return emptyList()
    }
  }

  /** 重新选 INBOX → 只取这一封 → 枚举附件；folder 关闭由 [fetchAttachmentsForUid] 重试。 */
  private suspend fun fetchAttachmentsOnce(
    session: ImapSession,
    uid: Long,
    cancellation: ReadCancellation,
  ): List<InvoicePreview> {
    cancellation.throwIfCancelled()
    val folder = session.ensureInboxSelected()
    val message =
      folder.getMessagesByUID(longArrayOf(uid)).filterNotNull().firstOrNull()
        ?: run {
          Log.w(TAG, "phase2 找不到 uid=$uid")
          return emptyList()
        }
    val messageProfile =
      FetchProfile().apply {
        add(FetchProfile.Item.FLAGS)
        add(UIDFolder.FetchProfileItem.UID)
        add(IMAPFolder.FetchProfileItem.MESSAGE)
      }
    fetchWithProfile(folder, arrayOf(message), messageProfile, cancellation)
    val found = collectAttachments(message, uid)
    if (found.isNotEmpty()) {
      Log.i(TAG, "phase2 uid=$uid attachments=${found.size} files=${found.map { it.fileName }}")
    } else {
      Log.i(TAG, "phase2 uid=$uid attachments=0（结构里没有目标附件）")
    }
    return found
  }

  /**
   * 下载第二阶段命中的附件。
   *
   * 按 [DOWNLOAD_BATCH_SIZE] 个 UID 分批：每批先 [ImapSession.ensureInboxSelected]（folder 被
   * 服务端关掉就地重连并重新 SELECT），再一次性 `getMessagesByUID` + `BODY.PEEK[]`，然后
   * 逐个 UID 落盘。**不再一次 FETCH 全部邮件**：长扫描中 folder 被关时，后面所有消息都会
   * 失效（真机表现：`download total=40` 而不是 45）；分批把失效范围限制在当前批。
   *
   * 批内任一步抛 [FolderClosedException] / [AttachmentStructureEmptyException] → 关掉
   * session，本批已完成的保留，剩余 UID 逐个用新 session 重试 **一次**；仍失败记 warning
   * 并继续下一批，不再整批降级。单附件超过 40MB 跳过并记 warning。
   *
   * 性能：19 个 UID 的 FLAGS+UID 基准（真机）：逐个 FETCH 1.5–2.4s，每 5 个一批 0.3s；
   * 分 5 个一批基本回到批量 FETCH 的往返数。
   */
  suspend fun downloadAttachments(
    previews: List<InvoicePreview>,
    cancellation: ReadCancellation = ReadCancellation(),
    /** 仅用于进度展示；每处理完一个 UID 回调一次，不参与任何筛选/落盘决策。 */
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
  ): List<DownloadedAttachment> =
    withContext(Dispatchers.IO) {
      if (previews.isEmpty()) return@withContext emptyList()
      val account = credentials() ?: throw IllegalStateException("IMAP 凭据未配置")

      val session = ImapSession(account, cancellation, retryPolicy)
      val cancelRegistration = cancellation.onCancel { session.close() }
      try {
        val grouped =
          previews
            .distinctBy { it.stableId }
            .mapNotNull { preview ->
              val uid = parseStableId(preview.stableId)?.first
              if (uid == null) {
                Log.w(TAG, "stableId 无法解析，跳过：${preview.stableId}")
                null
              } else {
                uid to preview
              }
            }
            .groupBy({ it.first }, { it.second })

        val batches = grouped.entries.chunked(DOWNLOAD_BATCH_SIZE)
        Log.i(
          TAG,
          "download start previews=${previews.size} groupedUids=${grouped.size} " +
            "batches=${batches.size} batchSize=$DOWNLOAD_BATCH_SIZE",
        )
        val startedAt = System.currentTimeMillis()
        val total = previews.size
        onProgress(0, total)

        val result = mutableListOf<DownloadedAttachment>()
        batches.forEach { batch ->
          cancellation.throwIfCancelled()
          downloadBatch(session, batch, result, cancellation, total, onProgress)
        }

        Log.i(
          TAG,
          "download total=${result.size} requested=${previews.size} " +
            "reused=${result.count { it.reused }} elapsedMs=${System.currentTimeMillis() - startedAt}",
        )
        result
      } finally {
        cancelRegistration.close()
        session.close()
      }
    }

  /**
   * 一批 UID：一次 FETCH 取全批，再逐个落盘。
   *
   * 批内失败时 [completed] 记录已完成的个数，剩余 UID 交给 [retryRemaining] 逐个重试
   * （消息对象不跨重连复用）。这样 folder 关闭最多影响当前批，而且已下载的不会重来。
   */
  private suspend fun downloadBatch(
    session: ImapSession,
    batch: List<Map.Entry<Long, List<InvoicePreview>>>,
    result: MutableList<DownloadedAttachment>,
    cancellation: ReadCancellation,
    total: Int,
    onProgress: (done: Int, total: Int) -> Unit,
  ) {
    var completed = 0
    try {
      val folder = session.ensureInboxSelected()
      val messages = folder.getMessagesByUID(batch.map { it.key }.toLongArray()).filterNotNull()
      if (messages.isNotEmpty()) {
        val messageProfile =
          FetchProfile().apply {
            add(FetchProfile.Item.FLAGS)
            add(UIDFolder.FetchProfileItem.UID)
            add(IMAPFolder.FetchProfileItem.MESSAGE)
          }
        fetchWithProfile(folder, messages.toTypedArray(), messageProfile, cancellation)
      }
      val messageByUid =
        messages
          .mapNotNull { message ->
            val uid = runCatching { folder.getUID(message) }.getOrNull()
            if (uid == null || uid <= 0L) null else uid to message
          }
          .toMap()

      // folder 已关时 getMessagesByUID 仍可能返回消息对象，但 getUID 已失败。缺一封就按整批失败
      // 处理，关闭 session 后逐个重试；绝不能把「找不到」当成完成，否则这一批的附件会静默丢失。
      val missingUids = batch.map { it.key }.filterNot { it in messageByUid }
      if (missingUids.isNotEmpty()) throw BatchIncompleteException(missingUids)

      batch.forEach { (uid, previews) ->
        cancellation.throwIfCancelled()
        val message = messageByUid[uid] ?: throw BatchIncompleteException(listOf(uid))
        result += downloadMessageAttachments(uid, previews, message, cancellation)
        completed++
        onProgress(result.size, total)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: FolderClosedException) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(TAG, "本批 folder 已关闭（完成 $completed/${batch.size}），剩余逐个重连重试")
      session.close()
      retryRemaining(session, batch, completed, result, cancellation, total, onProgress)
    } catch (failure: BatchIncompleteException) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(
        TAG,
        "本批缺少 uid=${failure.missingUids}（连接可能已关闭，完成 $completed/${batch.size}），" +
          "剩余逐个重连重试",
      )
      session.close()
      retryRemaining(session, batch, completed, result, cancellation, total, onProgress)
    } catch (failure: AttachmentStructureEmptyException) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(TAG, "本批附件结构为空（完成 $completed/${batch.size}），剩余逐个重连重试")
      session.close()
      retryRemaining(session, batch, completed, result, cancellation, total, onProgress)
    } catch (error: Exception) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(
        TAG,
        "本批下载失败（完成 $completed/${batch.size}）：${error.javaClass.simpleName}: ${error.message}",
      )
      session.close()
      retryRemaining(session, batch, completed, result, cancellation, total, onProgress)
    }
  }

  /**
   * 批内失败后逐个重试：每个 UID 走一条独立的重连重试路径。
   *
   * QQ IMAP 大约每 60 秒关一次 folder，批量重试 5 个 UID 很容易再次撞上；所以每个 UID
   * 失败后都关 session 再试一次，仍失败才记 warning 跳过。
   */
  private suspend fun retryRemaining(
    session: ImapSession,
    batch: List<Map.Entry<Long, List<InvoicePreview>>>,
    completed: Int,
    result: MutableList<DownloadedAttachment>,
    cancellation: ReadCancellation,
    total: Int,
    onProgress: (done: Int, total: Int) -> Unit,
  ) {
    for (index in completed until batch.size) {
      cancellation.throwIfCancelled()
      result += downloadOneWithRetry(session, batch[index], cancellation)
      onProgress(result.size, total)
    }
  }

  /** 单个 UID：先按当前 session 取一次；失败则换新 session 再取一次。 */
  private suspend fun downloadOneWithRetry(
    session: ImapSession,
    entry: Map.Entry<Long, List<InvoicePreview>>,
    cancellation: ReadCancellation,
  ): List<DownloadedAttachment> {
    val uid = entry.key
    try {
      val downloaded = fetchAndDownloadUid(session, uid, entry.value, cancellation)
      Log.i(TAG, "uid=$uid 重试成功 attachments=${downloaded.size}")
      return downloaded
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(
        TAG,
        "uid=$uid 重试失败，换新 session 再试一次：${failure.javaClass.simpleName}: ${failure.message}",
      )
      session.close()
    }

    return try {
      val downloaded = fetchAndDownloadUid(session, uid, entry.value, cancellation)
      Log.i(TAG, "uid=$uid 重试成功 attachments=${downloaded.size}")
      downloaded
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(
        TAG,
        "uid=$uid 重试仍失败，记 warning 并跳过：${error.javaClass.simpleName}: ${error.message}",
      )
      emptyList()
    }
  }

  /** 重新选 INBOX → 只取这一封 → 下载它的附件。消息对象不跨重连复用。 */
  private suspend fun fetchAndDownloadUid(
    session: ImapSession,
    uid: Long,
    previews: List<InvoicePreview>,
    cancellation: ReadCancellation,
  ): List<DownloadedAttachment> {
    cancellation.throwIfCancelled()
    val folder = session.ensureInboxSelected()
    // 重连后仍找不到就抛给调用方记 warning，不能返回空列表冒充成功。
    val message =
      folder.getMessagesByUID(longArrayOf(uid)).filterNotNull().firstOrNull()
        ?: throw BatchIncompleteException(listOf(uid))
    val messageProfile =
      FetchProfile().apply {
        add(FetchProfile.Item.FLAGS)
        add(UIDFolder.FetchProfileItem.UID)
        add(IMAPFolder.FetchProfileItem.MESSAGE)
      }
    fetchWithProfile(folder, arrayOf(message), messageProfile, cancellation)
    return downloadMessageAttachments(uid, previews, message, cancellation)
  }

  private fun downloadMessageAttachments(
    uid: Long,
    previews: List<InvoicePreview>,
    message: Message,
    cancellation: ReadCancellation,
  ): List<DownloadedAttachment> {
    val parts = collectAttachmentParts(message).associateBy { it.index }
    if (parts.isEmpty()) {
      val contentType = runCatching { message.contentType }.getOrNull()
      val contentClass = runCatching { message.content?.javaClass?.simpleName }.getOrNull()
      Log.w(
        TAG,
        "uid=$uid 附件结构为空 contentType=$contentType contentClass=$contentClass requested=${previews.size}",
      )
      // 第二阶段明明枚举到过附件，这里为空只能是连接/结构读取出了问题；抛给上层重连重试。
      throw AttachmentStructureEmptyException(uid)
    }
    val result = mutableListOf<DownloadedAttachment>()
    val mailSubject = runCatching { message.subject }.getOrNull()
    val mailDate =
      runCatching { message.sentDate ?: message.receivedDate }
        .getOrNull()
        ?.let { Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).toLocalDate() }
    previews.forEach { preview ->
      cancellation.throwIfCancelled()
      val index = parseStableId(preview.stableId)?.second
      if (index == null) {
        Log.w(TAG, "stableId 无法解析，跳过：${preview.stableId}")
        return@forEach
      }
      val part = parts[index]
      if (part == null) {
        Log.w(TAG, "uid=$uid 找不到附件序号 #$index（${preview.fileName}），跳过")
        return@forEach
      }
      if (part.fileName != preview.fileName) {
        Log.w(TAG, "uid=$uid 附件 #$index 名称不一致：${preview.fileName} → ${part.fileName}")
      }

      runCatching { downloadPart(uid, index, part, cancellation) }
        .onSuccess { downloaded ->
          if (downloaded != null) {
            // reuse 分支不会重新读邮件，这里统一补上，避免二次扫描日志里邮件信息为空。
            result += downloaded.copy(mailSubject = mailSubject, mailDate = mailDate)
          }
        }
        .onFailure { error ->
          Log.w(
            TAG,
            "uid=$uid 附件 #$index ${part.fileName} 下载失败：${error.javaClass.simpleName}",
          )
        }
    }

    Log.i(
      TAG,
      "download uid=$uid requested=${previews.size} got=${result.size} reused=${result.count { it.reused }}",
    )
    return result
  }

  private fun downloadPart(
    uid: Long,
    attachmentIndex: Int,
    part: AttachmentPart,
    cancellation: ReadCancellation,
  ): DownloadedAttachment? {
    val originalName = part.fileName
    val declaredSize = runCatching { part.part.size.toLong() }.getOrDefault(-1L)
    if (declaredSize > MAX_ATTACHMENT_BYTES) {
      Log.w(TAG, "uid=$uid 附件 #$attachmentIndex ${originalName} 超过 40MB，跳过")
      return null
    }

    // Part.size 是服务端声明的编码后大小；base64/QP 解码后会变小，不能用它做
    // 解码字节数的精确比较。仅 7bit/8bit/binary 可用作期望字节数。
    val expectedSize = expectedDecodedSize(part.part)
    Log.i(
      TAG,
      "download size uid=$uid #$attachmentIndex ${originalName} declared=$declaredSize expected=$expectedSize",
    )
    val reused =
      runCatching { workspace.findReusable(uid, attachmentIndex, originalName, expectedSize) }
        .getOrNull()
    if (reused != null) {
      Log.i(
        TAG,
        "reuse uid=$uid #$attachmentIndex ${originalName} bytes=${reused.sizeBytes} hash=${reused.contentHash}",
      )
      return reused
    }

    val sanitizedName = FileNameSanitizer.sanitize(originalName)
    val tempDir = File(workspace.downloadsDir, workspace.key(uid, attachmentIndex)).apply { mkdirs() }
    val tempFile = File(tempDir, "$sanitizedName.part")
    try {
      var bytes = 0L
      part.part.inputStream.use { input ->
        tempFile.outputStream().use { output ->
          bytes = copyWithLimit(input, output, MAX_ATTACHMENT_BYTES, cancellation)
        }
      }
      if (declaredSize >= 0L && bytes > declaredSize) {
        Log.w(
          TAG,
          "uid=$uid 附件 #$attachmentIndex ${originalName} 解码后反而大于声明大小：$bytes > $declaredSize，丢弃",
        )
        return null
      }
      if (expectedSize >= 0L && bytes != expectedSize) {
        Log.w(
          TAG,
          "uid=$uid 附件 #$attachmentIndex ${originalName} 字节数不符：期望 $expectedSize 实际 $bytes，丢弃",
        )
        return null
      }

      val contentHash = tempFile.sha256Prefix16()
      val downloaded =
        workspace.completeDownload(
          uid = uid,
          attachmentIndex = attachmentIndex,
          originalFileName = originalName,
          sanitizedFileName = sanitizedName,
          sourceFile = tempFile,
          contentHash = contentHash,
        )
      Log.i(
        TAG,
        "downloaded uid=$uid #$attachmentIndex ${originalName} bytes=${downloaded.sizeBytes} hash=$contentHash",
      )
      return downloaded
    } catch (tooLarge: AttachmentTooLargeException) {
      Log.w(TAG, "uid=$uid 附件 #$attachmentIndex ${originalName} 超过 40MB，跳过")
      return null
    } catch (closed: FolderClosedException) {
      // 读到一半 folder 被关：交给 downloadUid 换 session 重试，不能当单附件失败吞掉。
      throw closed
    } catch (cancellationException: CancellationException) {
      throw cancellationException
    } catch (error: Exception) {
      Log.w(
        TAG,
        "uid=$uid 附件 #$attachmentIndex ${originalName} 写盘失败：${error.javaClass.simpleName}",
      )
      return null
    } finally {
      if (tempFile.exists()) tempFile.delete()
    }
  }

  private fun expectedDecodedSize(part: Part): Long {
    val declared = runCatching { part.size.toLong() }.getOrDefault(-1L)
    if (declared < 0L) return -1L
    val encoding =
      runCatching { part.getHeader("Content-Transfer-Encoding")?.firstOrNull() }
        .getOrNull()
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase()
    return when (encoding) {
      null, "", "7bit", "8bit", "binary" -> declared
      else -> -1L
    }
  }

  private fun copyWithLimit(
    input: InputStream,
    output: OutputStream,
    maxBytes: Long,
    cancellation: ReadCancellation,
  ): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
      cancellation.throwIfCancelled()
      val read = input.read(buffer)
      if (read < 0) break
      if (read == 0) continue
      total += read
      if (total > maxBytes) throw AttachmentTooLargeException()
      output.write(buffer, 0, read)
    }
    return total
  }

  private fun parseStableId(stableId: String): Pair<Long, Int>? {
    val uid = stableId.substringBefore(':', "").toLongOrNull() ?: return null
    val index = stableId.substringAfter(':', "").toIntOrNull() ?: return null
    if (uid <= 0L || index < 0) return null
    return uid to index
  }


  private suspend fun fetchWithProfile(
    folder: IMAPFolder,
    messages: Array<Message>,
    profile: FetchProfile,
    cancellation: ReadCancellation,
  ) {
    cancellation.throwIfCancelled()
    retryOnce(cancellation) { folder.fetch(messages, profile) }
    cancellation.throwIfCancelled()
  }

  /**
   * 失败时按 [RetryPolicy] 退避并重试一次；认证失败不重试。
   * 退避与重试都检查 [ReadCancellation]，取消时立即结束。
   */
  private suspend fun <T> retryOnce(cancellation: ReadCancellation, block: suspend () -> T): T {
    cancellation.throwIfCancelled()
    try {
      return block()
    } catch (cancellationException: CancellationException) {
      throw cancellationException
    } catch (authenticationFailure: AuthenticationFailedException) {
      throw authenticationFailure
    } catch (closed: FolderClosedException) {
      // 死 folder 上重试同一个 FETCH 没有意义；交给 downloadUid 换 session。
      throw closed
    } catch (error: Exception) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      val delay = retryPolicy.delayForAttempt(0)
      Log.w(TAG, "IMAP 操作失败，${delay}ms 后重试一次: ${error.javaClass.simpleName}")
      cancellation.awaitDelay(delay)
      cancellation.throwIfCancelled()
      return try {
        block()
      } catch (cancellationException: CancellationException) {
        throw cancellationException
      } catch (authenticationFailure: AuthenticationFailedException) {
        throw authenticationFailure
      } catch (retryError: Exception) {
        if (cancellation.isCancelled) throw ReadCancelledException() else throw retryError
      }
    }
  }

  private fun matchesRange(
    message: Message,
    uid: Long,
    range: InvoiceScanRange,
    todayDate: LocalDate,
  ): Boolean {
    if (range == InvoiceScanRange.All) return true

    return try {
      val date = message.sentDate ?: message.receivedDate ?: return true
      val localDate =
        Instant.ofEpochMilli(date.time).atZone(ZoneId.systemDefault()).toLocalDate()
      range.includes(localDate, todayDate)
    } catch (error: Exception) {
      // fail-open：日期解不出就保留候选，宁可多看几封，不能静默漏票。
      Log.w(TAG, "uid=$uid 日期筛选异常，保留候选: ${error.javaClass.simpleName}")
      true
    }
  }

  private data class AttachmentPart(
    val index: Int,
    val fileName: String,
    val part: Part,
  )

  private fun collectAttachmentParts(message: Message): List<AttachmentPart> {
    val result = mutableListOf<AttachmentPart>()
    var attachmentIndex = 0

    fun visit(part: Part) {
      // 附件名必须先解码（RFC 2047 + 折行归一），否则带编码字的 PDF 取不到扩展名，
      // 整封邮件的附件会被静默丢弃。见 AttachmentFileName。
      val fileName = AttachmentFileName.decode(runCatching { part.fileName }.getOrNull())
      if (!fileName.isNullOrBlank()) {
        val index = attachmentIndex++
        if (isInvoiceAttachment(fileName)) {
          result += AttachmentPart(index = index, fileName = fileName, part = part)
        }
        return
      }

      // 这里刻意不用 runCatching：FolderClosedException 必须原样抛给 downloadUid 去重连重试，
      // 吞掉它会让整封邮件的附件结构变空，真机上表现为少下载几封却只留一条「结构为空」日志。
      val content =
        try {
          part.content
        } catch (closed: FolderClosedException) {
          throw closed
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Exception) {
          Log.w(
            TAG,
            "part content 读取失败 type=${runCatching { part.contentType }.getOrNull()} " +
              "${error.javaClass.simpleName}: ${error.message}",
          )
          null
        }
      when (content) {
        is Multipart -> {
          for (index in 0 until content.count) {
            val child =
              try {
                content.getBodyPart(index)
              } catch (closed: FolderClosedException) {
                throw closed
              } catch (error: Exception) {
                Log.w(TAG, "part 读取失败 index=$index ${error.javaClass.simpleName}")
                null
              } ?: continue
            visit(child)
          }
        }
        is Part -> visit(content)
      }
    }

    visit(message)
    return result
  }

  private fun collectAttachments(message: Message, uid: Long): List<InvoicePreview> =
    collectAttachmentParts(message).map { attachment ->
      InvoicePreview(
        stableId = "$uid:${attachment.index}",
        contentHash = "",
        fileName = attachment.fileName,
      )
    }

  private fun isInvoiceAttachment(fileName: String): Boolean =
    AttachmentFileName.extension(fileName) in INVOICE_EXTENSIONS

  private fun createSession(): Session {
    val properties =
      Properties().apply {
        put("mail.store.protocol", "imaps")
        put("mail.imaps.host", HOST)
        put("mail.imaps.port", PORT.toString())
        put("mail.imaps.ssl.enable", "true")
        put("mail.imaps.ssl.checkserveridentity", "true")
        put("mail.imaps.connectiontimeout", "15000")
        put("mail.imaps.timeout", "20000")
      }
    return Session.getInstance(properties)
  }

  companion object {
    const val TAG = "InvoiceScanner"
    const val HOST = "imap.qq.com"
    const val PORT = 993

    private const val MAX_ATTACHMENT_BYTES = 40L * 1024 * 1024

    /**
     * 每批下载多少个 UID。
     *
     * 1 个一批最抗 folder 关闭但往返多；全部一批最快但一断全丢。5 个一批在真机上
     * 19 个 UID 的 FLAGS+UID 往返从 1.5–2.4s 降到 0.3s，且失败只影响当前批。
     */
    private const val DOWNLOAD_BATCH_SIZE = 5

    private val INVOICE_EXTENSIONS = setOf("pdf", "zip", "ofd", "xml")

    /**
     * 冷启动兜底：清掉上一进程留下的 `archives/`。
     *
     * 90 秒延迟删除的定时器活在进程里，进程被杀就没了；统计模块的 `exports/` 永不触碰。
     */
    fun pruneSharedArtifacts(context: Context): Int {
      val deleted = DownloadWorkspace(context.applicationContext.filesDir).pruneSharedArtifacts()
      Log.i(TAG, "pruneSharedArtifacts deleted=$deleted")
      return deleted
    }

    /** 正式入口：凭据只从 DataStore + Tink 读取。 */
    fun fromStore(context: Context): InvoiceScanner {
      val credentialStore = createImapCredentialStore(context.applicationContext)
      return InvoiceScanner(
        credentials = { credentialStore.read() },
        filesDir = context.applicationContext.filesDir,
        context = context.applicationContext,
      )
    }
  }
}

private class AttachmentTooLargeException : Exception("附件超过 40MB")

/** 第二阶段枚举到过附件，下载阶段结构却为空：按连接问题处理，触发一次重连重试。 */
private class AttachmentStructureEmptyException(uid: Long) :
  Exception("uid=$uid 附件结构为空，可能连接已关闭")

/** 批内 / 单个 UID 重连后仍找不到消息：不能当成功吞掉，交调用方记 warning。 */
private class BatchIncompleteException(val missingUids: List<Long>) :
  Exception("缺少 UID $missingUids")
