package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.invoice.InvoiceScanRange.Between
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.invoice.InvoiceSelection
import com.example.assistant.ui.invoice.ReviewUiState
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机验收：扫描 → 勾选 2 张 → 打包并分享（含 null 补全弹窗）→ 轻提示。
 *
 * 系统分享面板会被真实拉起；跑完可用 adb shell input keyevent 4 关闭。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.InvoicePackShareDeviceTest \\
 *   -e assistant.pack.share true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class InvoicePackShareDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun scanSelectTwoAndPackShare() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.pack.share true",
      args.getString("assistant.pack.share") == "true",
    )

    val vm = InvoiceReviewViewModel.from(context)
    try {
      vm.start(
        limit = 100,
        range = Between(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 31)),
      )
      withTimeout(20 * 60_000L) {
        vm.state.first { it is ReviewUiState.Idle || it is ReviewUiState.Failed }
      }
      val all = vm.scanned.value
      Log.i(TAG, "scan invoices=${all.size}")
      assertEquals(35, all.size)

      // 优先选一张字段不全的，保证打包前补全弹窗真的走一遍。
      val incomplete = all.firstOrNull {
        it.missingFields().isNotEmpty()
      }
      val complete = all.first {
        it.missingFields().isEmpty() && it.stableId != incomplete?.stableId
      }
      val picked = listOfNotNull(incomplete, complete).take(2)
      assertEquals(2, picked.size)
      picked.forEach { vm.toggleSelected(it.stableId) }
      Log.i(
        TAG,
        "picked=${picked.map { it.fileName }} " +
          "summary=${InvoiceSelection.summaryText(all, vm.selectedIds.value, batchMode = true)}",
      )

      vm.packAndShare()

      val deadline = System.currentTimeMillis() + 8 * 60_000L
      while (System.currentTimeMillis() < deadline) {
        when (val state = vm.state.value) {
          is ReviewUiState.Editing -> {
            val invoice = state.invoice
            Log.i(TAG, "editing file=${invoice.fileName} missing=${invoice.missingFields()}")
            vm.save(
              InvoiceEditDraft(
                invoiceNumber = invoice.invoiceNumber ?: "TEST-0001",
                displayDate = invoice.displayDate ?: LocalDate.of(2026, 7, 1),
                project = invoice.project ?: "测试项目",
                amountCents = invoice.amountCents ?: 100,
                seller = invoice.seller ?: "测试销售方",
              )
            )
          }
          is ReviewUiState.Idle -> {
            if (vm.message.value != null) break
          }
          is ReviewUiState.Failed -> error("打包失败：${state.message}")
          else -> delay(200)
        }
        delay(200)
      }

      val message = withTimeout(10_000) { vm.message.first { it != null } }
      Log.i(TAG, "share message=$message scannedAfter=${vm.scanned.value.size}")
      assertTrue("应提示已打包 2 张，实际：$message", message!!.startsWith("已打包 2 张"))
      // 未勾选的 33 张仍留在列表里，方便继续分批打包。
      assertEquals(35, vm.scanned.value.size)

      // 打包成功即自动写进报销统计（plan.rows，含补全后的编辑值）。
      val pickedIds = picked.map { it.stableId }.toSet()
      val expectedKeys =
        vm.scanned.value.filter { it.stableId in pickedIds }.map { it.reimbursementKey() }
      val stored = ReimbursementRepository.from(context).getAll()
      val storedKeys = stored.map { it.key }.toSet()
      Log.i(TAG, "reimbursement expected=$expectedKeys total=${stored.size}")
      assertTrue(
        "报销统计应包含本次 2 张：$expectedKeys，实际 keys=$storedKeys",
        storedKeys.containsAll(expectedKeys),
      )
    } finally {
      vm.consumeMessage()
    }
  }

  private companion object {
    const val TAG = "PackShareDeviceTest"
  }
}
