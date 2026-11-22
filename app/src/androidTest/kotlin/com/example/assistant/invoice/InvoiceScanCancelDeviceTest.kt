package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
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
 * 真机验收：扫描中取消立即回到 Idle，不留下半批发票。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.InvoiceScanCancelDeviceTest \\
 *   -e assistant.scan.cancel true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class InvoiceScanCancelDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun cancelWhileScanning_returnsToIdle() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.scan.cancel true",
      args.getString("assistant.scan.cancel") == "true",
    )

    val vm = InvoiceReviewViewModel.from(context)
    vm.start(
      limit = 200,
      range = InvoiceScanRange.Between(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 31)),
    )
    withTimeout(10_000) { vm.state.first { it is ReviewUiState.Scanning } }
    delay(3_000)

    vm.cancelScan()
    Log.i(TAG, "cancel requested state=${vm.state.value} message=${vm.message.value}")
    assertEquals("已取消扫描", vm.message.value)
    assertTrue(vm.state.value is ReviewUiState.Idle)

    // 等 5 秒确认没有“取消后又被旧协程写回扫描中/列表”。
    delay(5_000)
    assertTrue(vm.state.value is ReviewUiState.Idle)
    assertTrue(vm.scanned.value.isEmpty())
  }

  private companion object {
    const val TAG = "ScanCancelDeviceTest"
  }
}
