package com.example.assistant.invoice

import android.content.Context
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 打包向导的真机复验：扫描 → 逐张补全 → 打包前列表 → ZIP。
 *
 * UI（`InvoiceReviewScreen`）与这里驱动的是**同一套** `InvoiceEditSession` / `InvoiceBundler`；
 * 本测试不做 Compose 自动化点击，而是把「用户会怎么填、保存还是放弃」写成脚本来跑，
 * 从而能断言「放弃的票没进 ZIP」「编辑值进了 ZIP」这类结果。
 *
 * ```
 * adb shell am instrument -w -e class com.example.assistant.invoice.InvoiceBundleDeviceTest \
 *   -e assistant.bundle true -e limit 100 -e from 2026-06-01 -e to 2026-07-31 \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class InvoiceBundleDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun reviewThenBundle() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.bundle true", args.getString("assistant.bundle") == "true")

    val scanner = InvoiceScanner.fromStore(context)
    val limit = args.getString("limit")?.toIntOrNull() ?: 100
    val from = args.getString("from")?.let { LocalDate.parse(it) }
    val to = args.getString("to")?.let { LocalDate.parse(it) }
    val range =
      if (from != null && to != null) InvoiceScanRange.Between(from, to) else InvoiceScanRange.All

    scanner.beginRun()
    val cancellation = ReadCancellation()
    val uids = scanner.fetchRecentMessages(limit = limit, range = range, cancellation = cancellation)
    val previews = scanner.uidFetchMessages(uids, cancellation)
    val downloaded = scanner.downloadAttachments(previews, cancellation)
    val group = scanner.groupAttachments(downloaded)
    val invoices = scanner.parsePdf(scanner.parseMetadata(group.invoices))

    Log.i(
      TAG,
      "scan invoices=${invoices.size} " +
        "types=${group.invoices.groupingBy { it.sourceType }.eachCount()}",
    )
    val mainBundler = InvoiceBundler(scanner.invoicesDir, File(context.filesDir, "archives"))
    runReviewAndBundle(mainBundler, invoices, label = "main")

    // 第二段：`.餐饮发票` 3 张独立 PDF，暂存成 <stableId>/<原始名> 再走同一条流程。
    val staged = stageCatering()
    if (staged != null) {
      val (root, files) = staged
      Log.i(TAG, "catering staged root=${root.absolutePath} files=${files.map { it.name }}")
      val cateringInvoices = parseCatering(files)
      val cateringBundler = InvoiceBundler(root, File(context.filesDir, "archives"))
      runReviewAndBundle(cateringBundler, cateringInvoices, label = "catering")
    }
  }

  /** 走一遍「强制补全 → 列表 → 打包」，把每一步都打进日志，并断言结果。 */
  private suspend fun runReviewAndBundle(
    bundler: InvoiceBundler,
    invoices: List<InvoicePreview>,
    label: String,
  ) {
    val session = InvoiceEditSession(invoices)
    val pending = session.pending()
    Log.i(
      TAG,
      "$label pending=${pending.size}/${invoices.size} " +
        "detail=${pending.joinToString { "${it.fileName}:${it.missingFields().map { f -> f.label }}" }}",
    )

    var dialogs = 0
    var saved = 0
    var abandoned = 0
    var blocked = 0
    while (true) {
      val next = session.nextPending() ?: break
      dialogs++
      Log.i(
        TAG,
        "$label dialog $dialogs/${pending.size} file=${next.fileName} " +
          "missing=${next.missingFields().map { it.label }}",
      )

      // ① 先按原样保存一次（只带已知字段、故意留空 seller），验证「不完整不能退出」。
      val incomplete = session.save(next.stableId, draftOf(next, seller = null))
      if (incomplete is InvoiceSaveOutcome.Incomplete) {
        blocked++
        Log.i(
          TAG,
          "$label dialog $dialogs save=BLOCKED missing=${incomplete.missing.map { it.label }} " +
            "prompt=${InvoiceEditSession.MISSING_FIELDS_MESSAGE}",
        )
        assertTrue(
          "被拦下时不能写任何字段",
          session.retained.first { it.stableId == next.stableId }.seller == next.seller,
        )
      }

      // ② 脚本代替用户做决定：行程报销单不是发票 → 放弃；其余补销售方 → 保存。
      if (next.fileName.contains("行程报销单")) {
        session.abandon(next.stableId)
        abandoned++
        Log.i(TAG, "$label dialog $dialogs decision=ABANDON file=${next.fileName}")
        continue
      }

      // 优先用 PDF 解析出的销售方；只有 PDF 取不到时才用脚本值。
      val seller = next.seller ?: sellerFor(next)
      // catering 第一张顺便验证「用户手动改金额」：48.00 → 48.50。
      val editedAmount =
        if (label == "catering" && dialogs == 1) next.amountCents?.plus(50) else next.amountCents
      val outcome = session.save(next.stableId, draftOf(next, seller = seller, amountCents = editedAmount))
      check(outcome is InvoiceSaveOutcome.Applied) { "保存失败：$outcome" }
      saved++
      Log.i(
        TAG,
        "$label dialog $dialogs decision=SAVE file=${next.fileName} " +
          "changed=${outcome.changed.map { it.label }} seller=$seller " +
          "amount=${outcome.invoice.amountCents} amountSource=${outcome.invoice.amountSource}",
      )
      if (outcome.invoice.amountSource == AmountSource.MANUAL) {
        Log.i(
          TAG,
          "$label 用户手动修改 file=${next.fileName} " +
            "amount=${next.amountCents}→${outcome.invoice.amountCents} amountSource=MANUAL",
        )
      }
    }
    Log.i(TAG, "$label dialogs=$dialogs saved=$saved abandoned=$abandoned blocked=$blocked")

    // 打包前列表
    val rows = session.retained
    val plan = BundlePlan.of(rows)
    val leftover = rows.filter { it.missingFields().isNotEmpty() }
    Log.i(
      TAG,
      "$label preview rows=${rows.size} leftoverNull=${leftover.size} " +
        "total=${plan.totalYuan} planned=${plan.fileName}",
    )
    assertEquals("补全后列表里不应再有 null 字段", 0, leftover.size)

    // 打包
    val outcome = bundler.build(rows)
    check(outcome is BundleOutcome.Success) { "打包失败：$outcome" }
    val result = outcome.result
    Log.i(
      TAG,
      "$label bundle file=${result.fileName} pdfCount=${result.plan.pdfCount} " +
        "entries=${result.entryNames.size} bytes=${result.sizeBytes} " +
        "header=${result.headerOk} tail=${result.tailOk} skipped=${result.skipped}",
    )
    result.entryNames.forEach { Log.i(TAG, "$label entry=$it") }

    assertTrue("头探测必须通过", result.headerOk)
    assertTrue("尾探测必须通过", result.tailOk)
    assertEquals("条目数应等于保留的票数", rows.size, result.entryNames.size)
    assertEquals("ZIP 必须落在 archives/", "archives", result.file.parentFile?.name)
    assertTrue("文件应存在且非空", result.file.isFile && result.file.length() > 0)

    session.abandoned.forEach { dropped ->
      assertFalse(
        "放弃的票不能进 ZIP：${dropped.fileName}",
        result.entryNames.any { it.endsWith("/${dropped.fileName}") },
      )
      Log.i(
        TAG,
        "$label verify abandoned=${dropped.fileName} missing=" +
          "${dropped.missingFields().map { it.label }} notInZip=true",
      )
    }
  }

  private fun draftOf(
    invoice: InvoicePreview,
    seller: String?,
    amountCents: Int? = invoice.amountCents,
  ) = InvoiceEditDraft(
    invoiceNumber = invoice.invoiceNumber,
    displayDate = invoice.displayDate,
    project = invoice.project,
    amountCents = amountCents,
    seller = seller,
  )

  /** 测试脚本代填的销售方（真机上由用户照票面输入）。 */
  private fun sellerFor(invoice: InvoicePreview): String =
    when {
      invoice.fileName.contains("红谷滩") -> "红谷滩区宴归珍瓦罐汤店"
      invoice.fileName.contains("圣坤达") -> "江西圣坤达科技有限公司"
      invoice.fileName.contains("dzfp") || invoice.fileName.contains("南铁") ->
        "江西南铁商务旅行服务有限公司"
      else -> "滴滴出行科技有限公司"
    }

  /** 把 files/catering 下的 PDF 复制成 files/bundle_catering/<hash>/<原名>，模拟扫描产物。 */
  private fun stageCatering(): Pair<File, List<File>>? {
    val source = File(context.filesDir, "catering")
    val pdfs = source.listFiles { file -> file.isFile && file.extension.equals("pdf", true) }
      .orEmpty()
      .sortedBy { it.name }
    if (pdfs.isEmpty()) return null

    val root = File(context.filesDir, "bundle_catering")
    root.deleteRecursively()
    root.mkdirs()
    val staged =
      pdfs.map { pdf ->
        val hash = pdf.sha256Prefix16()
        val dir = File(root, hash).apply { mkdirs() }
        val target = File(dir, pdf.name)
        pdf.copyTo(target, overwrite = true)
        target
      }
    return root to staged
  }

  private fun parseCatering(files: List<File>): List<InvoicePreview> {
    val extractor = PdfTextExtractor(context)
    val parser = InvoiceSummaryParser()
    val numberParser = InvoiceNumberParser(parser)
    return files.map { file ->
      val pdf = extractor.extract(file)
      val text = pdf?.text.orEmpty()
      val summary = parser.parse(text, pdf?.variants.orEmpty())
      val number = numberParser.parse(file.name, text)
      val invoice =
        InvoicePreview(
          stableId = file.parentFile?.name.orEmpty(),
          contentHash = file.parentFile?.name.orEmpty(),
          fileName = file.name,
          invoiceNumber = number.invoiceNumber,
          seller = summary.seller,
          project = parser.resolveProject(text, digitalInvoice = false),
          displayDate = summary.displayDate,
          amountCents = summary.amountCents,
          amountSource = summary.amountSource,
          sellerSource = summary.sellerSource,
        )
      Log.i(
        TAG,
        "catering parse file=${file.name} number=${invoice.invoiceNumber} date=${invoice.displayDate} " +
          "amount=${invoice.amountCents} source=${invoice.amountSource} project=${invoice.project} " +
          "seller=${invoice.seller} sellerSource=${invoice.sellerSource}",
      )
      invoice
    }
  }

  private companion object {
    const val TAG = "InvoiceBundleDeviceTest"
  }
}
