package com.example.assistant.mail

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

  @Test
  fun `endRun 只清运行期暂存，archives 与 exports 保留`() {
    val root = temp.newFolder("files")
    val workspace = DownloadWorkspace(root)
    workspace.ensureDirs()
    File(workspace.invoicesDir, "a.pdf").writeText("invoice")
    File(workspace.extractedDir, "b.pdf").writeText("extracted")
    File(workspace.archivesDir, "bundle.zip").writeText("zip")
    val exports = File(root, "exports").apply { mkdirs() }
    File(exports, "统计.xlsx").writeText("user data")

    workspace.endRun()

    assertEquals(0, countFiles(workspace.invoicesDir))
    assertEquals(0, countFiles(workspace.extractedDir))
    assertTrue(File(workspace.archivesDir, "bundle.zip").isFile)
    assertTrue(File(exports, "统计.xlsx").isFile)
  }

  @Test
  fun `清理临时文件删三处目录并返回释放字节数`() {
    val root = temp.newFolder("files")
    val workspace = DownloadWorkspace(root)
    workspace.ensureDirs()
    File(workspace.invoicesDir, "a.pdf").writeBytes(ByteArray(3))
    File(workspace.extractedDir, "b.pdf").writeBytes(ByteArray(4))
    File(workspace.archivesDir, "c.zip").writeBytes(ByteArray(5))
    val exports = File(root, "exports").apply { mkdirs() }
    File(exports, "统计.xlsx").writeBytes(ByteArray(6))
    val photos = File(root, "photos").apply { mkdirs() }
    File(photos, "现场.jpg").writeBytes(ByteArray(7))

    val freed = workspace.clearTemporaryFiles()

    assertEquals(12L, freed)
    assertEquals(0, countFiles(workspace.invoicesDir))
    assertEquals(0, countFiles(workspace.extractedDir))
    assertEquals(0, countFiles(workspace.archivesDir))
    assertTrue(workspace.invoicesDir.isDirectory)
    assertTrue(workspace.extractedDir.isDirectory)
    assertTrue(workspace.archivesDir.isDirectory)
    assertTrue(File(exports, "统计.xlsx").isFile)
    assertTrue(File(photos, "现场.jpg").isFile)
  }

  @Test
  fun `冷启动只清 archives，不碰 exports`() {
    val root = temp.newFolder("files")
    val workspace = DownloadWorkspace(root)
    workspace.ensureDirs()
    File(workspace.archivesDir, "old.zip").writeText("zip")
    File(workspace.archivesDir, "half.zip.part").writeText("part")
    val exports = File(root, "exports").apply { mkdirs() }
    File(exports, "统计.xlsx").writeText("user data")

    val deleted = workspace.pruneSharedArtifacts()

    assertEquals(2, deleted)
    assertEquals(0, workspace.archivesDir.listFiles().orEmpty().size)
    assertTrue(File(exports, "统计.xlsx").isFile)
    assertTrue(workspace.archivesDir.isDirectory)
    assertFalse(File(workspace.archivesDir, "old.zip").exists())
  }

  private fun countFiles(dir: File): Int = dir.walkTopDown().count { it.isFile }
}
