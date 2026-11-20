package com.example.assistant.invoice

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InvoiceGrouperTest {
  @get:Rule
  val temp = TemporaryFolder()

  private lateinit var invoicesDir: File
  private lateinit var extractedDir: File
  private lateinit var grouper: InvoiceGrouper

  @Before
  fun setUp() {
    invoicesDir = temp.newFolder("invoices")
    extractedDir = temp.newFolder("extracted")
    grouper = InvoiceGrouper(invoicesDir, extractedDir)
  }

  @Test
  fun `单 PDF 生成类型 1 并落到哈希目录`() {
    val pdf = attachment(1, 0, "invoice.pdf", byteArrayOf(1, 2, 3))

    val result = grouper.group(listOf(pdf))

    assertEquals(1, result.invoices.size)
    val invoice = result.invoices.single()
    assertEquals(InvoiceSourceType.PDF_ONLY, invoice.sourceType)
    assertEquals(pdf.contentHash, invoice.contentHash)
    assertEquals(pdf.contentHash, invoice.stableId)
    assertEquals(null, invoice.parsedFrom)
    assertTrue(File(invoicesDir, invoice.stableId).resolve("invoice.pdf").isFile)
  }

  @Test
  fun `多个 PDF 且无元数据全部按类型 1`() {
    val first = attachment(1, 0, "a.pdf", byteArrayOf(1))
    val second = attachment(1, 1, "b.pdf", byteArrayOf(2))

    val result = grouper.group(listOf(first, second))

    assertEquals(2, result.invoices.size)
    assertEquals(InvoiceSourceType.PDF_ONLY, result.invoices[0].sourceType)
    assertEquals(InvoiceSourceType.PDF_ONLY, result.invoices[1].sourceType)
    assertTrue(result.invoices.all { it.parsedFrom == null })
  }

  @Test
  fun `一个 PDF 加一个 OFD 直接配对为类型 2`() {
    val pdf = attachment(1, 0, "invoice.pdf", byteArrayOf(1, 2, 3))
    val ofd = attachment(1, 1, "invoice.ofd", byteArrayOf(4, 5))

    val result = grouper.group(listOf(pdf, ofd))

    assertEquals(1, result.invoices.size)
    val invoice = result.invoices.single()
    assertEquals(InvoiceSourceType.PDF_WITH_OFD, invoice.sourceType)
    assertEquals("invoice.ofd", invoice.parsedFrom)
    assertTrue(File(invoicesDir, invoice.stableId).resolve("invoice.ofd").isFile)
    assertTrue(result.infos.isEmpty())
    assertTrue(result.warnings.isEmpty())
  }

  @Test
  fun `PDF 同时有 OFD 与 XML 时 OFD 优先且多余 XML 只记 info`() {
    val pdf = attachment(2, 0, "26117000001050918398.pdf", byteArrayOf(1))
    val xml = attachment(2, 1, "26117000001050918398.xml", byteArrayOf(2))
    val ofd = attachment(2, 2, "26117000001050918398.ofd", byteArrayOf(3))

    val result = grouper.group(listOf(pdf, xml, ofd))

    assertEquals(1, result.invoices.size)
    assertEquals(InvoiceSourceType.PDF_WITH_OFD, result.invoices.single().sourceType)
    assertEquals("26117000001050918398.ofd", result.invoices.single().parsedFrom)
    assertEquals(1, result.infos.size)
    assertTrue(result.infos.single().contains(".xml"))
    assertTrue(result.warnings.isEmpty())
  }

  @Test
  fun `PDF 只配 XML 时 parsedFrom 落到 XML`() {
    val pdf = attachment(3, 0, "x.pdf", byteArrayOf(1))
    val xml = attachment(3, 1, "x.xml", byteArrayOf(2))

    val result = grouper.group(listOf(pdf, xml))

    assertEquals(InvoiceSourceType.PDF_WITH_OFD, result.invoices.single().sourceType)
    assertEquals("x.xml", result.invoices.single().parsedFrom)
  }

  @Test
  fun `顶层多个 PDF 带元数据时全部按类型 1 且元数据只记 info`() {
    val pdfA = attachment(4, 0, "a.pdf", byteArrayOf(1))
    val pdfB = attachment(4, 1, "b.pdf", byteArrayOf(2))
    val ofdA = attachment(4, 2, "A.ofd", byteArrayOf(3))

    val result = grouper.group(listOf(pdfA, pdfB, ofdA))

    assertEquals(2, result.invoices.size)
    assertEquals(
      listOf(InvoiceSourceType.PDF_ONLY, InvoiceSourceType.PDF_ONLY),
      result.invoices.map { it.sourceType },
    )
    assertTrue(result.invoices.all { it.parsedFrom == null })
    assertTrue(result.infos.any { it.contains("A.ofd") })
    assertTrue(result.warnings.isEmpty())
  }

  @Test
  fun `ZIP 内 PDF 加 OFD 生成类型 3 并解压`() {
    val zip =
      zipAttachment(
        5,
        0,
        "bundle.zip",
        mapOf(
          "a.pdf" to byteArrayOf(1, 2),
          "A.ofd" to byteArrayOf(3),
        ),
      )

    val result = grouper.group(listOf(zip))

    assertEquals(1, result.invoices.size)
    val invoice = result.invoices.single()
    assertEquals(InvoiceSourceType.ZIP_WITH_PDF, invoice.sourceType)
    assertEquals("A.ofd", invoice.parsedFrom)
    assertEquals(1, result.extractedZipCount)
    assertTrue(File(extractedDir, zip.contentHash).resolve("a.pdf").isFile)
    assertTrue(File(invoicesDir, invoice.stableId).resolve("a.pdf").isFile)
  }

  @Test
  fun `ZIP 内只有 PDF 算类型 1`() {
    val zip = zipAttachment(6, 0, "only-pdf.zip", mapOf("a.pdf" to byteArrayOf(1, 2)))

    val result = grouper.group(listOf(zip))

    assertEquals(1, result.invoices.size)
    assertEquals(InvoiceSourceType.PDF_ONLY, result.invoices.single().sourceType)
    assertEquals(null, result.invoices.single().parsedFrom)
  }

  @Test
  fun `ZIP 内只有 XML 无 PDF 丢弃并记 warning`() {
    val zip = zipAttachment(7, 0, "xml-only.zip", mapOf("a.xml" to byteArrayOf(1, 2)))

    val result = grouper.group(listOf(zip))

    assertEquals(0, result.invoices.size)
    assertEquals(1, result.extractedZipCount)
    assertTrue(result.warnings.any { it.contains("xml-only.zip") && it.contains("只有 XML 无 PDF") })
  }

  @Test
  fun `ZIP 内多个 PDF 解压后全部按类型 1 且元数据只记 info`() {
    val zip =
      zipAttachment(
        8,
        0,
        "multi.zip",
        mapOf(
          "a.pdf" to byteArrayOf(1),
          "b.pdf" to byteArrayOf(2),
          "a.ofd" to byteArrayOf(3),
        ),
      )

    val result = grouper.group(listOf(zip))

    assertEquals(2, result.invoices.size)
    assertEquals(
      listOf(InvoiceSourceType.PDF_ONLY, InvoiceSourceType.PDF_ONLY),
      result.invoices.map { it.sourceType },
    )
    assertTrue(result.invoices.all { it.parsedFrom == null })
    assertTrue(result.infos.any { it.contains("a.ofd") })
    assertTrue(result.warnings.none { it.contains("多个 PDF") })
  }

  @Test
  fun `顶层 PDF 与 ZIP 混排各自成票且混排只记 warning`() {
    val ofd = attachment(9, 0, "2636.ofd", byteArrayOf(1))
    val pdf = attachment(9, 1, "2636.pdf", byteArrayOf(2))
    val zip = zipAttachment(9, 2, "2636.zip", mapOf("dzfp.xml" to byteArrayOf(3)))

    val result = grouper.group(listOf(ofd, pdf, zip))

    assertEquals(1, result.invoices.size)
    assertEquals(InvoiceSourceType.PDF_WITH_OFD, result.invoices.single().sourceType)
    assertEquals("2636.ofd", result.invoices.single().parsedFrom)
    assertTrue(result.warnings.any { it.contains("混排") })
    assertTrue(result.warnings.any { it.contains("2636.zip") && it.contains("只有 XML 无 PDF") })
  }

  @Test
  fun `同批 PDF 哈希重复只保留一份并记录哪个 UID 附件被跳过`() {
    val first = attachment(10, 0, "first.pdf", byteArrayOf(9, 9, 9))
    val second = attachment(11, 2, "second.pdf", byteArrayOf(9, 9, 9))

    val result = grouper.group(listOf(first, second))

    assertEquals(1, result.invoices.size)
    assertEquals(1, result.duplicateSkips.size)
    val skipped = result.duplicateSkips.single()
    assertEquals(11L, skipped.uid)
    assertEquals(2, skipped.attachmentIndex)
    assertEquals("second.pdf", skipped.fileName)
  }

  @Test
  fun `损坏 ZIP 原样保留且不生成发票`() {
    val corrupt = attachment(12, 0, "bad.zip", byteArrayOf(1, 2, 3, 4))

    val result = grouper.group(listOf(corrupt))

    assertEquals(0, result.invoices.size)
    assertEquals(1, result.preservedZipCount)
    assertTrue(result.warnings.isNotEmpty())
    assertTrue(File(extractedDir, corrupt.contentHash).isDirectory)
  }

  @Test
  fun `顶层元数据没有 PDF 时只记 info 不产票`() {
    val orphan = attachment(13, 0, "orphan.ofd", byteArrayOf(1))

    val result = grouper.group(listOf(orphan))

    assertEquals(0, result.invoices.size)
    assertTrue(result.warnings.isEmpty())
    assertTrue(result.infos.any { it.contains("orphan.ofd") })
  }

  private fun attachment(
    uid: Long,
    index: Int,
    fileName: String,
    bytes: ByteArray,
  ): DownloadedAttachment {
    val file = File(temp.root, "src-$uid-$index-$fileName").apply { writeBytes(bytes) }
    return DownloadedAttachment(
      uid = uid,
      attachmentIndex = index,
      fileName = fileName,
      file = file,
      contentHash = file.sha256Prefix16(),
      sizeBytes = file.length(),
    )
  }

  private fun zipAttachment(
    uid: Long,
    index: Int,
    fileName: String,
    entries: Map<String, ByteArray>,
  ): DownloadedAttachment {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
      entries.forEach { (entryName, bytes) ->
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(bytes)
        zip.closeEntry()
      }
    }
    return attachment(uid, index, fileName, output.toByteArray())
  }
}
