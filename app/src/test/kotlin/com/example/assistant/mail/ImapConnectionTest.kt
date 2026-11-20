package com.example.assistant.mail

import org.junit.Ignore
import org.junit.Test

/**
 * IMAP 连接骨架（待连接实现后启用）。
 *
 * 约束：
 * - 只连 imap.qq.com:993，SSL/TLS，禁止明文。
 * - 授权码只能来自加密存储（DataStore + Tink），不得写日志。
 */
@Ignore("待 Jakarta Mail 连接实现后启用")
class ImapConnectionTest {

  private val expectedHost = "imap.qq.com"
  private val expectedPort = 993

  @Test
  fun `连接参数固定为 imap qq com 993 且启用 SSL`() {
    TODO("待连接实现：断言 host/port 与 mail.imaps.ssl.enable=true")
  }

  @Test
  fun `拒绝非 993 或明文配置`() {
    TODO("待连接实现：传入 143 或 ssl=false 必须抛异常")
  }

  @Test
  fun `授权码不得进入日志`() {
    TODO("待日志脱敏实现：日志中只允许出现 maskSecret 后的值")
  }
}
