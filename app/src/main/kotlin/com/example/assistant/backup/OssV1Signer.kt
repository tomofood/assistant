package com.example.assistant.backup

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 阿里云 OSS V1 签名（README / AGENTS 定稿）。
 *
 * 待签串（4 个换行，GET/DELETE 的 Content-MD5 与 Content-Type 都是空行）：
 * ```
 * VERB
 * Content-MD5
 * Content-Type
 * Date
 * /<bucket>/<key>
 * ```
 * - Content-MD5 是 body MD5 的 **base64**（不是 hex）；GET/DELETE 为空串。
 * - Content-Type 为空串也必须参与签名；PUT 用 `application/json`。
 * - 请求不带任何查询串；列备份靠应用自己的 manifest。
 */
object OssV1Signer {
  fun contentMd5(body: ByteArray): String =
    Base64Codec.encode(MessageDigest.getInstance("MD5").digest(body))

  fun stringToSign(
    verb: String,
    contentMd5Base64: String,
    contentType: String,
    date: String,
    bucket: String,
    key: String,
  ): String = "$verb\n$contentMd5Base64\n$contentType\n$date\n/$bucket/$key"

  fun sign(secret: String, stringToSign: String): String {
    val mac = Mac.getInstance("HmacSHA1")
    mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA1"))
    return Base64Codec.encode(mac.doFinal(stringToSign.toByteArray(Charsets.UTF_8)))
  }

  fun authorization(keyId: String, secret: String, stringToSign: String): String =
    "OSS $keyId:${sign(secret, stringToSign)}"

  /** RFC 1123，英文星期/月份，固定 GMT。 */
  fun httpDate(instant: Instant): String =
    DATE_FORMATTER.format(instant)

  private val DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
      .withZone(ZoneOffset.UTC)
}

/**
 * 标准 Base64（带 padding）。不用 java.util.Base64：minSdk 24 上不是所有版本都有，
 * 也不用 android.util.Base64：JVM 单测是桩。实现很小，两端行为一致。
 */
internal object Base64Codec {
  private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

  fun encode(data: ByteArray): String {
    val out = StringBuilder((data.size + 2) / 3 * 4)
    var index = 0
    while (index < data.size) {
      val b0 = data[index].toInt() and 0xff
      val b1 = if (index + 1 < data.size) data[index + 1].toInt() and 0xff else 0
      val b2 = if (index + 2 < data.size) data[index + 2].toInt() and 0xff else 0

      out.append(ALPHABET[b0 ushr 2])
      out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
      out.append(if (index + 1 < data.size) ALPHABET[((b1 and 0x0f) shl 2) or (b2 ushr 6)] else '=')
      out.append(if (index + 2 < data.size) ALPHABET[b2 and 0x3f] else '=')
      index += 3
    }
    return out.toString()
  }
}
