package com.example.assistant.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 现场拍照的真机回归：水印合成真的改像素、设置能落 DataStore 再读回。
 *
 * 手动入口：
 * ```
 * adb shell am instrument -w -e class com.example.assistant.camera.CameraWatermarkDeviceTest \
 *   -e assistant.camera true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class CameraWatermarkDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun 水印合成与无水印底图存在可见差异() {
    assumeTrue("需要 -e assistant.camera true", enabled())
    val dir = File(context.filesDir, "camera-test").apply { mkdirs() }
    val source = File(dir, "source.jpg")
    writeSolid(source, 800, 600)

    val settings =
      WatermarkSettings(
        title = "南昌西站巡检",
        location = "南昌西站",
        position = WatermarkPosition.BOTTOM_RIGHT,
        fontSize = WatermarkFontSize.LARGE,
        color = WatermarkColor.WHITE,
        backdrop = WatermarkBackdrop.PANEL,
      )
    val content = settings.content(GeoPoint(28.6829, 115.8582), LocalDate.of(2026, 11, 30))
    assertEquals(4, content.rows.size)
    assertEquals("南昌西站巡检", content.title)

    val painted = File(dir, "painted.jpg")
    val blank = File(dir, "blank.jpg")
    assertTrue(WatermarkPainter.paint(source, painted, content, settings))
    assertTrue(
      WatermarkPainter.paint(source, blank, WatermarkContent(title = null, rows = emptyList()), settings)
    )

    val paintedBitmap = BitmapFactory.decodeFile(painted.absolutePath)
    val blankBitmap = BitmapFactory.decodeFile(blank.absolutePath)
    assertEquals(800, paintedBitmap.width)
    assertEquals(600, paintedBitmap.height)

    var changed = 0
    for (x in 0 until 800 step 2) {
      for (y in 0 until 600 step 2) {
        val a = paintedBitmap.getPixel(x, y)
        val b = blankBitmap.getPixel(x, y)
        val distance =
          abs(Color.red(a) - Color.red(b)) +
            abs(Color.green(a) - Color.green(b)) +
            abs(Color.blue(a) - Color.blue(b))
        if (distance > 60) changed++
      }
    }
    assertTrue("水印应产生成片可见差异，实际 changed=$changed", changed > 200)

    source.delete()
    painted.delete()
    blank.delete()
    paintedBitmap.recycle()
    blankBitmap.recycle()
  }

  @Test
  fun 水印设置除日期外能原样读回_日期不落盘() = runBlocking {
    assumeTrue("需要 -e assistant.camera true", enabled())
    val store = createCameraSettingsStore(context)
    val expected =
      WatermarkSettings(
        showTitle = true,
        title = "巡检",
        showDate = true,
        date = LocalDate.of(2026, 5, 26),
        showLocation = true,
        location = "南昌西站",
        showCoordinates = false,
        position = WatermarkPosition.TOP_RIGHT,
        fontSize = WatermarkFontSize.LARGE,
        color = WatermarkColor.YELLOW,
        backdrop = WatermarkBackdrop.PANEL,
      )
    store.save(expected)
    val readBack = store.settings.first()
    // 日期只在本进程内有效，DataStore 不保存；其余设置照常读回。
    assertNull(readBack.date)
    assertEquals(expected.copy(date = null), readBack)
    // 还原默认值，避免污染后续手工测试。
    store.save(WatermarkSettings())
  }

  private fun writeSolid(file: File, width: Int, height: Int) {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.rgb(30, 60, 90))
    FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    bitmap.recycle()
  }

  private fun enabled(): Boolean =
    InstrumentationRegistry.getArguments().getString("assistant.camera") == "true"
}
