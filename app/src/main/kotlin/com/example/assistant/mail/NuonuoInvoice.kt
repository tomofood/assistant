package com.example.assistant.mail

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 诺诺网下载结果只接受 PDF / OFD；其它类型一律丢弃。 */
internal enum class NuonuoFileKind(val extension: String) {
  PDF("pdf"),
  OFD("ofd"),
}

internal data class NuonuoFile(
  val kind: NuonuoFileKind,
  val url: String,
  val fileName: String,
)

internal data class NuonuoInvoiceLinks(
  val invoiceNumber: String?,
  val files: List<NuonuoFile>,
)

internal data class NuonuoScanRequest(
  val paramList: String,
  val code: String,
  val aliView: String,
  val shortLinkSource: String,
)

/**
 * 诺诺网发票通知邮件的链接识别、跳转参数解析、详情响应解析与文件校验。
 *
 * 规则：
 * - 只认 `msg.nuonuo.com` 发件人、`nnfp.jss.com.cn` 页面域名；
 * - 正文只取 href 且同一链接去重，多个不同候选不猜；
 * - 详情接口只接受 PDF / OFD 下载地址，域名白名单 + HTTPS；
 * - 下载落盘后按文件魔数再校验一次：PDF 必须 `%PDF-`，OFD 必须是含 `OFD.xml` 的 ZIP；
 *   APK（含 AndroidManifest.xml 的 ZIP）、EXE、HTML 等一律丢弃。
 */
internal object NuonuoInvoice {
  const val STABLE_ID_PREFIX = "nuonuo:"
  const val PAGE_HOST = "nnfp.jss.com.cn"
  const val DETAIL_PATH = "/scan2/getIvcDetailShow.do"
  private const val SENDER_DOMAIN = "msg.nuonuo.com"

