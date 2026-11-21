package com.example.assistant.backup

import com.example.assistant.data.settings.RecordSettings
import com.sun.net.httpserver.Headers
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 用本地 HTTP 服务验证真实请求头/路径/签名，不访问公网。 */
class HttpOssClientTest {
  private lateinit var server: HttpServer
  private val captured = mutableListOf<Captured>()

  private data class Captured(
    val method: String,
    val path: String,
    val headers: Headers,
    val body: ByteArray,
  )

  private val settings =
    RecordSettings(
      endpoint = "http://127.0.0.1",
      bucket = "demo",
      prefix = "",
      keyId = "test-id",
      secret = "test-secret",
    )

  @Before
  fun setUp() {
    server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      val body = exchange.requestBody.readBytes()
      val path = exchange.requestURI.path.removePrefix("/")
      captured += Captured(exchange.requestMethod, path, exchange.requestHeaders, body)
      val status = if (path.contains("missing")) 404 else 200
      val response = if (status == 200) "ok".toByteArray() else ByteArray(0)
      if (response.isEmpty()) {
        exchange.sendResponseHeaders(status, -1)
        exchange.close()
      } else {
        exchange.sendResponseHeaders(status, response.size.toLong())
        exchange.responseBody.use { it.write(response) }
      }
    }
    server.start()
  }

  @After
  fun tearDown() {
    server.stop(0)
  }

  private fun client() =
    HttpOssClient(
      settings = settings,
      clock = { Instant.parse("2026-11-18T03:00:00Z") },
      urlBuilder = { _, key -> "http://127.0.0.1:${server.address.port}/$key" },
    )

  @Test
  fun `PUT 带 base64 MD5 与签名，GET DELETE 空头也参与签名`() {
    val body = "{\"a\":1}".encodeToByteArray()
    assertEquals(200, client().put("backups/a.json", body, "application/json"))

    val put = captured.last()
    assertEquals("PUT", put.method)
    assertEquals("backups/a.json", put.path)
    assertArrayEquals(body, put.body)
    assertEquals("application/json", put.headers.getFirst("Content-Type"))
    assertEquals(OssV1Signer.contentMd5(body), put.headers.getFirst("Content-MD5"))
    assertEquals("Wed, 18 Nov 2026 03:00:00 GMT", put.headers.getFirst("Date"))
    val putString =
      OssV1Signer.stringToSign(
        "PUT",
        OssV1Signer.contentMd5(body),
        "application/json",
        put.headers.getFirst("Date"),
        "demo",
        "backups/a.json",
      )
    assertEquals(
      "OSS test-id:${OssV1Signer.sign("test-secret", putString)}",
      put.headers.getFirst("Authorization"),
    )

    assertEquals("ok", client().get("backups/a.json")!!.decodeToString())
    val get = captured.last()
    assertEquals("GET", get.method)
    assertTrue(
      "GET 的 Content-Type 必须为空串（Android 会补默认值时也得压住）",
      get.headers.getFirst("Content-Type").isNullOrEmpty(),
    )
    assertNull("GET 不发送 Content-MD5", get.headers.getFirst("Content-MD5"))
    val getString =
      OssV1Signer.stringToSign(
        "GET",
        "",
        "",
        get.headers.getFirst("Date"),
        "demo",
        "backups/a.json",
      )
    assertEquals(
      "OSS test-id:${OssV1Signer.sign("test-secret", getString)}",
      get.headers.getFirst("Authorization"),
    )

    assertNull(client().get("backups/missing.json"))
    assertEquals(0, client().delete("backups/missing.json"))
    val delete = captured.last()
    assertTrue(
      "DELETE 的 Content-Type 必须为空串",
      delete.headers.getFirst("Content-Type").isNullOrEmpty(),
    )
    val deleteString =
      OssV1Signer.stringToSign(
        "DELETE",
        "",
        "",
        delete.headers.getFirst("Date"),
        "demo",
        "backups/missing.json",
      )
    assertEquals(
      "OSS test-id:${OssV1Signer.sign("test-secret", deleteString)}",
      delete.headers.getFirst("Authorization"),
    )
  }

  @Test
  fun `对象键按路径段百分号编码`() {
    assertEquals("a/b%20c.json", HttpOssClient.encodeObjectKey("a/b c.json"))
    assertEquals("%E5%8F%91%E7%A5%A8/2026.json", HttpOssClient.encodeObjectKey("发票/2026.json"))
  }
}
