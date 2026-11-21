package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.mail.ArchiveRetention
import com.example.assistant.mail.InvoiceScanner
import com.example.assistant.mail.ReadCancellation
import com.example.assistant.share.ShareOutcome
import com.example.assistant.share.shareCoordinator
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 临时文件生命周期真机复验（README §4.5.5）。
 *
 * 一次跑完：beginRun 清空 → 扫描 → 打包 → 分享 → endRun 清 invoices/extracted →
 * 分享成功的 ZIP 在 90 秒后被删 → 冷启动 prune 只清 archives，`exports/` 始终不动。
 *
 * ```bash
 * MSYS_NO_PATHCONV=1 adb shell am instrument -w \
 *   -e class com.example.assistant.invoice.TempLifecycleDeviceTest \
 *   -e assistant.lifecycle true -e limit 100 \
 *   -e from 2026-06-01 -e to 2026-07-31 \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class TempLifecycleDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun runLifecycle() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.lifecycle true", args.getString("assistant.lifecycle") == "true")

    val files = context.filesDir
    val invoicesDir = File(files, "invoices")
    val extractedDir = File(files, "extracted")
    val archivesDir = File(files, "archives")
    val exportsDir = File(files, "exports").apply { mkdirs() }
    // 统计模块用户数据哨兵：任何清理都必须绕开 exports/。
    val sentinel = File(exportsDir, "keep-me.txt").apply { writeText("user data") }

    Log.i(TAG, "before ${state(invoicesDir, extractedDir, archivesDir, exportsDir)}")

    val scanner = InvoiceScanner.fromStore(context)
    scanner.beginRun()
    Log.i(TAG, "after beginRun ${state(invoicesDir, extractedDir, archivesDir, exportsDir)}")
    assertEquals("beginRun 后 invoices/ 应为空", 0, countFiles(invoicesDir))
    assertEquals("beginRun 后 extracted/ 应为空", 0, countFiles(extractedDir))
    assertEquals("beginRun 后 archives/ 应为空", 0, countFiles(archivesDir))
    assertTrue("exports/ 不能被 beginRun 清理", sentinel.isFile)

    val limit = args.getString("limit")?.toIntOrNull() ?: 100
    val from = args.getString("from")?.let { LocalDate.parse(it) }
    val to = args.getString("to")?.let { LocalDate.parse(it) }
    val range =
      if (from != null && to != null) InvoiceScanRange.Between(from, to) else InvoiceScanRange.All

    val cancellation = ReadCancellation()
    val uids = scanner.fetchRecentMessages(limit = limit, range = range, cancellation = cancellation)
    val previews = scanner.uidFetchMessages(uids, cancellation)
    val downloaded = scanner.downloadAttachments(previews, cancellation)
    val group = scanner.groupAttachments(downloaded)
    val parsed = scanner.parsePdf(scanner.parseMetadata(group.invoices))

    Log.i(
      TAG,
      "scan uids=${uids.size} previews=${previews.size} downloaded=${downloaded.size} " +
        "reused=${downloaded.count { it.reused }} invoices=${parsed.size} " +
        "extractedZips=${group.extractedZipCount}",
    )
    // 下载抖动回归：第二阶段枚举到多少附件，下载阶段就该拿到多少。
    assertEquals("下载数必须等于第二阶段附件数", previews.size, downloaded.size)
    assertTrue("应扫描出发票", parsed.isNotEmpty())
    assertTrue("扫描后 invoices/ 应有文件", countFiles(invoicesDir) > 0)
    if (group.extractedZipCount > 0) {
      assertTrue("有 ZIP 时 extracted/ 应有文件", countFiles(extractedDir) > 0)
    }
    assertTrue("exports/ 不能被扫描清理", sentinel.isFile)

    val outcome = InvoiceBundler(scanner.invoicesDir, archivesDir).build(parsed)
    check(outcome is BundleOutcome.Success) { "打包失败：$outcome" }
    val zip = outcome.result.file
    assertTrue("ZIP 应落在 archives/", zip.isFile)
    Log.i(TAG, "bundle file=${zip.name} bytes=${zip.length()} entries=${outcome.result.entryNames.size}")

    var shared: ShareOutcome? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
      shared = shareCoordinator(context).share(zip)
    }
    val shareOutcome = requireNotNull(shared)
    Log.i(
      TAG,
      "share channel=${shareOutcome.channel} accepted=${shareOutcome.accepted} " +
        "reason=${shareOutcome.reason} message=${shareOutcome.message}",
    )
    if (shareOutcome.accepted) {
      ArchiveRetention.process.scheduleDeleteAfterShare(zip)
    } else {
      ArchiveRetention.process.keep(zip)
    }

    scanner.endRun()
    Log.i(TAG, "after endRun ${state(invoicesDir, extractedDir, archivesDir, exportsDir)}")
    assertEquals("endRun 后 invoices/ 应为空", 0, countFiles(invoicesDir))
    assertEquals("endRun 后 extracted/ 应为空", 0, countFiles(extractedDir))
    assertTrue("endRun 不能删 archives/ 里的 ZIP", zip.isFile)
    assertTrue("exports/ 不能被 endRun 清理", sentinel.isFile)

    if (shareOutcome.accepted) {
      Log.i(TAG, "waiting 95s for archive ttl (90s)…")
      delay(95_000L)
      assertFalse("分享成功 90 秒后 ZIP 应被删除", zip.exists())
      Log.i(TAG, "archive deleted after ttl file=${zip.name}")
    }

    val probe = File(archivesDir, "prune-probe.zip").apply { writeBytes(byteArrayOf(0x50, 0x4B)) }
    val deleted = InvoiceScanner.pruneSharedArtifacts(context)
    Log.i(TAG, "prune deleted=$deleted after ${state(invoicesDir, extractedDir, archivesDir, exportsDir)}")
    assertFalse("冷启动 prune 应删掉 archives/ 里的残留", probe.exists())
    assertTrue("冷启动 prune 不能碰 exports/", sentinel.isFile)
  }

  private fun countFiles(dir: File): Int = dir.walkTopDown().count { it.isFile }

  private fun state(
    invoicesDir: File,
    extractedDir: File,
    archivesDir: File,
    exportsDir: File,
  ): String =
    "invoices=${countFiles(invoicesDir)} extracted=${countFiles(extractedDir)} " +
      "archives=${countFiles(archivesDir)} exports=${countFiles(exportsDir)}"

  private companion object {
    const val TAG = "TempLifecycleDeviceTest"
  }
}
