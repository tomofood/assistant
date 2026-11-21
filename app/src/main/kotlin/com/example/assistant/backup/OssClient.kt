package com.example.assistant.backup

import com.example.assistant.data.settings.RecordSettings
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant

/** 只暴露备份需要的三个动作；便于单测用内存实现替换。 */
interface OssClient {
  /** 返回 HTTP 状态码。 */
  fun put(key: String, body: ByteArray, contentType: String): Int

  /** 404 返回 null；其它非 2xx 抛 [OssException]。 */
  fun get(key: String): ByteArray?

  /** 404 视为已不存在，返回 0；其它非 2xx 抛 [OssException]。 */
  fun delete(key: String): Int
}

class OssException(val status: Int, message: String, cause: Throwable? = null) :
  IOException(message, cause)

/**
 * 基于 HttpURLConnection 的 OSS 客户端（V1 签名）。
 *
 * 默认虚拟主机风格：`https://<bucket>.<endpoint-host>/<key>`；
 * 任何请求都不带查询串。[urlBuilder] 只用于单测指向本地 HTTP 服务。
 */
class HttpOssClient(
  private val settings: RecordSettings,
  private val clock: () -> Instant = { Instant.now() },
  private val urlBuilder: (RecordSettings, String) -> String = ::defaultUrl,
) : OssClient {
  override fun put(key: String, body: ByteArray, contentType: String): Int =
    request("PUT", key, body, contentType).status

  override fun get(key: String): ByteArray? {
    val response = request("GET", key, null, "")
    return if (response.status == HttpURLConnection.HTTP_NOT_FOUND) null else response.body
  }

  override fun delete(key: String): Int {
    val response = request("DELETE", key, null, "")
    return if (response.status == HttpURLConnection.HTTP_NOT_FOUND) 0 else response.status
  }

  private data class Response(val status: Int, val body: ByteArray)

  private fun request(
    verb: String,
    key: String,
    body: ByteArray?,
    contentType: String,
  ): Response {
    val encodedKey = encodeObjectKey(key)
    val url = urlBuilder(settings, encodedKey)
    val date = OssV1Signer.httpDate(clock())
    val contentMd5 = body?.let(OssV1Signer::contentMd5) ?: ""
    val signedContentType = if (body != null) contentType else ""
    val stringToSign =
      OssV1Signer.stringToSign(
        verb = verb,
        contentMd5Base64 = contentMd5,
        contentType = signedContentType,
        date = date,
        bucket = settings.bucket,
        key = encodedKey,
      )
    val authorization =
      OssV1Signer.authorization(settings.keyId, settings.secret, stringToSign)

    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    try {
      connection.requestMethod = verb
      connection.connectTimeout = CONNECT_TIMEOUT_MS
      connection.readTimeout = READ_TIMEOUT_MS
      connection.setRequestProperty("Date", date)
      connection.setRequestProperty("Authorization", authorization)
      // 无 body 的 GET/DELETE 必须显式写空 Content-Type：Android 的
      // HttpURLConnection 会自己补默认值 application/x-www-form-urlencoded，
      // 而签名用的是空串，OSS 侧就会 SignatureDoesNotMatch。
      connection.setRequestProperty("Content-Type", signedContentType)
      if (body != null) {
        connection.setRequestProperty("Content-MD5", contentMd5)
        connection.doOutput = true
      }

      if (body != null) {
        connection.outputStream.use { it.write(body) }
      }

      val status = connection.responseCode
      val stream = if (status in 200..299) connection.inputStream else connection.errorStream
      val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
      if (status !in 200..299 && status != HttpURLConnection.HTTP_NOT_FOUND) {
        throw OssException(
          status,
          "OSS $verb $key 失败：HTTP $status ${bytes.decodeToString().take(800)}",
        )
      }
      return Response(status, bytes)
    } finally {
      connection.disconnect()
    }
  }

  companion object {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    private fun defaultUrl(settings: RecordSettings, encodedKey: String): String {
      val endpoint = settings.endpoint.trim().trimEnd('/')
      val scheme =
        when {
          endpoint.startsWith("http://") -> "http"
          endpoint.startsWith("https://") -> "https"
          else -> "https"
        }
      val host = endpoint.removePrefix("https://").removePrefix("http://").substringBefore('/')
      return "$scheme://${settings.bucket}.$host/$encodedKey"
    }

    /** 保留 unreserved 与 `/`，其余按 UTF-8 百分号编码；请求与签名共用同一个串。 */
    fun encodeObjectKey(key: String): String {
      val bytes = key.toByteArray(Charsets.UTF_8)
      val out = StringBuilder(bytes.size + 16)
      bytes.forEach { byte ->
        val value = byte.toInt() and 0xff
        val char = value.toChar()
        if (
          char in 'A'..'Z' ||
            char in 'a'..'z' ||
            char in '0'..'9' ||
            char == '-' ||
            char == '_' ||
            char == '.' ||
            char == '~' ||
            char == '/'
        ) {
          out.append(char)
        } else {
          out.append('%')
          out.append(HEX[value ushr 4])
          out.append(HEX[value and 0x0f])
        }
      }
      return out.toString()
    }

    private const val HEX = "0123456789ABCDEF"
  }
}
