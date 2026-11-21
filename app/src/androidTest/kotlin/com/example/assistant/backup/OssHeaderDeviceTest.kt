package com.example.assistant.backup

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.settings.RecordSettings
import java.io.InputStream
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 用本机裸 socket 抓 HttpOssClient 真正发出的字节，验证「签名 = 服务端收到的头」。
 *
 * 背景：Android 的 HttpURLConnection 会给不带 body 的 DELETE 补上
 * `Content-Type: application/x-www-form-urlencoded`，而我们按空串签名，
 * 真实 OSS 返回 `SignatureDoesNotMatch`（StringToSign 里那一行正是补出来的默认值）。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.backup.OssHeaderDeviceTest \\
 *   -e assistant.oss.headers true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class OssHeaderDeviceTest {
  private data class RawRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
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

  @Test
  fun bodylessRequestsSignWithEmptyContentType() {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.oss.headers true",
      args.getString("assistant.oss.headers") == "true",
    )

    val server = ServerSocket(0)
    val port = server.localPort
    val captured = mutableListOf<RawRequest>()
    val acceptor = thread(name = "oss-raw") {
      try {
        while (captured.size < 3) {
          server.accept().use { socket ->
            socket.soTimeout = 5_000
            val head = readHead(socket.getInputStream()) ?: return@use
            val raw = parse(head)
            readBody(socket.getInputStream(), raw.headers["content-length"]?.toInt() ?: 0)
            synchronized(captured) { captured += raw }
            socket.getOutputStream().apply {
              write(
                "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
                  .toByteArray(),
              )
              flush()
            }
          }
        }
      } finally {
        runCatching { server.close() }
      }
    }

    val client =
      // 路径带上 bucket，和虚拟主机风格下 OSS 看到的 `/<bucket>/<key>` 一致。
      HttpOssClient(
        settings = settings,
        urlBuilder = { s, key -> "http://127.0.0.1:$port/${s.bucket}/$key" },
      )
    client.put("backups/a.json", byteArrayOf(0x7b), "application/octet-stream")
    client.get("backups/a.json")
    client.delete("backups/a.json")
    acceptor.join(15_000)

    val requests = synchronized(captured) { captured.toList() }
    requests.forEach { Log.i(TAG, "raw ${it.method} ${it.path} headers=${it.headers}") }
    assertEquals("应抓到 PUT/GET/DELETE 三个请求", 3, requests.size)

    requests.forEach { raw ->
      val contentType = raw.headers["content-type"].orEmpty()
      assertEquals("PUT 用显式媒体类型", raw.method == "PUT", contentType.isNotEmpty())
      val key = raw.path.removePrefix("/${settings.bucket}/")
      val expected =
        OssV1Signer.authorization(
          settings.keyId,
          settings.secret,
          OssV1Signer.stringToSign(
            verb = raw.method,
            contentMd5Base64 = raw.headers["content-md5"].orEmpty(),
            contentType = contentType,
            date = raw.headers["date"].orEmpty(),
            bucket = settings.bucket,
            key = key,
          ),
        )
      assertEquals("${raw.method} 的签名必须等于按线上收到的头重算的结果", expected, raw.headers["authorization"])
      assertTrue("${raw.method} 必须带 Date", raw.headers["date"].orEmpty().endsWith("GMT"))
    }
  }

  private fun readHead(input: InputStream): String? {
    val builder = StringBuilder()
    while (!builder.endsWith("\r\n\r\n")) {
      val byte = input.read()
      if (byte < 0) return null
      builder.append(byte.toChar())
    }
    return builder.toString()
  }

  private fun readBody(input: InputStream, length: Int) {
    repeat(length) { if (input.read() < 0) return }
  }

  private fun parse(head: String): RawRequest {
    val lines = head.split("\r\n").filter { it.isNotEmpty() }
    val parts = lines.first().split(" ")
    val headers =
      lines.drop(1).mapNotNull { line ->
        val index = line.indexOf(':')
        if (index <= 0) null
        else line.substring(0, index).trim().lowercase() to line.substring(index + 1).trim()
      }.toMap()
    return RawRequest(method = parts[0], path = parts[1], headers = headers, body = ByteArray(0))
  }

  private companion object {
    const val TAG = "OssHeaders"
  }
}
