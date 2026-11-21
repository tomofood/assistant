package com.example.assistant.invoice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 无邮箱依赖的 Room 冒烟测试：同构 34 张合成数据，验证真实 SQLite 的插入/跳过/持久化。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.invoice.ReimbursementRoomSmokeTest \\
 *   -e assistant.room.smoke true \\
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ReimbursementRoomSmokeTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun roomSmoke() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.room.smoke true", args.getString("assistant.room.smoke") == "true")

    val rows =
      (1..34).map { index ->
        InvoicePreview(
          stableId = "$index:0",
          contentHash = "smoke-hash-$index",
          fileName = "smoke-$index.pdf",
          invoiceNumber = "263620000000000000${index.toString().padStart(2, '0')}",
          project = if (index % 3 == 0) "*生产生活服务*餐饮费" else "车票：南昌西-安庆",
          displayDate = LocalDate.of(2026, 6, 1).plusDays(index.toLong()),
          amountCents = 100 * index,
        )
      }

    ReimbursementRoomChecks.verify(context, rows)
  }
}
