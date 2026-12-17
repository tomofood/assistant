package com.example.assistant.mail

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * 51发票（dzfp@51fapiao.cloud）通知邮件的正文链接识别与 PDF 下载。
 *
 * 样本有两种形态：带 PDF 附件（走既有附件链路，不访问正文链接）；或只有 HTML 正文，
 * “点击以下网址，下载此发票”指向 dlj.51fapiao.cn / a.51fapiao.cn 的直链，GET 直接返回 PDF。
 * 下载结果只接受 PDF（魔数 %PDF-），HTML 错误页、APK、EXE 等一律丢弃。
 */
internal object FiftyOneInvoice {
  const val STABLE_ID_PREFIX = "51fapiao:"
  private const val SENDER_DOMAIN = "51fapiao.cloud"
  private val LINK_HOSTS = setOf("dlj.51fapiao.cn", "a.51fapiao.cn")
  private val REJECTED_EXTENSIONS = setOf("apk", "exe", "html", "htm", "js")
  private val HREF_REGEX =
    Regex("""href\s*=\s*(['"])(.*?)\1""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
  private val INVOICE_NUMBER_REGEX = Regex("""发票号码\s*[:：]\s*(\d+)""")

  fun stableId(uid: Long, index: Int): String = "$STABLE_ID_PREFIX$uid:$index"

  fun isStableId(stableId: String): Boolean = stableId.startsWith(STABLE_ID_PREFIX)

  fun isFromFiftyOne(addresses: List<String?>): Boolean =
    addresses.any { address ->
      address?.trim()?.substringAfterLast('@', "")?.lowercase() == SENDER_DOMAIN
    }

  /** 只从 href 取 51发票白名单域名下的链接；同一链接去重，多个不同候选返回 null（不猜）。 */
  fun extractSingleDownloadLink(html: String): String? {
    val links = LinkedHashSet<String>()
    HREF_REGEX.findAll(html).forEach { match ->
      val raw = decodeHtmlEntities(match.groupValues[2]).replace(Regex("\\s+"), "")
      val uri = parseHttpsUri(raw) ?: return@forEach
      if (uri.host?.lowercase() !in LINK_HOSTS) return@forEach
      links += uri.toString()
    }
    return links.singleOrNull()
  }

  fun fileNameFromSubject(subject: String?, uid: Long): String {
    val number = subject?.let { INVOICE_NUMBER_REGEX.find(it)?.groupValues?.getOrNull(1) }
    return if (!number.isNullOrBlank()) "51fapiao-$number.pdf" else "51fapiao-$uid.pdf"
  }

  fun isAllowedPageUrl(url: String): Boolean {
    val uri = parseHttpsUri(url) ?: return false
    if (uri.host?.lowercase() !in LINK_HOSTS) return false
    val path = uri.path.orEmpty().lowercase()
    val extension = path.substringAfterLast('/', "").substringAfterLast('.', "")
    return extension !in REJECTED_EXTENSIONS
  }

  /** 落盘最终闸门：只接受 PDF 魔数。 */
  fun matchesPdf(file: File): Boolean {
    if (!file.isFile || file.length() <= 0L) return false
    val magic = "%PDF-".toByteArray(Charsets.US_ASCII)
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
    return read == magic.size && head.contentEquals(magic)
  }

  private fun parseHttpsUri(raw: String): URI? {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    if (uri.host.isNullOrBlank()) return null
    return uri
  }

  private fun decodeHtmlEntities(value: String): String =
    value
      .replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
}

internal class FiftyOneInvoiceFetcher(
  private val maxDownloadBytes: Long = 40L * 1024 * 1024,
  private val connectTimeoutMs: Int = 15_000,
  private val readTimeoutMs: Int = 20_000,
) {
  /** 下载并校验 PDF 魔数；非 PDF 抛 IOException，由调用方清理半成品并记 warning。 */
  fun download(url: String, dest: File, cancellation: ReadCancellation): Long {
    var active: HttpURLConnection? = null
    val registration = cancellation.onCancel { runCatching { active?.disconnect() } }
    try {
      var current = url
      var hops = 0
      while (true) {
        cancellation.throwIfCancelled()
        if (!FiftyOneInvoice.isAllowedPageUrl(current)) {
          throw IOException("51发票下载地址不在允许范围")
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
      if (!FiftyOneInvoice.matchesPdf(dest)) {
        throw IOException("下载结果不是有效的 PDF，已丢弃")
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

  private fun openConnection(url: String): HttpURLConnection {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = connectTimeoutMs
    connection.readTimeout = readTimeoutMs
    connection.useCaches = false
    // 51发票对浏览器 UA 返回 HTML 下载引导页；用非浏览器 UA 才直接返回 PDF（实测 Dalvik/curl 均可）。
    connection.setRequestProperty("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 10)")
    return connection
  }

  private fun copyLimited(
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
      if (total > maxBytes) throw IOException("下载超过大小上限")
      output.write(buffer, 0, read)
    }
    return total
  }

  private companion object {
    const val MAX_REDIRECTS = 5
  }
}