  private val DOWNLOAD_HOSTS = setOf("inv.jss.com.cn", "storage.nuonuo.com")
  private val REJECTED_EXTENSIONS = setOf("apk", "exe", "html", "htm", "js")
  private val HREF_REGEX =
    Regex("""href\s*=\s*(['"])(.*?)\1""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

  fun stableId(uid: Long, index: Int): String = "$STABLE_ID_PREFIX$uid:$index"

  fun isNuonuoStableId(stableId: String): Boolean = stableId.startsWith(STABLE_ID_PREFIX)

  fun isFromNuonuo(addresses: List<String?>): Boolean =
    addresses.any { address ->
      address?.trim()?.substringAfterLast('@', "")?.lowercase() == SENDER_DOMAIN
    }

  /** 只从 HTML 的 href 取链接；同一链接去重，多个不同候选返回 null（不猜）。 */
  fun extractSingleDownloadLink(html: String): String? {
    val links = LinkedHashSet<String>()
    HREF_REGEX.findAll(html).forEach { match ->
      val raw = decodeHtmlEntities(match.groupValues[2]).replace(Regex("\\s+"), "")
      val uri = parseHttpsUri(raw) ?: return@forEach
      if (uri.host?.lowercase() != PAGE_HOST) return@forEach
      links += uri.toString()
    }
    return links.singleOrNull()
  }

  /** 解析短链最终页（printQrcode）的 query：paramList / aliView / shortLinkSource / code。 */
  fun parseScanRequest(url: String): NuonuoScanRequest? {
    val uri = parseHttpsUri(url) ?: return null
    if (uri.host?.lowercase() != PAGE_HOST) return null
    val params = parseQuery(uri.rawQuery)
    val paramList = params["paramList"]?.takeIf { it.isNotBlank() } ?: return null
    return NuonuoScanRequest(
      paramList = paramList,
      code = params["code"].orEmpty(),
      aliView = params["aliView"].orEmpty(),
      shortLinkSource = params["shortLinkSource"].orEmpty(),
    )
  }

  fun formEncode(fields: Map<String, String>): String =
    fields.entries.joinToString("&") { (key, value) ->
      "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
    }

  fun parseDetailResponse(json: String): NuonuoInvoiceLinks? {
    val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
    if (root.string("status") != "0000") return null
    if (root.string("routeView") != "INVOICE_TEMPLATE_VIEW") return null
    val data = root["data"] as? JsonObject ?: return null
    val simple = data["invoiceSimpleVo"] as? JsonObject ?: return null

    val pdfUrl = validDownloadUrl(simple.string("url"), NuonuoFileKind.PDF) ?: return null
    val ofdUrl = validDownloadUrl(simple.string("ofdDownloadUrl"), NuonuoFileKind.OFD)
    val invoiceNumber = simple.string("fphm")?.trim()?.takeIf { it.isNotEmpty() }
    val urlStem = pdfUrl.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
    val stem = invoiceNumber ?: urlStem.takeIf { it.isNotBlank() } ?: return null

    val files = buildList {
      add(NuonuoFile(NuonuoFileKind.PDF, pdfUrl, "$stem.pdf"))
      if (ofdUrl != null) add(NuonuoFile(NuonuoFileKind.OFD, ofdUrl, "$stem.ofd"))
    }
    return NuonuoInvoiceLinks(invoiceNumber = invoiceNumber, files = files)
  }

  fun isAllowedPageUrl(url: String): Boolean {
    val uri = parseHttpsUri(url) ?: return false
    return uri.host?.lowercase() == PAGE_HOST
  }

  /** 下载地址校验：只允许 HTTPS + 白名单域名；首跳必须有 .pdf/.ofd 后缀且不能是 APK/EXE/HTML。 */
  fun isAllowedDownloadUrl(url: String, kind: NuonuoFileKind?, requireExtension: Boolean): Boolean {
    val uri = parseHttpsUri(url) ?: return false
    val host = uri.host?.lowercase() ?: return false
    if (host !in DOWNLOAD_HOSTS) return false
    val path = uri.path.orEmpty().lowercase()
    val extension = path.substringAfterLast('/', "").substringAfterLast('.', "")
    if (extension in REJECTED_EXTENSIONS) return false
    if (requireExtension && kind != null && !path.endsWith(".${kind.extension}")) return false
    return true
  }

  /** 落盘后最终闸门：PDF 看魔数，OFD 必须是标准 OFD ZIP；APK/EXE/HTML 均不通过。 */
  fun matchesKind(file: File, kind: NuonuoFileKind): Boolean {
    if (!file.isFile || file.length() <= 0L) return false
    return when (kind) {
      NuonuoFileKind.PDF -> hasMagic(file, "%PDF-".toByteArray(Charsets.US_ASCII))
      NuonuoFileKind.OFD -> isOfdPackage(file)
    }
  }

  private fun validDownloadUrl(raw: String?, kind: NuonuoFileKind): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (!isAllowedDownloadUrl(value, kind, requireExtension = true)) return null
    return value
  }

  private fun isOfdPackage(file: File): Boolean =
    runCatching {
      ZipFile(file).use { zip ->
        val entries = zip.entries().asSequence().toList()
        entries.any { it.name.equals("OFD.xml", ignoreCase = true) } &&
          entries.none { it.name.equals("AndroidManifest.xml", ignoreCase = true) }
      }
    }.getOrDefault(false)

  private fun hasMagic(file: File, magic: ByteArray): Boolean {
    val head = ByteArray(magic.size)
    val read =
      file.inputStream().use { input ->
        var offset = 0
        while (offset < head.size) {
          val count = input.read(head, offset, head.size - offset)
          if (count < 0) break
          offset += count
        }
        offset
      }
    if (read != magic.size) return false
    return head.contentEquals(magic)
  }

  private fun parseHttpsUri(raw: String): URI? {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    if (uri.host.isNullOrBlank()) return null
    return uri
  }

  private fun parseQuery(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    val result = linkedMapOf<String, String>()
    rawQuery.split('&').forEach { pair ->
      if (pair.isEmpty()) return@forEach
      val index = pair.indexOf('=')
      val key = if (index >= 0) pair.substring(0, index) else pair
      val value = if (index >= 0) pair.substring(index + 1) else ""
      val decodedKey = runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key)
      val decodedValue = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
      result[decodedKey] = decodedValue
    }
    return result
  }

  private fun decodeHtmlEntities(value: String): String =
    value
      .replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")

  private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}

internal class NuonuoInvoiceFetcher(
  private val maxResponseBytes: Int = 512 * 1024,
  private val maxDownloadBytes: Long = 40L * 1024 * 1024,
  private val connectTimeoutMs: Int = 15_000,
  private val readTimeoutMs: Int = 20_000,
) {
  /**
   * 解析诺诺网通知里的短链接 → 最终页 paramList → 详情接口，返回可下载的 PDF / OFD 地址。
   * 任何一步不符合条件返回 null 或抛 IOException，由调用方回落到缺附件提示。
   */
  fun resolve(link: String, cancellation: ReadCancellation): NuonuoInvoiceLinks? {
    if (!NuonuoInvoice.isAllowedPageUrl(link)) return null
    val finalUrl = followPageRedirects(link, cancellation) ?: return null
    val request = NuonuoInvoice.parseScanRequest(finalUrl) ?: return null
    val fields =
      linkedMapOf(
        "paramList" to request.paramList,
        "code" to request.code,
        "aliView" to request.aliView,
        "invoiceDetailMiddleUri" to "printQrcode",
        "shortLinkSource" to request.shortLinkSource,
      )
    val body = postForm("https://${NuonuoInvoice.PAGE_HOST}${NuonuoInvoice.DETAIL_PATH}", fields, cancellation)
    return NuonuoInvoice.parseDetailResponse(body)
  }

  /** 下载并做最终类型校验；校验不通过抛 IOException，目标文件保持未完成状态由调用方清理。 */
  fun download(file: NuonuoFile, dest: File, cancellation: ReadCancellation): Long {
    var active: HttpURLConnection? = null
    val registration = cancellation.onCancel { runCatching { active?.disconnect() } }
    try {
      var current = file.url
      var hops = 0
      while (true) {
        cancellation.throwIfCancelled()
        if (!NuonuoInvoice.isAllowedDownloadUrl(current, file.kind, requireExtension = hops == 0)) {
          throw IOException("下载地址不在允许范围：${file.kind.name}")
        }
        val connection = openConnection(current)
        active = connection
        connection.instanceFollowRedirects = false
        connection.requestMethod = "GET"
        val code = connection.responseCode
        if (code in 300..399) {
          val location = connection.getHeaderField("Location")
          connection.disconnect()
          active = null
          if (location.isNullOrBlank()) throw IOException("下载重定向缺少 Location")
          current = URL(URL(current), location).toString()
          hops += 1
          if (hops > MAX_REDIRECTS) throw IOException("下载重定向次数过多")
          continue
        }
        if (code != 200) throw IOException("下载 HTTP $code")
        connection.inputStream.use { input ->
          dest.outputStream().use { output ->
            copyLimited(input, output, maxDownloadBytes, cancellation)
          }
        }
        connection.disconnect()
        active = null
        break
      }
      if (!NuonuoInvoice.matchesKind(dest, file.kind)) {
        throw IOException("下载结果不是有效的 ${file.kind.name}，已丢弃")
      }
      return dest.length()
    } catch (error: IOException) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      throw error
    } finally {
      registration.close()
      runCatching { active?.disconnect() }
    }
  }

  private fun followPageRedirects(link: String, cancellation: ReadCancellation): String? {
    var current = link
    var hops = 0
    while (hops <= MAX_REDIRECTS) {
      cancellation.throwIfCancelled()
      if (!NuonuoInvoice.isAllowedPageUrl(current)) return null
      val connection = openConnection(current)
      val active = connection
      val registration = cancellation.onCancel { runCatching { active.disconnect() } }
      try {
        connection.instanceFollowRedirects = false
        connection.requestMethod = "GET"
        val code = connection.responseCode
        if (code in 300..399) {
          val location = connection.getHeaderField("Location") ?: return null
          val next = URL(URL(current), location).toString()
          if (!NuonuoInvoice.isAllowedPageUrl(next)) return null
          current = next
          hops += 1
          continue
        }
        return if (code == 200) current else null
      } catch (error: IOException) {
        if (cancellation.isCancelled) throw ReadCancelledException()
        throw error
      } finally {
        registration.close()
        runCatching { connection.disconnect() }
      }
    }
    throw IOException("页面重定向次数过多")
  }

  private fun postForm(url: String, fields: Map<String, String>, cancellation: ReadCancellation): String {
    val payload = NuonuoInvoice.formEncode(fields).toByteArray(Charsets.UTF_8)
    val connection = openConnection(url)
    val active: HttpURLConnection = connection
    val registration = cancellation.onCancel { runCatching { active.disconnect() } }
    try {
      connection.requestMethod = "POST"
      connection.doOutput = true
      connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
      connection.setRequestProperty("Accept", "application/json")
      connection.outputStream.use { it.write(payload) }
      val code = connection.responseCode
      if (code != 200) throw IOException("详情接口 HTTP $code")
      return connection.inputStream.use { input ->
        val bytes = ByteArrayOutputStreamLimited(maxResponseBytes)
        copyLimited(input, bytes, maxResponseBytes.toLong(), cancellation)
        bytes.toString(Charsets.UTF_8.name())
      }
    } catch (error: IOException) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      throw error
    } finally {
      registration.close()
      runCatching { active.disconnect() }
    }
  }

  private fun openConnection(url: String): HttpURLConnection {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = connectTimeoutMs
    connection.readTimeout = readTimeoutMs
    connection.useCaches = false
    connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
    return connection
  }

  private fun copyLimited(
    input: InputStream,
    output: java.io.OutputStream,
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
      if (total > maxBytes) throw IOException("下载超过大小上限")
      output.write(buffer, 0, read)
    }
    return total
  }

  private class ByteArrayOutputStreamLimited(private val maxBytes: Int) : java.io.ByteArrayOutputStream() {
    override fun write(b: ByteArray, off: Int, len: Int) {
      if (size() + len > maxBytes) throw IOException("响应超过大小上限")
      super.write(b, off, len)
    }
  }

  private companion object {
    const val MAX_REDIRECTS = 5
  }
}
