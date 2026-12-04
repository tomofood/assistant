package com.example.assistant.invoice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.mail.InvoiceScanner
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 发票「清理临时文件」真机回归：三处运行期目录被清空、目录重建、exports/ 不动。
 *
 * ```
 * adb shell am instrument -w -e class com.example.assistant.invoice.TemporaryFilesClearDeviceTest \
 *   -e assistant.clear true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class TemporaryFilesClearDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun clearTemporaryFiles_removesRuntimeArtifactsAndKeepsUserData() {
    assumeTrue(
      "需要 -e assistant.clear true",
      InstrumentationRegistry.getArguments().getString("assistant.clear") == "true",
    )

    val files = context.filesDir
    val invoicesDir = File(files, "invoices").apply { mkdirs() }
    val extractedDir = File(files, "extracted").apply { mkdirs() }
    val archivesDir = File(files, "archives").apply { mkdirs() }
    val exportsDir = File(files, "exports").apply { mkdirs() }
    val sentinel = File(exportsDir, "clear-test-keep.xlsx").apply { writeText("user data") }

    val probes =
      listOf(
        File(invoicesDir, "probe.pdf").apply { writeBytes(ByteArray(11)) },
        File(extractedDir, "probe.pdf").apply { writeBytes(ByteArray(12)) },
        File(archivesDir, "probe.zip").apply { writeBytes(ByteArray(13)) },
      )
    val expectedBytes = probes.sumOf { it.length() }

    val freed = InvoiceScanner.fromStore(context).clearTemporaryFiles()

    assertTrue("释放字节数应覆盖探针，实际 $freed", freed >= expectedBytes)
    assertEquals("invoices/ 应清空", 0, countFiles(invoicesDir))
    assertEquals("extracted/ 应清空", 0, countFiles(extractedDir))
    assertEquals("archives/ 应清空", 0, countFiles(archivesDir))
    assertTrue("清理后目录应重建", invoicesDir.isDirectory && extractedDir.isDirectory && archivesDir.isDirectory)
    assertTrue("exports/ 不能被清理", sentinel.isFile)
    sentinel.delete()
  }

  private fun countFiles(dir: File): Int = dir.walkTopDown().count { it.isFile }
}
