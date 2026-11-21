package com.example.assistant.share

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 分享回退矩阵：任一微信前置条件不满足都必须落到系统面板，且原因可见。 */
class ShareCoordinatorTest {
  @Test
  fun `AppID未配置直接回退系统`() {
    val wechat = FakeWeChat(appId = "")
    val system = FakeSystem()
    val file = tempFile()

    val outcome = coordinator(wechat, system).share(file)

    assertEquals(ShareChannel.SYSTEM, outcome.channel)
    assertTrue(outcome.accepted)
    assertEquals("AppID 未配置", outcome.reason)
    assertTrue(outcome.message.contains("AppID 未配置"))
    assertSame(file, system.launched)
    assertFalse(wechat.registered)
  }

  @Test
  fun `微信未安装回退系统`() {
    val wechat = FakeWeChat(installed = false)
    val system = FakeSystem()

    val outcome = coordinator(wechat, system).share(tempFile())

    assertEquals(ShareChannel.SYSTEM, outcome.channel)
    assertEquals("微信未安装", outcome.reason)
    assertTrue(system.launched != null)
  }

  @Test
  fun `微信版本过低回退系统`() {
    val wechat = FakeWeChat(api = ShareCoordinator.MIN_WECHAT_SUPPORT_API - 1)
    val system = FakeSystem()

    val outcome = coordinator(wechat, system).share(tempFile())

    assertEquals("微信版本过低", outcome.reason)
    assertEquals(ShareChannel.SYSTEM, outcome.channel)
  }

  @Test
  fun `registerApi失败回退系统`() {
    val wechat = FakeWeChat(registerOk = false)
    val system = FakeSystem()

    val outcome = coordinator(wechat, system).share(tempFile())

    assertEquals("registerApi 失败", outcome.reason)
    assertTrue(wechat.registered)
    assertTrue(system.launched != null)
  }

  @Test
  fun `ZIP超过阈值直接回退系统`() {
    val wechat = FakeWeChat()
    val system = FakeSystem()
    val file = tempFile(bytes = 11)

    val outcome = ShareCoordinator(wechat, system, maxWechatBytes = 10).share(file)

    assertTrue(outcome.reason!!.startsWith("ZIP 超过"))
    assertSame(file, system.launched)
    assertNull(wechat.sent)
    assertFalse(wechat.registered)
  }

  @Test
  fun `sendReq返回false回退系统`() {
    val wechat = FakeWeChat(sendOk = false)
    val system = FakeSystem()
    val file = tempFile()

    val outcome = coordinator(wechat, system).share(file)

    assertEquals("微信未受理分享请求", outcome.reason)
    assertSame(file, wechat.sent)
    assertSame(file, system.launched)
  }

  @Test
  fun `微信受理时不拉起系统面板`() {
    val wechat = FakeWeChat()
    val system = FakeSystem()
    val file = tempFile()

    val outcome = coordinator(wechat, system).share(file)

    assertEquals(ShareChannel.WECHAT_SESSION, outcome.channel)
    assertTrue(outcome.accepted)
    assertNull(outcome.reason)
    assertTrue(outcome.message.contains("已交给微信会话"))
    assertSame(file, wechat.sent)
    assertNull(system.launched)
  }

  @Test
  fun `系统面板也拉不起时accepted为false`() {
    val wechat = FakeWeChat(appId = "")
    val system = FakeSystem(ok = false)

    val outcome = coordinator(wechat, system).share(tempFile())

    assertFalse(outcome.accepted)
    assertEquals(ShareChannel.SYSTEM, outcome.channel)
    assertTrue(outcome.reason!!.contains("系统分享也未能拉起"))
    assertTrue(outcome.message.contains("分享失败"))
  }

  private fun coordinator(wechat: WeChatGateway, system: SystemShareLauncher) =
    ShareCoordinator(wechat, system)

  private fun tempFile(bytes: Int = 4): File {
    val file = Files.createTempFile("share-test", ".zip").toFile()
    file.writeBytes(ByteArray(bytes))
    file.deleteOnExit()
    return file
  }

  private class FakeWeChat(
    override val appId: String = "wx_test",
    private val installed: Boolean = true,
    private val api: Int = ShareCoordinator.MIN_WECHAT_SUPPORT_API,
    private val registerOk: Boolean = true,
    private val sendOk: Boolean = true,
  ) : WeChatGateway {
    var registered = false
    var sent: File? = null

    override fun isInstalled(): Boolean = installed

    override fun supportApi(): Int = api

    override fun register(): Boolean {
      registered = true
      return registerOk
    }

    override fun sendFile(file: File): Boolean {
      sent = file
      return sendOk
    }
  }

  private class FakeSystem(private val ok: Boolean = true) : SystemShareLauncher {
    var launched: File? = null
    var mime: String? = null

    override fun launch(file: File, mime: String): Boolean {
      launched = file
      this.mime = mime
      return ok
    }
  }
}
