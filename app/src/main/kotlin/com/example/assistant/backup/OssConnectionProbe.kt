package com.example.assistant.backup

import com.example.assistant.data.settings.RecordSettings

/** 设置页保存 OSS 前的连通性探测：写 1 字节再删。 */
fun interface OssProbe {
  fun probe(settings: RecordSettings): Result<Unit>
}

class OssConnectionProbe(
  private val clientFactory: (RecordSettings) -> OssClient = { HttpOssClient(it) },
) : OssProbe {
  override fun probe(settings: RecordSettings): Result<Unit> =
    runCatching {
      val client = clientFactory(settings)
      val key = probeKey(settings.prefix)
      client.put(key, PROBE_BODY, PROBE_CONTENT_TYPE)
      client.delete(key)
    }

  private fun probeKey(prefix: String): String {
    val trimmed = prefix.trim().trim('/')
    return if (trimmed.isEmpty()) PROBE_NAME else "$trimmed/$PROBE_NAME"
  }

  private companion object {
    val PROBE_BODY = byteArrayOf(0)
    const val PROBE_NAME = ".oss-probe"
    const val PROBE_CONTENT_TYPE = "application/octet-stream"
  }
}
