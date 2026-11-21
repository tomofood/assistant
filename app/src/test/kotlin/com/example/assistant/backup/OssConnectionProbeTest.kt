package com.example.assistant.backup

import com.example.assistant.data.settings.RecordSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OssConnectionProbeTest {
  private class FakeClient : OssClient {
    val puts = mutableListOf<Pair<String, ByteArray>>()
    val deletes = mutableListOf<String>()

    override fun put(key: String, body: ByteArray, contentType: String): Int {
      puts += key to body
      return 200
    }

    override fun get(key: String): ByteArray? = null

    override fun delete(key: String): Int {
      deletes += key
      return 204
    }
  }

  private fun settings(prefix: String) =
    RecordSettings("https://oss.example.com", "bucket", prefix, "key-id", "secret")

  @Test
  fun `写一字节探针后删除`() {
    val client = FakeClient()
    val result = OssConnectionProbe { client }.probe(settings("prefix"))

    assertTrue(result.isSuccess)
    assertEquals("prefix/.oss-probe", client.puts.single().first)
    assertEquals(1, client.puts.single().second.size)
    assertEquals("prefix/.oss-probe", client.deletes.single())
  }

  @Test
  fun `无前缀时探针在根目录`() {
    val client = FakeClient()
    OssConnectionProbe { client }.probe(settings(""))

    assertEquals(".oss-probe", client.puts.single().first)
    assertEquals(".oss-probe", client.deletes.single())
  }
}
