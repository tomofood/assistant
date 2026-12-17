package com.example.assistant.mail

import android.content.Context
import android.util.Log
import com.example.assistant.invoice.AttachmentFileName
import com.example.assistant.invoice.DownloadedAttachment
import com.example.assistant.invoice.FileNameSanitizer
import com.example.assistant.invoice.InvoiceFieldResolver
import com.example.assistant.invoice.InvoiceGroupResult
import com.example.assistant.invoice.InvoiceGrouper
import com.example.assistant.invoice.InvoiceMailHint
import com.example.assistant.invoice.InvoiceMetadataReader
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.MissingAttachmentMail
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.invoice.PdfTextExtractor
import com.example.assistant.invoice.sha256Prefix16
import com.example.assistant.security.createImapCredentialStore
import jakarta.mail.internet.InternetAddress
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
  private val nuonuoFetcher: NuonuoInvoiceFetcher = NuonuoInvoiceFetcher(),
  private val fiftyOneFetcher: FiftyOneInvoiceFetcher = FiftyOneInvoiceFetcher(),
) {
  private val workspace = DownloadWorkspace(filesDir)
  private val nuonuoPending = java.util.concurrent.ConcurrentHashMap<String, NuonuoPendingFile>()
  private val fiftyOnePending = java.util.concurrent.ConcurrentHashMap<String, FiftyOnePendingFile>()
  private val grouper = InvoiceGrouper(workspace.invoicesDir, workspace.extractedDir)
  /** 五字段解析；PDFBox 的 CMap 资源要先 `init`，所以必须带 Context。 */
  private val fieldResolver =
    InvoiceFieldResolver(workspace.invoicesDir, PdfTextExtractor(context))

  /** 最终发票目录 `invoices/`（含隐藏的 `.downloads` 暂存）。 */
  val invoicesDir: File
    get() = workspace.invoicesDir

  /** ZIP 解压目录 `extracted/`。 */
  val extractedDir: File
    get() = workspace.extractedDir

  /** 每次新扫描/新分享批次开始时调用；清空 invoices/extracted/archives。 */
  fun beginRun() {
    workspace.beginRun()
    nuonuoPending.clear()
    fiftyOnePending.clear()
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
  fun parseMetadata(previews: List<InvoicePreview>): List<InvoicePreview> =
    fieldResolver.parseMetadata(previews)

  fun parsePdf(previews: List<InvoicePreview>): List<InvoicePreview> =
    fieldResolver.parsePdf(previews)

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
  ): AttachmentScan =
    withContext(Dispatchers.IO) {
      val targets = uids.filter { it > 0L }.distinct()
      if (targets.isEmpty()) return@withContext AttachmentScan(emptyList())
      val account = credentials() ?: throw IllegalStateException("IMAP 凭据未配置")

      val session = ImapSession(account, cancellation, retryPolicy)
      val cancelRegistration = cancellation.onCancel { session.close() }
      try {
        val attachments = mutableListOf<InvoicePreview>()
        val missingAttachmentMails = mutableListOf<MissingAttachmentMail>()
        targets.forEach { uid ->
          cancellation.throwIfCancelled()
          val scan = fetchAttachmentsForUid(session, uid, cancellation)
          attachments += scan.previews
          scan.missing?.let { missingAttachmentMails += it }
        }
        Log.i(
          TAG,
          "phase2 requested=${targets.size} attachments=${attachments.size} " +
            "missingAttachmentMails=${missingAttachmentMails.size}",
        )
        AttachmentScan(attachments, missingAttachmentMails)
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
  ): UidScan {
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
        Log.i(TAG, "phase2 uid=$uid 重试成功 attachments=${found.previews.size}")
        found
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (cancellation.isCancelled) throw ReadCancelledException()
        Log.w(
          TAG,
          "phase2 uid=$uid 重试仍失败，跳过：${error.javaClass.simpleName}: ${error.message}",
        )
        UidScan(emptyList(), null)
      }
    } catch (error: Exception) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      Log.w(
        TAG,
        "phase2 uid=$uid 附件枚举失败，跳过：${error.javaClass.simpleName}: ${error.message}",
      )
      return UidScan(emptyList(), null)
    }
  }

  /** 重新选 INBOX → 只取这一封 → 枚举附件；folder 关闭由 [fetchAttachmentsForUid] 重试。 */
  private suspend fun fetchAttachmentsOnce(
    session: ImapSession,
    uid: Long,
    cancellation: ReadCancellation,
  ): UidScan {
    cancellation.throwIfCancelled()
    val folder = session.ensureInboxSelected()
    val message =
      folder.getMessagesByUID(longArrayOf(uid)).filterNotNull().firstOrNull()
        ?: run {
          Log.w(TAG, "phase2 找不到 uid=$uid")
          return UidScan(emptyList(), null)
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
      return UidScan(found, null)
    }
    Log.i(TAG, "phase2 uid=$uid attachments=0（结构里没有目标附件）")
    val nuonuoPreviews = tryNuonuoPreviews(message, uid, cancellation)
    if (nuonuoPreviews != null) {
      Log.i(
        TAG,
        "phase2 uid=$uid 诺诺网正文链接已解析 files=${nuonuoPreviews.map { it.fileName }}",
      )
      return UidScan(nuonuoPreviews, null)
    }
    val fiftyOnePreviews = tryFiftyOnePreviews(message, uid)
    if (fiftyOnePreviews != null) {
      Log.i(
        TAG,
        "phase2 uid=$uid 51发票正文链接已提取 files=${fiftyOnePreviews.map { it.fileName }}",
      )
      return UidScan(fiftyOnePreviews, null)
    }
    return UidScan(emptyList(), missingAttachmentHint(message, uid))
  }

  /**
   * 诺诺网通知邮件：正文唯一白名单链接 → 解析 PDF/OFD 下载地址，登记到待下载表。
   *
   * 返回 null 表示不适用或解析失败，由调用方继续走缺附件提示；成功返回合成预览，
   * 真正的下载推迟到 [downloadAttachments]，以保持扫描/下载阶段进度一致。
   */
  private fun tryNuonuoPreviews(
    message: Message,
    uid: Long,
    cancellation: ReadCancellation,
  ): List<InvoicePreview>? {
    val addresses =
      runCatching {
          message.from?.mapNotNull { (it as? InternetAddress)?.address }
        }
        .getOrNull()
        .orEmpty()
    if (!NuonuoInvoice.isFromNuonuo(addresses)) return null
    val subject = runCatching { message.subject }.getOrNull()
    if (!InvoiceMailHint.subjectLooksLikeInvoice(subject)) return null
    val html = runCatching { extractHtmlBody(message) }.getOrNull().orEmpty()
    if (html.isBlank()) return null
    if (!InvoiceMailHint.isInvoiceMailWithoutAttachment(subject, stripHtml(html))) return null
    val link = NuonuoInvoice.extractSingleDownloadLink(html) ?: return null
    val links =
      runCatching { nuonuoFetcher.resolve(link, cancellation) }
        .getOrElse { error ->
          if (cancellation.isCancelled) throw ReadCancelledException()
          Log.w(
            TAG,
            "uid=$uid 诺诺网链接解析失败，回落缺附件提示：${error.javaClass.simpleName}: ${error.message}",
          )
          return null
        }
        ?: run {
          Log.w(TAG, "uid=$uid 诺诺网链接没有有效 PDF/OFD 下载地址，回落缺附件提示")
          return null
        }
    val mailDate = messageMailDate(message)
    val mailSubject = subject?.trim()
    val previews = mutableListOf<InvoicePreview>()
    links.files.forEach { file ->
      val index = previews.size
      val stableId = NuonuoInvoice.stableId(uid, index)
      nuonuoPending[stableId] =
        NuonuoPendingFile(
          uid = uid,
          attachmentIndex = index,
          file = file,
          mailSubject = mailSubject,
          mailDate = mailDate,
        )
      previews += InvoicePreview(stableId = stableId, contentHash = "", fileName = file.fileName)
    }
    return previews.takeIf { it.isNotEmpty() }
  }

  /**
   * 51发票无附件通知：发件人白名单 + 标题含发票 + 正文唯一 PDF 直链 → 合成预览。
   *
   * 链接在下载阶段才真正请求，下载结果必须通过 PDF 魔数校验；
   * 不适用/多链接返回 null，由调用方回落缺附件提示。
   */
  private fun tryFiftyOnePreviews(message: Message, uid: Long): List<InvoicePreview>? {
    val addresses =
      runCatching {
          message.from?.mapNotNull { (it as? InternetAddress)?.address }
        }
        .getOrNull()
        .orEmpty()
    if (!FiftyOneInvoice.isFromFiftyOne(addresses)) return null
    val subject = runCatching { message.subject }.getOrNull()
    if (!InvoiceMailHint.subjectLooksLikeInvoice(subject)) return null
    val html = runCatching { extractHtmlBody(message) }.getOrNull().orEmpty()
    if (html.isBlank()) return null
    val link = FiftyOneInvoice.extractSingleDownloadLink(html) ?: return null
    val stableId = FiftyOneInvoice.stableId(uid, 0)
    val fileName = FiftyOneInvoice.fileNameFromSubject(subject, uid)
    fiftyOnePending[stableId] =
      FiftyOnePendingFile(
        uid = uid,
        attachmentIndex = 0,
        url = link,
        fileName = fileName,
        mailSubject = subject?.trim(),
        mailDate = messageMailDate(message),
      )
    return listOf(InvoicePreview(stableId = stableId, contentHash = "", fileName = fileName))
  }

  private fun messageMailDate(message: Message): LocalDate? =
    runCatching { message.sentDate ?: message.receivedDate }
      .getOrNull()
      ?.let { Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).toLocalDate() }

  /** 一枚目标附件都没有时的「发票邮件缺附件」判定：标题不命中就不读正文，成本可控。 */
  private fun missingAttachmentHint(message: Message, uid: Long): MissingAttachmentMail? {
    val subject = runCatching { message.subject }.getOrNull()
    if (!InvoiceMailHint.subjectLooksLikeInvoice(subject)) return null
    val addresses =
      runCatching {
          message.from?.mapNotNull { (it as? InternetAddress)?.address }
        }
        .getOrNull()
        .orEmpty()
    val trustedSender = FiftyOneInvoice.isFromFiftyOne(addresses)
    val body = runCatching { extractBodyText(message) }.getOrNull()
    if (!InvoiceMailHint.isInvoiceMailWithoutAttachment(subject, body, trustedSender)) return null
    val date =
      runCatching { message.sentDate ?: message.receivedDate }
        .getOrNull()
        ?.let { Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).toLocalDate() }
    Log.w(TAG, "uid=$uid 发票邮件没有附件，已记提示：${subject.orEmpty().trim()}")
    return MissingAttachmentMail(uid = uid, subject = subject.orEmpty().trim(), date = date)
  }

  /**
   * 取 HTML 正文原文（不剥标签），只用于从 href 提取诺诺网下载链接；最多 [MAX_BODY_TEXT] 字符。
   * 读不出返回空串。
   */
  private fun extractHtmlBody(part: Part): String {
    val builder = StringBuilder()

    fun walk(current: Part, depth: Int) {
      if (builder.length >= MAX_BODY_TEXT || depth > MAX_PART_DEPTH) return
      val content =
        try {
          current.content
        } catch (closed: FolderClosedException) {
          throw closed
        } catch (error: Exception) {
          null
        }
      when (content) {
        is Multipart -> {
          for (index in 0 until content.count) {
            if (builder.length >= MAX_BODY_TEXT) break
            runCatching { content.getBodyPart(index) }.getOrNull()?.let { walk(it, depth + 1) }
          }
        }
        is Part -> walk(content, depth + 1)
        is String -> {
          val type = runCatching { current.contentType }.getOrNull()?.lowercase().orEmpty()
          if ("text/html" !in type) return
          if (builder.isNotEmpty()) builder.append('\n')
          builder.append(content.take(MAX_BODY_TEXT - builder.length))
        }
      }
    }

    runCatching { walk(part, 0) }
    return builder.toString()
  }

  /**
   * 取正文纯文本：text/plain 原样、text/html 去标签；最多 [MAX_BODY_TEXT] 字符。
   *
   * 只给「无附件发票邮件」提示用，不参与任何字段解析；读不出就返回空串。
   */
  private fun extractBodyText(part: Part): String {
    val builder = StringBuilder()

    fun walk(current: Part, depth: Int) {
      if (builder.length >= MAX_BODY_TEXT || depth > MAX_PART_DEPTH) return
      val content =
        try {
          current.content
        } catch (closed: FolderClosedException) {
          throw closed
        } catch (error: Exception) {
          null
        }
      when (content) {
        is Multipart -> {
          for (index in 0 until content.count) {
            if (builder.length >= MAX_BODY_TEXT) break
            runCatching { content.getBodyPart(index) }.getOrNull()?.let { walk(it, depth + 1) }
          }
        }
        is Part -> walk(content, depth + 1)
        is String -> {
          val type = runCatching { current.contentType }.getOrNull()?.lowercase().orEmpty()
          val text = if ("text/html" in type) stripHtml(content) else content
          if (text.isBlank()) return
          if (builder.isNotEmpty()) builder.append('\n')
          builder.append(text.take(MAX_BODY_TEXT - builder.length))
        }
      }
    }

    runCatching { walk(part, 0) }
    return builder.toString()
  }

  /** 极简去标签：只用于关键词命中判断，不追求还原排版。 */
  private fun stripHtml(html: String): String =
    html
      .replace(HTML_TAG, " ")
      .replace("&nbsp;", " ")
      .replace("&amp;", "&")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&quot;", "\"")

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

      val nuonuoPreviews = previews.filter { NuonuoInvoice.isNuonuoStableId(it.stableId) }
      val fiftyOnePreviews = previews.filter { FiftyOneInvoice.isStableId(it.stableId) }
      val imapPreviews =
        previews.filterNot {
          NuonuoInvoice.isNuonuoStableId(it.stableId) || FiftyOneInvoice.isStableId(it.stableId)
        }
      val session = ImapSession(account, cancellation, retryPolicy)
      val cancelRegistration = cancellation.onCancel { session.close() }
      try {
        val grouped =
          imapPreviews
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
          "download start previews=${previews.size} imapPreviews=${imapPreviews.size} " +
            "nuonuoPreviews=${nuonuoPreviews.size} fiftyOnePreviews=${fiftyOnePreviews.size} " +
            "groupedUids=${grouped.size} batches=${batches.size} batchSize=$DOWNLOAD_BATCH_SIZE",
        )
        val startedAt = System.currentTimeMillis()
        val total = previews.size
        onProgress(0, total)

        val result = mutableListOf<DownloadedAttachment>()
        batches.forEach { batch ->
          cancellation.throwIfCancelled()
          downloadBatch(session, batch, result, cancellation, total, onProgress)
        }
        downloadNuonuoAttachments(nuonuoPreviews, result, cancellation, total, onProgress)
        downloadFiftyOneAttachments(fiftyOnePreviews, result, cancellation, total, onProgress)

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
   * 诺诺网正文链接下载：逐个候选地址落盘并做类型校验，失败只记 warning 并删除半成品。
   * 下载结果只接受 PDF / OFD，APK/EXE/HTML 等在 [NuonuoInvoiceFetcher.download] 被拒绝。
   */
  private fun downloadNuonuoAttachments(
    previews: List<InvoicePreview>,
    result: MutableList<DownloadedAttachment>,
    cancellation: ReadCancellation,
    total: Int,
    onProgress: (done: Int, total: Int) -> Unit,
  ) {
    previews.distinctBy { it.stableId }.forEach { preview ->
      cancellation.throwIfCancelled()
      val pending = nuonuoPending[preview.stableId]
      if (pending == null) {
        Log.w(TAG, "诺诺网待下载项缺失，跳过：${preview.stableId}")
        onProgress(result.size, total)
        return@forEach
      }
      val sanitizedName = FileNameSanitizer.sanitize(pending.file.fileName)
      val tempDir =
        File(workspace.downloadsDir, workspace.key(pending.uid, pending.attachmentIndex)).apply {
          mkdirs()
        }
      val tempFile = File(tempDir, "$sanitizedName.part")
      try {
        val bytes = nuonuoFetcher.download(pending.file, tempFile, cancellation)
        val contentHash = tempFile.sha256Prefix16()
        val downloaded =
          workspace
            .completeDownload(
              uid = pending.uid,
              attachmentIndex = pending.attachmentIndex,
              originalFileName = pending.file.fileName,
              sanitizedFileName = sanitizedName,
              sourceFile = tempFile,
              contentHash = contentHash,
            )
            .copy(mailSubject = pending.mailSubject, mailDate = pending.mailDate)
        result += downloaded
        Log.i(
          TAG,
          "nuonuo downloaded uid=${pending.uid} #${pending.attachmentIndex} " +
            "${pending.file.fileName} bytes=$bytes hash=$contentHash",
        )
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (cancellation.isCancelled) throw ReadCancelledException()
        Log.w(
          TAG,
          "nuonuo download 丢弃 uid=${pending.uid} #${pending.attachmentIndex} " +
            "${pending.file.kind}：${error.javaClass.simpleName}: ${error.message}",
        )
      } finally {
        if (tempFile.exists()) tempFile.delete()
      }
      onProgress(result.size, total)
    }
  }

  /**
   * 51发票正文链接下载：只接受通过 PDF 魔数校验的结果，失败记 warning 并清理半成品。
   */
  private fun downloadFiftyOneAttachments(
    previews: List<InvoicePreview>,
    result: MutableList<DownloadedAttachment>,
    cancellation: ReadCancellation,
    total: Int,
    onProgress: (done: Int, total: Int) -> Unit,
  ) {
    previews.distinctBy { it.stableId }.forEach { preview ->
      cancellation.throwIfCancelled()
      val pending = fiftyOnePending[preview.stableId]
      if (pending == null) {
        Log.w(TAG, "51发票待下载项缺失，跳过：${preview.stableId}")
        onProgress(result.size, total)
        return@forEach
      }
      val sanitizedName = FileNameSanitizer.sanitize(pending.fileName)
      val tempDir =
        File(workspace.downloadsDir, workspace.key(pending.uid, pending.attachmentIndex)).apply {
          mkdirs()
        }
      val tempFile = File(tempDir, "$sanitizedName.part")
      try {
        val bytes = fiftyOneFetcher.download(pending.url, tempFile, cancellation)
        val contentHash = tempFile.sha256Prefix16()
        val downloaded =
          workspace
            .completeDownload(
              uid = pending.uid,
              attachmentIndex = pending.attachmentIndex,
              originalFileName = pending.fileName,
              sanitizedFileName = sanitizedName,
              sourceFile = tempFile,
              contentHash = contentHash,
            )
            .copy(mailSubject = pending.mailSubject, mailDate = pending.mailDate)
        result += downloaded
        Log.i(
          TAG,
          "51fapiao downloaded uid=${pending.uid} #${pending.attachmentIndex} " +
            "${pending.fileName} bytes=$bytes hash=$contentHash",
        )
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (cancellation.isCancelled) throw ReadCancelledException()
        Log.w(
          TAG,
          "51fapiao download 丢弃 uid=${pending.uid} #${pending.attachmentIndex} " +
            "${pending.fileName}：${error.javaClass.simpleName}: ${error.message}",
        )
      } finally {
        if (tempFile.exists()) tempFile.delete()
      }
      onProgress(result.size, total)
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

    /** 缺附件提示只读正文前 200KB：够命中「发票号码」即可，不把大邮件读满。 */
    private const val MAX_BODY_TEXT = 200_000

    private const val MAX_PART_DEPTH = 6

    private val HTML_TAG = Regex("<[^>]+>")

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

/** 诺诺网链接解析后的待下载项：稳定 ID → 实际下载地址与邮件信息。 */
private data class NuonuoPendingFile(
  val uid: Long,
  val attachmentIndex: Int,
  val file: NuonuoFile,
  val mailSubject: String?,
  val mailDate: LocalDate?,
)

/** 51发票正文直链的待下载项。 */
private data class FiftyOnePendingFile(
  val uid: Long,
  val attachmentIndex: Int,
  val url: String,
  val fileName: String,
  val mailSubject: String?,
  val mailDate: LocalDate?,
)

/** 单个 UID 的第二阶段结果：候选附件 + 可选的「发票邮件缺附件」提示。 */
private data class UidScan(
  val previews: List<InvoicePreview>,
  val missing: MissingAttachmentMail?,
)

private class AttachmentTooLargeException : Exception("附件超过 40MB")

/** 第二阶段枚举到过附件，下载阶段结构却为空：按连接问题处理，触发一次重连重试。 */
private class AttachmentStructureEmptyException(uid: Long) :
  Exception("uid=$uid 附件结构为空，可能连接已关闭")

/** 批内 / 单个 UID 重连后仍找不到消息：不能当成功吞掉，交调用方记 warning。 */
private class BatchIncompleteException(val missingUids: List<Long>) :
  Exception("缺少 UID $missingUids")