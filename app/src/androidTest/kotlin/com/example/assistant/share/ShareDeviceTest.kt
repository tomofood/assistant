package com.example.assistant.share

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.BuildConfig
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机分享复验：取 archives/ 下最新的 ZIP，走真实 ShareCoordinator。
 *
 * ```bash
 * MSYS_NO_PATHCONV=1 adb shell am instrument -w \
 *   -e class com.example.assistant.share.ShareDeviceTest \
 *   -e assistant.share true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 *
 * AppID 未配置时应断言：通道 SYSTEM、原因「AppID 未配置」、系统面板成功拉起。
 * 配置了 AppID 时只记录通道与原因，不武断要求走微信（签名未登记等情况会回退）。
 */
@RunWith(AndroidJUnit4::class)
class ShareDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun shareLatestArchive() {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.share true", args.getString("assistant.share") == "true")

    val archives = File(context.filesDir, "archives")
    val sourceArg = args.getString("assistant.share.source")
    val zip =
      if (!sourceArg.isNullOrBlank()) {
        val source = File(context.filesDir, sourceArg.removePrefix("files/"))
        assumeTrue("分享源文件不存在：${source.absolutePath}", source.exists())
        archives.mkdirs()
        val target = File(archives, source.name)
        source.copyTo(target, overwrite = true)
        target
      } else {
        archives.listFiles { file -> file.isFile && file.extension.equals("zip", true) }
          ?.maxByOrNull { it.lastModified() }
      }
    assumeTrue("archives/ 下没有 ZIP，请先跑 InvoiceBundleDeviceTest", zip != null)

    var outcome: ShareOutcome? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
      outcome = shareCoordinator(context).share(zip!!)
    }
    val result = requireNotNull(outcome)

    Log.i(
      TAG,
      "share file=${zip!!.name} bytes=${zip.length()} channel=${result.channel} " +
        "accepted=${result.accepted} reason=${result.reason} message=${result.message}",
    )

    if (BuildConfig.WECHAT_APP_ID.isBlank()) {
      assertEquals(ShareChannel.SYSTEM, result.channel)
      assertEquals("AppID 未配置", result.reason)
      assertTrue("系统面板应成功拉起", result.accepted)
    }
  }

  private companion object {
    const val TAG = "ShareDeviceTest"
  }
}
