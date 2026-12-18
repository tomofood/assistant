package com.example.assistant.mail

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 本地导入暂存只清理 cacheDir/local_invoice_import，不碰其他目录。 */
class LocalImportWorkspaceTest {
  @Test
  fun `新会话清掉旧会话且 prune 不碰其他缓存`() {
    val cacheDir = Files.createTempDirectory("local-import-cache").toFile()
    try {
      val other = File(cacheDir, "other-cache.bin").apply { writeText("keep") }
      val first = LocalImportWorkspace.newSession(cacheDir)
      val firstFile = File(first, "inputs/a.pdf").apply {
        parentFile?.mkdirs()
        writeText("old")
      }
      assertTrue(firstFile.isFile)

      val second = LocalImportWorkspace.newSession(cacheDir)
      assertFalse(first.exists())
      assertEquals(second, File(LocalImportWorkspace.root(cacheDir), second.name))

      val secondFile = File(second, "inputs/b.pdf").apply {
        parentFile?.mkdirs()
        writeText("new")
      }
      assertTrue(secondFile.isFile)

      val pruned = LocalImportWorkspace.prune(cacheDir)
      assertTrue(pruned >= 1)
      assertFalse(second.exists())
      assertFalse(LocalImportWorkspace.root(cacheDir).exists())
      assertTrue(other.isFile)
      assertEquals("keep", other.readText())
    } finally {
      cacheDir.deleteRecursively()
    }
  }
}
