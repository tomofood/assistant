package com.example.assistant.backup

import java.time.Instant
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** OSS V1 签名规则（AGENTS 定稿）。 */
class OssV1SignatureTest {
  private val samples =
    listOf(
      Sample("PUT", "rL0Y20zC+Fzt72VPzMSk2A==", "application/octet-stream", "Wed, 18 Nov 2026 03:00:00 GMT", "demo", "backup/2026-11/manifest.json"),
      Sample("GET", "", "", "Wed, 18 Nov 2026 03:00:01 GMT", "demo", "backup/2026-11/manifest.json"),
      Sample("DELETE", "", "", "Wed, 18 Nov 2026 03:00:02 GMT", "demo", "backup/2026-11/old.xlsx"),
    )

  @Test
  fun `待签串拼接顺序与空 Content-Type`() {
    val get = samples[1]
    assertEquals(
      "GET\n\n\nWed, 18 Nov 2026 03:00:01 GMT\n/demo/backup/2026-11/manifest.json",
      OssV1Signer.stringToSign(get.verb, get.base64Md5, get.contentType, get.date, get.bucket, get.key),
    )
    val delete = samples[2]
    assertEquals(
      "DELETE\n\n\nWed, 18 Nov 2026 03:00:02 GMT\n/demo/backup/2026-11/old.xlsx",
      OssV1Signer.stringToSign(delete.verb, delete.base64Md5, delete.contentType, delete.date, delete.bucket, delete.key),
    )
  }

  @Test
  fun `HMAC-SHA1 签名向量`() {
      val expected =
        listOf(
          "DbBBI7z1dBYIvRm5GyQr5V1aWcQ=",
          "IZGLsprLkLo5Y6inKcUg+KRAypo=",
          "FkCplLAI5RWDErieQf2VQPOjbgg=",
        )
    samples.forEachIndexed { index, sample ->
      val stringToSign =
        OssV1Signer.stringToSign(sample.verb, sample.base64Md5, sample.contentType, sample.date, sample.bucket, sample.key)
      assertEquals(expected[index], OssV1Signer.sign("test-secret", stringToSign))
    }
  }

  @Test
  fun `Content-MD5 必须用 base64 而非 hex`() {
    val body = "hello".encodeToByteArray()
    val base64 = OssV1Signer.contentMd5(body)
    val hex = java.security.MessageDigest.getInstance("MD5").digest(body).joinToString("") { "%02x".format(it) }

    assertEquals("XUFAKrxLKna5cZ2REBfFkg==", base64)
    assertNotEquals(base64, hex)
    val stringToSign = OssV1Signer.stringToSign("PUT", base64, "application/json", "date", "demo", "a.json")
    val stringWithHex = OssV1Signer.stringToSign("PUT", hex, "application/json", "date", "demo", "a.json")
    assertNotEquals(
      OssV1Signer.sign("test-secret", stringToSign),
      OssV1Signer.sign("test-secret", stringWithHex),
    )
  }

  @Test
  fun `请求路径不带查询串`() {
    samples.forEach { sample ->
      val stringToSign =
        OssV1Signer.stringToSign(sample.verb, sample.base64Md5, sample.contentType, sample.date, sample.bucket, sample.key)
      assertFalse(stringToSign.contains("?"))
      assertTrue(stringToSign.endsWith("/${sample.bucket}/${sample.key}"))
    }
  }

  @Test
  fun `Date 头是英文 RFC1123 GMT`() {
    assertEquals(
      "Wed, 18 Nov 2026 03:00:00 GMT",
      OssV1Signer.httpDate(Instant.parse("2026-11-18T03:00:00Z")),
    )
  }

  @Test
  fun `base64 编码与 JDK 一致`() {
    val values =
      listOf(
        ByteArray(0),
        "hello".encodeToByteArray(),
        ByteArray(256) { it.toByte() },
      )
    values.forEach { bytes ->
      assertEquals(Base64.getEncoder().encodeToString(bytes), Base64Codec.encode(bytes))
    }
  }

  private data class Sample(
    val verb: String,
    val base64Md5: String,
    val contentType: String,
    val date: String,
    val bucket: String,
    val key: String,
  )
}
