package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.data.settings.createInvoiceScanSettingsStore
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.invoice.ReviewUiState
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机验收：设置页的默认值驱动扫描参数，扫描页临时值可覆盖。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.InvoiceScanSettingsDeviceTest \\
 *   -e assistant.scan.settings true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class InvoiceScanSettingsDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun settingsDriveScanParameters() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.scan.settings true",
      args.getString("assistant.scan.settings") == "true",
    )

    val store = createInvoiceScanSettingsStore(context)
    val original = store.read()
    val vm = InvoiceReviewViewModel.from(context)
    try {
      // 1. 设置页：近 7 天 + 200 → 扫描页默认值。
      store.save(InvoiceScanSettings(InvoiceScanRange.Last7Days, 200))
      vm.refreshScanDefaults()
      val defaults1 =
        withTimeout(10_000) {
          vm.scanDefaults.first { it.range == InvoiceScanRange.Last7Days && it.limit == 200 }
        }
      assertEquals(200, defaults1.limit)

      vm.start()
      val applied1 =
        withTimeout(10_000) {
          vm.lastScan.first { it?.limit == 200 && it.range == InvoiceScanRange.Last7Days }
        }!!
      val count1 = awaitInvoices(vm)
      // 近 7 天的张数取决于设备邮箱当天内容，只记录；参数本身必须来自设置页。
      Log.i(TAG, "scenario1 last7/200 applied=$applied1 invoices=$count1")
      assertEquals(200, applied1.limit)

      // 2. 临时参数覆盖：2026-06-01 ~ 2026-07-31 + 100。
      val between =
        InvoiceScanRange.Between(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 31))
      vm.start(limit = 100, range = between)
      val applied2 =
        withTimeout(10_000) {
          vm.lastScan.first { it?.limit == 100 && it.range == between }
        }!!
      assertEquals(100, applied2.limit)
      assertEquals(between, applied2.range)
      val count2 = awaitInvoices(vm)
      Log.i(TAG, "scenario2 between/100 applied=$applied2 invoices=$count2")
      assertEquals(35, count2)

      // 3. 设置页：不限 + 50 → 扫描默认 50，只取最近 50 封。
      store.save(InvoiceScanSettings(InvoiceScanRange.All, 50))
      vm.refreshScanDefaults()
      withTimeout(10_000) { vm.scanDefaults.first { it.limit == 50 } }

      vm.start()
      val applied3 =
        withTimeout(10_000) {
          vm.lastScan.first { it?.limit == 50 && it.range == InvoiceScanRange.All }
        }!!
      assertEquals(InvoiceScanRange.All, applied3.range)
      assertEquals(50, applied3.limit)
      val count3 = awaitInvoices(vm)
      Log.i(TAG, "scenario3 all/50 applied=$applied3 invoices=$count3")
      assertTrue("最近 50 封的 N 必须为 50", applied3.limit == 50)
    } finally {
      vm.cancelScan()
      store.save(original)
    }
  }

  /** 扫描结束后回到 [ReviewUiState.Idle]（或失败）；列表已写入 [InvoiceReviewViewModel.scanned]。 */
  private suspend fun awaitInvoices(vm: InvoiceReviewViewModel): Int =
    withTimeout(20 * 60_000L) {
      vm.state.first { it is ReviewUiState.Idle || it is ReviewUiState.Failed }
      vm.scanned.value.size
    }

  private companion object {
    const val TAG = "ScanSettingsDeviceTest"
  }
}
