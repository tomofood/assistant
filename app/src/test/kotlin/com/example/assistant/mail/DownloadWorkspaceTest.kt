package com.example.assistant.mail

import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadWorkspaceTest {
  @get:Rule
  val temp = TemporaryFolder()

  @Test
  fun `同名且字节数吻合才算完整`() {
    val dir = temp.newFolder("downloads")
    File(dir, "invoice.pdf").writeBytes(ByteArray(3))

    assertNotNull(findCompleteFile(dir, "invoice.pdf", 3))
    assertNull(findCompleteFile(dir, "invoice.pdf", 4))
    assertNull(findCompleteFile(dir, "invoice.pdf", -1))
  }

  @Test
  fun `半截文件不复用`() {
    val dir = temp.newFolder("downloads")
    File(dir, "invoice.pdf").writeBytes(ByteArray(2))

    assertNull(findCompleteFile(dir, "invoice.pdf", 10))
  }
}
