package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.invoice.ReviewUiState
import java.io.File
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
 * 真机验收：补全中取消打包 → 回到首页、已扫描列表保留、无 .part 残留。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.InvoicePackCancelDeviceTest \\
 *   -e assistant.pack.cancel true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class InvoicePackCancelDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun cancelDuringEdit_keepsScannedList() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.pack.cancel true",
      args.getString("assistant.pack.cancel") == "true",
    )

    val vm = InvoiceReviewViewModel.from(context)
    vm.start(
      limit = 100,
      range = InvoiceScanRange.Between(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 31)),
    )
    withTimeout(20 * 60_000L) {
      vm.state.first { it is ReviewUiState.Idle || it is ReviewUiState.Failed }
    }
    val all = vm.scanned.value
    assertEquals(35, all.size)

    val incomplete = all.first { it.missingFields().isNotEmpty() }
    vm.toggleSelected(incomplete.stableId)
    vm.packAndShare()
    withTimeout(10_000) { vm.state.first { it is ReviewUiState.Editing } }

    vm.cancelPack()
    Log.i(
      TAG,
      "after cancel state=${vm.state.value} message=${vm.message.value} scanned=${vm.scanned.value.size}",
    )
    assertEquals("已取消打包", vm.message.value)
    assertTrue(vm.state.value is ReviewUiState.Idle)
    assertEquals(35, vm.scanned.value.size)

    delay(2_000)
    assertEquals(35, vm.scanned.value.size)
    val parts =
      File(context.filesDir, "archives").listFiles().orEmpty().filter {
        it.name.endsWith(".part")
      }
    assertTrue("取消后不应残留 .part：${parts.map { it.name }}", parts.isEmpty())
  }

  private companion object {
    const val TAG = "PackCancelDeviceTest"
  }
}
