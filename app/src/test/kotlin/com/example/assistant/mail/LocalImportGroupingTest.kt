package com.example.assistant.mail

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** 本地同名 PDF 与 OFD/XML 归为同一 uid 交给 InvoiceGrouper 配对；不同名与 ZIP 不猜。 */
class LocalImportGroupingTest {
  private fun staged(name: String) = LocalStagedFile(name, File(name), 1L)

  private fun names(groups: List<List<LocalStagedFile>>): List<List<String>> =
    groups.map { group -> group.map { it.fileName } }

  @Test
  fun `同名 PDF 与 OFD 归为一组且忽略大小写`() {
    val groups =
      LocalImportInputGrouper.group(
        listOf(staged("测试发票.pdf"), staged("测试发票.OFD"), staged("另一张.pdf"))
      )
    assertEquals(
      listOf(listOf("测试发票.pdf", "测试发票.OFD"), listOf("另一张.pdf")),
      names(groups),
    )
  }

  @Test
  fun `同名 XML 与多个 PDF 同组交给分组器处理`() {
    val groups =
      LocalImportInputGrouper.group(
        listOf(staged("发票.xml"), staged("发票.pdf"), staged("发票.PDF"))
      )
    assertEquals(listOf(listOf("发票.xml", "发票.pdf", "发票.PDF")), names(groups))
  }

  @Test
  fun `仅 OFD 单独成组且不同名不配对`() {
    val groups =
      LocalImportInputGrouper.group(
        listOf(staged("发票.pdf"), staged("其他.ofd"), staged("孤立.xml"))
      )
    assertEquals(
      listOf(listOf("发票.pdf"), listOf("其他.ofd"), listOf("孤立.xml")),
      names(groups),
    )
  }

  @Test
  fun `ZIP 与同名 PDF 不配对`() {
    val groups =
      LocalImportInputGrouper.group(listOf(staged("发票.zip"), staged("发票.pdf")))
    assertEquals(listOf(listOf("发票.zip"), listOf("发票.pdf")), names(groups))
  }

  @Test
  fun `分组保持输入顺序`() {
    val groups =
      LocalImportInputGrouper.group(
        listOf(staged("b.pdf"), staged("a.pdf"), staged("a.ofd"), staged("b.ofd"))
      )
    assertEquals(
      listOf(listOf("b.pdf", "b.ofd"), listOf("a.pdf", "a.ofd")),
      names(groups),
    )
  }
}
