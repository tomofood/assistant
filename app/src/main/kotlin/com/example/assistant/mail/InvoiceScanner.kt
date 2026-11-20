package com.example.assistant.mail

import android.content.Context
import android.util.Log
import com.example.assistant.invoice.AttachmentFileName
import com.example.assistant.invoice.AmountSource
import com.example.assistant.invoice.DownloadedAttachment
import com.example.assistant.invoice.FileNameSanitizer
import com.example.assistant.invoice.InvoiceGroupResult
import com.example.assistant.invoice.InvoiceGrouper
import com.example.assistant.invoice.InvoiceMetadataReader
import com.example.assistant.invoice.InvoiceNumberParser
import com.example.assistant.invoice.InvoiceNumberSource
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.invoice.InvoiceSummaryParser
import com.example.assistant.invoice.PdfTextExtractor
import com.example.assistant.invoice.sha256Prefix16
import com.example.assistant.security.createImapCredentialStore
import com.example.assistant.security.maskEmail
import jakarta.mail.AuthenticationFailedException
import jakarta.mail.FetchProfile
import jakarta.mail.Folder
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
 * 读结构化字段；[parsePdf] 再补 PDF 才能给的字段（类型 1 的号码、金额与开票日期、
 * 数电票的 `project` 兜底）。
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
   * 不抛异常、不用 PDF 兜底。逐字段来源由 [InvoiceMetadataReader] 记在 `sources`。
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
   * 从 PDF 文本补字段，只补 PDF 才能给的那些：
   * - **类型 1**（`parsedFrom == null`）：`invoiceNumber` 走 [InvoiceNumberParser] 的优先级
   *   （文件名 20 位数字 → PDF 全文唯一 20 位数字 → null），`amountCents` 走
   *   [InvoiceSummaryParser.parse] 的三层裁决（大写为主、数字印证），`displayDate` 取 PDF
   *   **开票日期**；出行日期优先只在 OFD/XML 分支实现；
   * - **数电票**（有 `parsedFrom` 且非铁路票）：`project` 走两层兜底（PDF 明细栏 → 固定值）。
   *
   * 有 `parsedFrom` 的票**号码与金额都不从 PDF 取**，OFD/XML 读不到就留 null，不猜。
   * 铁路票的 `project` 已由 XBRL 拼成「车票：A-B」，不覆盖。
   *
   * PDF 打不开或文本为空时保留原字段并记 warning，不抛异常。
   */
  fun parsePdf(previews: List<InvoicePreview>): List<InvoicePreview> {
    var type1 = 0
    var cmapUpper = 0
    var upper = 0
    var digits = 0
    var fallback = 0
    var unresolved = 0
    var numberFromName = 0
    var numberFromText = 0
    var numberNull = 0

    val result =
      previews.map { preview ->
        val file = File(File(invoicesDir, preview.stableId), preview.fileName)
        val pdf =
          runCatching { if (file.isFile) pdfTextExtractor.extract(file) else null }.getOrNull()
        val text = pdf?.text
        if (text.isNullOrBlank()) {
          if (preview.parsedFrom == null) unresolved++
          Log.w(
            TAG,
            "pdf failed stableId=${preview.stableId} type=${preview.sourceType} " +
              "file=${preview.fileName} exists=${file.isFile}",
          )
          return@map preview
        }

        val isType1 = preview.parsedFrom == null
        val summary = if (isType1) summaryParser.parse(text, pdf.variants) else null
        // 类型 1 的号码只能从文件名/PDF 拿；有 parsedFrom 的票号码来自 OFD/XML，不在这里补。
        val number = if (isType1) numberParser.parse(preview.fileName, text) else null
        val digitalInvoice =
          preview.parsedFrom != null && preview.seller != InvoiceMetadataReader.RAILWAY_SELLER
        val project =
          preview.project ?: summaryParser.resolveProject(text, digitalInvoice = digitalInvoice)

        val updated =
          preview.copy(
            invoiceNumber = preview.invoiceNumber ?: number?.invoiceNumber,
            amountCents = summary?.amountCents ?: preview.amountCents,
            amountSource = summary?.amountSource ?: preview.amountSource,
            displayDate = preview.displayDate ?: summary?.displayDate,
            project = project,
          )

        if (isType1) {
          type1++
          when (summary?.amountSource) {
            AmountSource.CMAP_UPPER -> cmapUpper++
            AmountSource.UPPER -> upper++
            AmountSource.DIGITS -> digits++
            AmountSource.FALLBACK -> fallback++
            // MANUAL 只由打包前的编辑产生，扫描阶段不可能出现。
            AmountSource.MANUAL -> Unit
            null -> unresolved++
          }
          when (number?.source) {
            InvoiceNumberSource.FILE_NAME -> numberFromName++
            InvoiceNumberSource.PDF_TEXT -> numberFromText++
            null -> numberNull++
          }
          number?.warnings?.forEach {
            Log.w(TAG, "pdf number warn stableId=${preview.stableId}: $it")
          }
        }

        Log.i(
          TAG,
          "pdf stableId=${preview.stableId} type=${preview.sourceType} file=${preview.fileName} " +
            "number=${updated.invoiceNumber} numberSource=${number?.source} " +
            "amount=${updated.amountCents} source=${summary?.amountSource} " +
            "candidates=${summary?.amountCandidates ?: emptyList<Int>()} " +
            "date=${updated.displayDate} project=${updated.project} " +
            "cmap=${summary?.cmapReadings?.joinToString { "${it.fontName}[u=${it.uppers} f=${it.figures}]" } ?: "-"}",
        )
        summary?.warnings?.forEach { Log.w(TAG, "pdf warn stableId=${preview.stableId}: $it") }
        updated
      }

    Log.i(
      TAG,
      "pdf done total=${result.size} type1=$type1 amountCmap=$cmapUpper " +
        "amountUpper=$upper amountDigits=$digits " +
        "amountFallback=$fallback amountNull=$unresolved " +
        "numberFileName=$numberFromName numberPdfText=$numberFromText numberNull=$numberNull " +
        "withNumber=${result.count { it.invoiceNumber != null }} " +
        "withProject=${result.count { it.project != null }} " +
        "withAmount=${result.count { it.amountCents != null }}",
    )
    return result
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
          "phase1 total=$total start=$start limit=$limit range=$range candidates=${candidates.size}",
        )
        candidates
      } finally {
        cancelRegistration.close()
        runCatching { if (folder?.isOpen == true) folder.close(false) }
        runCatching { store.close() }
      }
    }

  /**
   * 第二阶段：只对 [uids] 拉 `UID FLAGS BODY.PEEK[]`，枚举 .pdf/.zip/.ofd/.xml 附件。
   *
   * 返回的 [InvoicePreview] 只有 stableId / fileName 有值；
   * contentHash 为空占位，等下载环节计算；stableId 先用“UID:附件索引”占位。
   */
  suspend fun uidFetchMessages(
    uids: List<Long>,
    cancellation: ReadCancellation = ReadCancellation(),
  ): List<InvoicePreview> =
    withContext(Dispatchers.IO) {
      val targets = uids.filter { it > 0L }.distinct()
      if (targets.isEmpty()) return@withContext emptyList()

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
        val uidFolder = folder as UIDFolder
        val messages = folder.getMessagesByUID(targets.toLongArray()).filterNotNull()
        if (messages.isEmpty()) {
          Log.i(TAG, "phase2 requested=${targets.size} found=0 attachments=0")
          return@withContext emptyList()
        }

        val messageProfile =
          FetchProfile().apply {
            add(FetchProfile.Item.FLAGS)
            add(UIDFolder.FetchProfileItem.UID)
            add(IMAPFolder.FetchProfileItem.MESSAGE)
          }
        fetchWithProfile(folder as IMAPFolder, messages.toTypedArray(), messageProfile, cancellation)

        val attachments = mutableListOf<InvoicePreview>()
        messages.forEach { message ->
          cancellation.throwIfCancelled()

          val uid = runCatching { uidFolder.getUID(message) }.getOrNull()
          if (uid == null || uid <= 0L) {
            Log.w(TAG, "第二阶段 UID 读取失败，跳过一封邮件")
            return@forEach
          }

          val found =
            runCatching { collectAttachments(message, uid) }
              .getOrElse { error ->
                Log.w(TAG, "uid=$uid 附件枚举失败，跳过: ${error.javaClass.simpleName}")
                emptyList()
              }
          if (found.isNotEmpty()) {
            Log.i(
              TAG,
              "phase2 uid=$uid attachments=${found.size} files=${found.map { it.fileName }}",
            )
            attachments += found
          }
        }

        Log.i(
          TAG,
          "phase2 requested=${targets.size} found=${messages.size} attachments=${attachments.size}",
        )
        attachments
      } finally {
        cancelRegistration.close()
        runCatching { if (folder?.isOpen == true) folder.close(false) }
        runCatching { store.close() }
      }
    }

  /**
   * 下载第二阶段命中的附件。
   *
   * 所有 FETCH 都先经 [ImapSession.ensureInboxSelected]（内部 `ensureConnected`）；
   * 重连会清选中标志。每封邮件先 `BODY.PEEK[]`，再按 stableId 的附件序号取
   * `Part` 字节落盘。单附件超过 40MB 跳过并记 warning。
   */
  suspend fun downloadAttachments(
    previews: List<InvoicePreview>,
    cancellation: ReadCancellation = ReadCancellation(),
  ): List<DownloadedAttachment> =
    withContext(Dispatchers.IO) {
      if (previews.isEmpty()) return@withContext emptyList()
      val account = credentials() ?: throw IllegalStateException("IMAP 凭据未配置")

      val session = ImapSession(account, cancellation, retryPolicy)
      val cancelRegistration = cancellation.onCancel { session.close() }
      try {
        val parsed =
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

        val grouped = parsed.groupBy({ it.first }, { it.second })
        val folder = session.ensureInboxSelected()
        val targetUids = grouped.keys.toList()
        val messages = folder.getMessagesByUID(targetUids.toLongArray()).filterNotNull()
        val uidFolder = folder as UIDFolder
        val messageByUid =
          messages
            .mapNotNull { message ->
              val uid = runCatching { uidFolder.getUID(message) }.getOrNull()
              if (uid == null || uid <= 0L) null else uid to message
            }
            .toMap()
        val missing = targetUids.filterNot { it in messageByUid }
        if (missing.isNotEmpty()) {
          Log.w(TAG, "下载阶段找不到 UID：$missing")
        }

        if (messages.isNotEmpty()) {
          val messageProfile =
            FetchProfile().apply {
              add(FetchProfile.Item.FLAGS)
              add(UIDFolder.FetchProfileItem.UID)
              add(IMAPFolder.FetchProfileItem.MESSAGE)
            }
          fetchWithProfile(folder, messages.toTypedArray(), messageProfile, cancellation)
        }

        val result = mutableListOf<DownloadedAttachment>()
        grouped.forEach { (uid, uidPreviews) ->
          cancellation.throwIfCancelled()
          val message = messageByUid[uid] ?: return@forEach
          result += downloadMessageAttachments(uid, uidPreviews, message, cancellation)
        }

        Log.i(TAG, "download total=${result.size} reused=${result.count { it.reused }}")
        result
      } finally {
        cancelRegistration.close()
        session.close()
      }
    }

  private fun downloadMessageAttachments(
    uid: Long,
    previews: List<InvoicePreview>,
    message: Message,
    cancellation: ReadCancellation,
  ): List<DownloadedAttachment> {
    val parts = collectAttachmentParts(message).associateBy { it.index }
    val result = mutableListOf<DownloadedAttachment>()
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
        .onSuccess { downloaded -> if (downloaded != null) result += downloaded }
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

      when (val content = runCatching { part.content }.getOrNull()) {
        is Multipart -> {
          for (index in 0 until content.count) {
            val child = runCatching { content.getBodyPart(index) }.getOrNull() ?: continue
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
    private val INVOICE_EXTENSIONS = setOf("pdf", "zip", "ofd", "xml")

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
