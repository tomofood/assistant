package com.example.assistant.invoice

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.mail.ReadCancellation
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 手动真机全流程入口，默认跳过；运行示例：
 *
 * adb shell am instrument -w \
 *   -e class com.example.assistant.invoice.InvoiceScannerDeviceTest \
 *   -e assistant.scan true -e limit 100 \
 *   -e from 2026-06-01 -e to 2026-07-31 \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class InvoiceScannerDeviceTest {
  private data class Pipeline(
    val uids: List<Long>,
    val previews: List<InvoicePreview>,
    val downloaded: List<DownloadedAttachment>,
    val group: InvoiceGroupResult,
    val invoices: List<InvoicePreview>,
  )

  @Test
  fun fullPipeline() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("仅手动真机复验时运行", args.getString("assistant.scan") == "true")

    val context = ApplicationProvider.getApplicationContext<Context>()
    val scanner = InvoiceScanner.fromStore(context)
    val limit = args.getString("limit")?.toIntOrNull() ?: 20
    val from = args.getString("from")?.let { LocalDate.parse(it) }
    val to = args.getString("to")?.let { LocalDate.parse(it) }
    val range =
      if (from != null && to != null) {
        InvoiceScanRange.Between(from, to)
      } else {
        InvoiceScanRange.All
      }

    Log.i(TAG, "=== first run: beginRun() before scan ===")
    scanner.beginRun()
    val first = runPipeline(scanner, limit, range)
    logPipeline("first", scanner, first)

    val noAttachmentUids = first.uids.filter { uid -> first.downloaded.none { it.uid == uid } }
    Log.i(TAG, "no-attachment UIDs=$noAttachmentUids")
    assertTrue("第一阶段应有候选 UID", first.uids.isNotEmpty())
    assertTrue("应下载到附件", first.downloaded.isNotEmpty())
    assertTrue("应分组出发票", first.group.invoices.isNotEmpty())

    Log.i(TAG, "=== second run: no beginRun, testing findCompleteFile reuse ===")
    val second = runPipeline(scanner, limit, range)
    logPipeline("second", scanner, second)

    assertEquals(first.group.invoices.size, second.group.invoices.size)
    assertEquals(first.downloaded.size, second.downloaded.size)
    assertEquals(first.downloaded.size, second.downloaded.count { it.reused })
  }

  private suspend fun runPipeline(
    scanner: InvoiceScanner,
    limit: Int,
    range: InvoiceScanRange,
  ): Pipeline {
    val cancellation = ReadCancellation()
    val uids = scanner.fetchRecentMessages(limit = limit, range = range, cancellation = cancellation)
    val previews = scanner.uidFetchMessages(uids, cancellation).previews
    val downloaded = scanner.downloadAttachments(previews, cancellation)
    val group = scanner.groupAttachments(downloaded)
    val metadata = scanner.parseMetadata(group.invoices)
    val invoices = scanner.parsePdf(metadata)
    return Pipeline(uids, previews, downloaded, group, invoices)
  }

  private fun logPipeline(label: String, scanner: InvoiceScanner, pipeline: Pipeline) {
    val typeCounts =
      InvoiceSourceType.entries.associateWith { type ->
        pipeline.group.invoices.count { it.sourceType == type }
      }
    Log.i(
      TAG,
      "$label uids=${pipeline.uids.size} previews=${pipeline.previews.size} " +
        "downloaded=${pipeline.downloaded.size} reused=${pipeline.downloaded.count { it.reused }} " +
        "invoices=${pipeline.group.invoices.size} types=$typeCounts " +
        "duplicateHashes=${pipeline.group.duplicateSkips.size} " +
        "extractedZips=${pipeline.group.extractedZipCount} preservedZips=${pipeline.group.preservedZipCount}",
    )
    pipeline.downloaded
      .filter { it.reused }
      .forEach { Log.i(TAG, "$label reuse uid=${it.uid} #${it.attachmentIndex} ${it.fileName}") }
    pipeline.group.duplicateSkips.forEach {
      Log.i(
        TAG,
        "$label duplicate uid=${it.uid} #${it.attachmentIndex} ${it.fileName} " +
          "container=${it.containerFileName} hash=${it.contentHash}",
      )
    }
    pipeline.group.invoices.forEach {
      Log.i(
        TAG,
        "$label invoice stableId=${it.stableId} type=${it.sourceType} " +
          "file=${it.fileName} parsedFrom=${it.parsedFrom}",
      )
    }
    pipeline.invoices.forEach {
      Log.i(
        TAG,
        "$label meta stableId=${it.stableId} type=${it.sourceType} parsedFrom=${it.parsedFrom} " +
          "number=${it.invoiceNumber} date=${it.displayDate} amountCents=${it.amountCents} " +
          "seller=${it.seller} project=${it.project}",
      )
    }
    pipeline.invoices
      .filter { it.sourceType == InvoiceSourceType.PDF_ONLY }
      .forEach { probePdf(label, File(File(scanner.invoicesDir, it.stableId), it.fileName)) }
    val type1 = pipeline.invoices.filter { it.sourceType == InvoiceSourceType.PDF_ONLY }
    Log.i(
      TAG,
      "$label type1 count=${type1.size} " +
        "amounts=${type1.map { "${it.fileName}=${it.amountCents}" }} " +
        "nullAmount=${type1.count { it.amountCents == null }} " +
        "numbers=${type1.map { "${it.fileName}=${it.invoiceNumber}" }} " +
        "nullNumber=${type1.count { it.invoiceNumber == null }} " +
        "projects=${type1.map { "${it.fileName}=${it.project}" }}",
    )
    val invoiceDirs =
      scanner.invoicesDir.listFiles()
        ?.filter { it.isDirectory && !it.name.startsWith(".") }
        ?.map { it.name }
        ?.sorted()
        .orEmpty()
    Log.i(TAG, "$label invoicesDirs=${invoiceDirs.size} $invoiceDirs")
    val extractedDirs =
      scanner.extractedDir.listFiles()
        ?.filter { it.isDirectory }
        ?.map { it.name }
        ?.sorted()
        .orEmpty()
    Log.i(TAG, "$label extractedDirs=${extractedDirs.size} $extractedDirs")
    pipeline.group.warnings.forEach { Log.i(TAG, "$label warning: $it") }
    pipeline.group.infos.forEach { Log.i(TAG, "$label info: $it") }
  }

  /** 用系统 PdfRenderer 打开 PDF，确认文件可被 PDF 库解析；只读不落盘。 */
  private fun probePdf(label: String, file: File) {
    try {
      ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
          val pages = renderer.pageCount
          val firstPage =
            if (pages > 0) {
              val page = renderer.openPage(0)
              try {
                "${page.width}x${page.height}"
              } finally {
                page.close()
              }
            } else {
              "0"
            }
          Log.i(TAG, "$label pdf open=OK file=${file.name} pages=$pages firstPage=$firstPage")
        }
      }
    } catch (error: Exception) {
      Log.w(TAG, "$label pdf open=FAILED file=${file.name} ${error.javaClass.simpleName}: ${error.message}")
    }
  }

  private companion object {
    const val TAG = "InvoiceScannerDeviceTest"
  }
}
