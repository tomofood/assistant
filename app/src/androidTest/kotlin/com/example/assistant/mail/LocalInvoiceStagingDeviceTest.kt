package com.example.assistant.mail

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.LocalImportIntentParser
import com.example.assistant.invoice.InvoiceSourceType
import com.example.assistant.invoice.RegressionSamples
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机校验本地文件暂存、格式拦截与现有分组/解析复用（不联网）。
 *
 * adb shell am instrument -w -e class com.example.assistant.mail.LocalInvoiceStagingDeviceTest \
 *   -e assistant.local true com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class LocalInvoiceStagingDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun stageAndPlan_invoiceSample_onlyAcceptsSupportedDocuments() {
    assumeTrue(
      "需要 -e assistant.local true",
      InstrumentationRegistry.getArguments().getString("assistant.local") == "true",
    )
    val root = File(context.cacheDir, "local-staging-test-${System.currentTimeMillis()}").apply { mkdirs() }
    val sourceDir = File(root, "source").apply { mkdirs() }
    try {
      val sample = RegressionSamples.file(context, RegressionSamples.CMAP_CONFLICT)
      val valid = File(sourceDir, "测试发票.pdf").apply { sample.copyTo(this, overwrite = true) }
      val text = File(sourceDir, "not-invoice.txt").apply { writeText("hello") }
      val badPdf = File(sourceDir, "bad.pdf").apply { writeText("not a pdf") }
      val empty = File(sourceDir, "empty.pdf").apply { writeBytes(byteArrayOf()) }

      val sessionDir = File(root, "session").apply { mkdirs() }
      val staged =
        LocalInvoiceStager(context).stage(
          sessionDir,
          listOf(Uri.fromFile(valid), Uri.fromFile(text), Uri.fromFile(badPdf), Uri.fromFile(empty)),
        )

      assertEquals(listOf("测试发票.pdf"), staged.files.map { it.fileName })
      assertEquals(3, staged.warnings.size)
      assertEquals(valid.length(), staged.files.single().sizeBytes)
      assertEquals("原文件不得被修改", sample.length(), valid.length())

      val plan = LocalInvoiceProcessor(context).plan(sessionDir, staged.files)
      val item = plan.items.single()
      assertEquals("测试发票.pdf", item.preview.fileName)
      assertEquals(58200, item.preview.amountCents)
      assertEquals(listOf("测试发票.pdf"), item.mail.attachments.map { it.fileName })
      assertTrue(item.mail.attachments.single().file.readBytes().contentEquals(sample.readBytes()))
      Log.i(TAG, "staged=1 warnings=${staged.warnings.size} amount=${item.preview.amountCents}")
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun stageAndPlan_sameNamePdfAndOfd_pairIntoOneInvoice() {
    assumeTrue(
      "需要 -e assistant.local true",
      InstrumentationRegistry.getArguments().getString("assistant.local") == "true",
    )
    val root = File(context.cacheDir, "local-pair-test-${System.currentTimeMillis()}").apply { mkdirs() }
    val sourceDir = File(root, "source").apply { mkdirs() }
    try {
      val sample = RegressionSamples.file(context, RegressionSamples.CMAP_CONFLICT)
      val pdf = File(sourceDir, "测试发票.pdf").apply { sample.copyTo(this, overwrite = true) }
      val ofd = File(sourceDir, "测试发票.ofd")
      ZipOutputStream(ofd.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry("OFD.xml"))
        zip.write("<ofd:OFD xmlns:ofd=\"http://www.ofdspec.org/2016\"><ofd:DocBody/></ofd:OFD>".toByteArray())
        zip.closeEntry()
      }

      val sessionDir = File(root, "session").apply { mkdirs() }
      val staged =
        LocalInvoiceStager(context).stage(
          sessionDir,
          listOf(Uri.fromFile(pdf), Uri.fromFile(ofd)),
        )
      assertEquals(listOf("测试发票.pdf", "测试发票.ofd"), staged.files.map { it.fileName })

      val plan = LocalInvoiceProcessor(context).plan(sessionDir, staged.files)
      val item = plan.items.single()
      assertEquals("测试发票.pdf", item.preview.fileName)
      assertEquals(InvoiceSourceType.PDF_WITH_OFD, item.preview.sourceType)
      assertEquals("测试发票.ofd", item.preview.parsedFrom)
      assertEquals(
        listOf("测试发票.pdf", "测试发票.ofd"),
        item.mail.attachments.map { it.fileName },
      )
      Log.i(TAG, "paired attachments=${item.mail.attachments.map { it.fileName }}")
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun shareIntent_onlyReadsSendStreamsAndDeduplicates() {
    assumeTrue(
      "需要 -e assistant.local true",
      InstrumentationRegistry.getArguments().getString("assistant.local") == "true",
    )
    val first = Uri.parse("content://test.local/a.pdf")
    val second = Uri.parse("content://test.local/b.zip")
    val send =
      Intent(Intent.ACTION_SEND).apply {
        putExtra(Intent.EXTRA_STREAM, first)
      }
    val sendMultiple =
      Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second, first))
      }
    val view = Intent(Intent.ACTION_VIEW).apply { data = first }

    assertEquals(listOf(first), LocalImportIntentParser.parse(send))
    assertEquals(listOf(first, second), LocalImportIntentParser.parse(sendMultiple))
    assertTrue(LocalImportIntentParser.parse(view).isEmpty())
  }

  private companion object {
    const val TAG = "LocalStagingDeviceTest"
  }
}