package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.reimbursement.importSharedInvoices
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 报销统计导入前诊断：真实扫描 + 强制补全 + 打包，统计保留票的 [InvoicePreview.reimbursementKey]。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.ReimbursementKeyDeviceTest \\
 *   -e assistant.reimbursement true -e limit 100 \\
 *   -e from 2026-06-01 -e to 2026-07-31 \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ReimbursementKeyDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun keyDistribution() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.reimbursement true", args.getString("assistant.reimbursement") == "true")

    val scanner = InvoiceScanner.fromStore(context)
    val limit = args.getString("limit")?.toIntOrNull() ?: 100
    val from = args.getString("from")?.let { LocalDate.parse(it) }
    val to = args.getString("to")?.let { LocalDate.parse(it) }
    val range =
      if (from != null && to != null) InvoiceScanRange.Between(from, to) else InvoiceScanRange.All

    val rows = ScriptedPipeline.scanAndComplete(scanner, limit, range)
    Log.i(TAG, "retained=${rows.size}")

    val keys = rows.map { it.reimbursementKey() }
    val noPrefix = keys.count { it.startsWith("no:") }
    val fnPrefix = keys.count { it.startsWith("fn:") }
    val hashPrefix = keys.count { it.startsWith("hash:") }
    Log.i(
      TAG,
      "keys total=${keys.size} no=$noPrefix fn=$fnPrefix hash=$hashPrefix " +
        "unique=${keys.toSet().size} duplicates=${keys.size - keys.toSet().size}",
    )
    rows.forEach { invoice ->
      Log.i(
        TAG,
        "key ${invoice.reimbursementKey()} number=${invoice.invoiceNumber} " +
          "project=${invoice.project} file=${invoice.fileName} amount=${invoice.amountCents}",
      )
    }

    // 打包一遍，确认 34 张走的还是同一套保留数据。
    val bundler = InvoiceBundler(scanner.invoicesDir, File(context.filesDir, "archives"))
    val bundle = bundler.build(rows)
    check(bundle is BundleOutcome.Success) { "打包失败：$bundle" }
    Log.i(
      TAG,
      "bundle ${bundle.result.fileName} entries=${bundle.result.entryNames.size} " +
        "bytes=${bundle.result.sizeBytes}",
    )

    // 报销导入：只做内存转换 + 按 key 去重，不写 Room/UI。
    val imported = importSharedInvoices(rows)
    val conflicts = rows.groupBy { it.reimbursementKey() }.filterValues { it.size > 1 }
    val categories = imported.groupingBy { it.category }.eachCount()
    Log.i(
      TAG,
      "import before=${rows.size} after=${imported.size} dropped=${rows.size - imported.size} " +
        "conflicts=${conflicts.size} categories=$categories",
    )
    imported.take(3).forEach { record ->
      Log.i(
        TAG,
        "import record key=${record.key} number=${record.invoiceNumber} project=${record.project} " +
          "category=${record.category} amount=${record.amountCents} date=${record.date} note='${record.note}'",
      )
    }

    assertTrue("应保留 34 张", rows.size == 34)
    assertEquals("行程报销单之外不应有 hash: 兜底", 0, hashPrefix)
    assertEquals("全是 no: 或 fn:", rows.size, noPrefix + fnPrefix)
    assertEquals("去重不应丢行", rows.size, imported.size)
    assertEquals("不应有 key 冲突", 0, conflicts.size)
    assertEquals("交通 28 张", 28, categories["交通运输"] ?: 0)
    assertEquals("餐饮 5 张", 5, categories["餐饮"] ?: 0)
    assertEquals("其他 1 张", 1, categories["其他"] ?: 0)
  }

  private companion object {
    const val TAG = "ReimbursementKeyDeviceTest"
  }
}
