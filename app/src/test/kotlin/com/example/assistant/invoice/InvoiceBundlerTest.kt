package com.example.assistant.invoice

import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ZIP 命名、跳过、拒绝与头尾探测。用临时目录，不碰真实批次。 */
class InvoiceBundlerTest {
  private fun invoice(
    stableId: String,
    fileName: String = "$stableId.pdf",
    amount: Int? = 4800,
  ) = InvoicePreview(
    stableId = stableId,
    contentHash = stableId,
    fileName = fileName,
    invoiceNumber = "2636200000184809606$stableId",
    seller = "江西南铁商务旅行服务有限公司",
    project = "*方便食品*福州振华红烧牛肉套餐",
    displayDate = LocalDate.of(2026, 10, 22),
    amountCents = amount,
    amountSource = AmountSource.UPPER,
  )

  private fun root(vararg files: Pair<String, String>): File {
    val dir = createTempDir()
    files.forEach { (stableId, name) ->
      File(dir, stableId).apply { mkdirs() }
      File(dir, "$stableId/$name").writeText("PDF-$stableId")
    }
    return dir
  }

  private fun createTempDir(): File =
    File(System.getProperty("java.io.tmpdir"), "bundle-test-${System.nanoTime()}").apply { mkdirs() }

  @Test
  fun `金额全部有值才写金额`() {
    assertEquals("发票-共2张-96.00.zip", BundlePlan.fileNameOf(2, 9600))
    assertEquals("发票-共3张-154.50.zip", BundlePlan.fileNameOf(3, 15450))
    assertEquals("发票-共4张.zip", BundlePlan.fileNameOf(4, null))
  }

  @Test
  fun `合计按分累加且不写部分和`() {
    val all = BundlePlan.of(listOf(invoice("a", amount = 4800), invoice("b", amount = 5800)))
    assertEquals(10600, all.totalCents)
    assertEquals("106.00", all.totalYuan)
    assertEquals("发票-共2张-106.00.zip", all.fileName)

    val partial = BundlePlan.of(listOf(invoice("a", amount = 4800), invoice("b", amount = null)))
    assertEquals(null, partial.totalCents)
    assertEquals(1, partial.missingAmountCount)
    assertEquals("发票-共2张.zip", partial.fileName)
  }

  @Test
  fun `同名文件平铺并加序号后缀`() = runBlocking {
    val invoicesRoot = root("aaa" to "发票.pdf", "bbb" to "发票.pdf")
    val archives = createTempDir()
    val bundler = InvoiceBundler(invoicesRoot, archives)

    val outcome = bundler.build(listOf(invoice("aaa", "发票.pdf"), invoice("bbb", "发票.pdf")))

    val result = (outcome as BundleOutcome.Success).result
    assertEquals("发票-共2张-96.00.zip", result.fileName)
    assertEquals(listOf("发票.pdf", "发票 (2).pdf"), result.entryNames)
    assertTrue(result.headerOk)
    assertTrue(result.tailOk)
    assertTrue("不能留下 .part 半成品", archives.listFiles().orEmpty().none { it.name.endsWith(".part") })

    ZipFile(result.file).use { zip ->
      assertEquals(2, zip.size())
      assertTrue(zip.getEntry("发票.pdf") != null)
      assertEquals("PDF-aaa", zip.getInputStream(zip.getEntry("发票.pdf")).bufferedReader().readText())
      assertEquals(
        "PDF-bbb",
        zip.getInputStream(zip.getEntry("发票 (2).pdf")).bufferedReader().readText(),
      )
    }
  }

  @Test
  fun `单文件超限跳过并提示`() = runBlocking {
    val invoicesRoot = root("aaa" to "小.pdf", "bbb" to "大.pdf")
    // 让 bbb 超过阈值
    File(invoicesRoot, "bbb/大.pdf").writeText("x".repeat(64))
    val bundler = InvoiceBundler(invoicesRoot, createTempDir(), maxEntryBytes = 32)

    val result = (bundler.build(listOf(invoice("aaa", "小.pdf"), invoice("bbb", "大.pdf"))) as BundleOutcome.Success).result

    assertEquals(listOf("小.pdf"), result.entryNames)
    assertEquals(1, result.skipped.size)
    assertTrue(result.skipped[0].contains("大.pdf"))
  }

  @Test
  fun `总大小超限直接拒绝且不落文件`() = runBlocking {
    val invoicesRoot = root("aaa" to "a.pdf", "bbb" to "b.pdf")
    File(invoicesRoot, "bbb/b.pdf").writeText("y".repeat(1024))
    val archives = createTempDir()
    val bundler = InvoiceBundler(invoicesRoot, archives, maxTotalBytes = 100)

    val outcome = bundler.build(listOf(invoice("aaa", "a.pdf"), invoice("bbb", "b.pdf")))

    assertTrue(outcome is BundleOutcome.Rejected)
    assertTrue((outcome as BundleOutcome.Rejected).reason.contains("拒绝"))
    assertTrue(archives.listFiles().orEmpty().isEmpty())
  }

  @Test
  fun `原件缺失的票被跳过而不是写空条目`() = runBlocking {
    val invoicesRoot = root("aaa" to "a.pdf")
    val bundler = InvoiceBundler(invoicesRoot, createTempDir())

    val result =
      (bundler.build(listOf(invoice("aaa", "a.pdf"), invoice("missing", "m.pdf"))) as BundleOutcome.Success).result

    assertEquals(listOf("a.pdf"), result.entryNames)
    assertEquals(1, result.skipped.size)
    assertTrue(result.skipped[0].contains("missing"))
  }

  @Test
  fun `取消时抛异常并删掉半成品`() {
    val invoicesRoot = root("aaa" to "a.pdf", "bbb" to "b.pdf")
    val archives = createTempDir()
    val bundler = InvoiceBundler(invoicesRoot, archives)
    val cancellation = com.example.assistant.mail.ReadCancellation().apply { cancel() }

    var thrown = false
    try {
      runBlocking { bundler.build(listOf(invoice("aaa", "a.pdf"), invoice("bbb", "b.pdf")), cancellation) }
    } catch (expected: com.example.assistant.mail.ReadCancelledException) {
      thrown = true
    }

    assertTrue("取消要能被上层感知", thrown)
    assertFalse(archives.listFiles().orEmpty().any { it.name.endsWith(".zip") || it.name.endsWith(".part") })
  }
}