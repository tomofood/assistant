package com.example.assistant.backup

import org.junit.Ignore
import org.junit.Test

/**
 * OSS V1 签名规则回归骨架（待业务实现后启用）。
 *
 * 待签串：VERB\nContent-MD5\nContent-Type\nDate\n/<bucket>/<key>
 *
 * 约束：
 * - Content-MD5 是 body MD5 的 base64，不是 hex。
 * - Content-Type 为空串也必须参与 GET/DELETE 签名。
 * - 任何请求都不带查询串；列备份靠应用自己的 manifest。
 */
@Ignore("待 OSS 签名实现后启用")
class OssV1SignatureTest {

  /** 签名样本：方法 / Content-MD5 / Content-Type / Date / bucket / key */
  private val signatureSamples =
    listOf(
      Sample("PUT", base64Md5 = "rL0Y20zC+Fzt72VPzMSk2A==", contentType = "application/octet-stream", date = "Wed, 18 Nov 2026 03:00:00 GMT", bucket = "demo", key = "backup/2026-11/manifest.json"),
      Sample("GET", base64Md5 = "", contentType = "", date = "Wed, 18 Nov 2026 03:00:01 GMT", bucket = "demo", key = "backup/2026-11/manifest.json"),
      Sample("DELETE", base64Md5 = "", contentType = "", date = "Wed, 18 Nov 2026 03:00:02 GMT", bucket = "demo", key = "backup/2026-11/old.xlsx"),
    )

  @Test
  fun `待签串拼接顺序与空 Content-Type`() {
    TODO("待签名实现：断言 GET/DELETE 的空 Content-Type 仍产生空行")
  }

  @Test
  fun `Content-MD5 必须用 base64 而非 hex`() {
    TODO("待签名实现：同一 body 的 base64 与 hex 签名结果必须不同")
  }

  @Test
  fun `请求路径不带查询串`() {
    TODO("待签名实现：key 中不应出现 ? 或签名参数")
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
