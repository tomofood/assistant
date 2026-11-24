package com.example.assistant.share

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 分享只走系统面板：受理即成功，拉不起则给出可见原因。 */
class ShareCoordinatorTest {
  @Test
  fun `系统面板受理时返回成功`() {
    val system = FakeSystem()
    val file = tempFile()

    val outcome = ShareCoordinator(system).share(file)

    assertTrue(outcome.accepted)
    assertNull(outcome.reason)
    assertTrue(outcome.message.contains(file.name))
    assertSame(file, system.launched)
    assertEquals("application/zip", system.mime)
  }

  @Test
  fun `系统面板拉不起时accepted为false`() {
    val system = FakeSystem(ok = false)

    val outcome = ShareCoordinator(system).share(tempFile())

    assertFalse(outcome.accepted)
    assertEquals("系统分享未能拉起", outcome.reason)
    assertTrue(outcome.message.contains("分享失败"))
  }

  @Test
  fun `自定义mime原样传给系统面板`() {
    val system = FakeSystem()

    ShareCoordinator(system).share(tempFile(), mime = "application/pdf")

    assertEquals("application/pdf", system.mime)
  }

  @Test
  fun `自定义标题原样传给系统面板`() {
    val system = FakeSystem()

    ShareCoordinator(system).share(tempFile(), chooserTitle = "分享工作记录")

    assertEquals("分享工作记录", system.title)
  }

  private fun tempFile(bytes: Int = 4): File {
    val file = Files.createTempFile("share-test", ".zip").toFile()
    file.writeBytes(ByteArray(bytes))
    file.deleteOnExit()
    return file
  }

  private class FakeSystem(private val ok: Boolean = true) : SystemShareLauncher {
    var launched: File? = null
    var mime: String? = null
    var title: String? = null

    override fun launch(file: File, mime: String, chooserTitle: String): Boolean {
      launched = file
      this.mime = mime
      title = chooserTitle
      return ok
    }
  }
}