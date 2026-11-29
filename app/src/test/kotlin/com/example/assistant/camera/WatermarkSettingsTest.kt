package com.example.assistant.camera

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatermarkSettingsTest {
  private val today = LocalDate.of(2026, 11, 29)

  @Test
  fun `默认开启标题和地点但为空时拍照被拦下`() {
    val error = WatermarkSettings().validate(today)
    assertEquals("水印标题为空，请先填写标题或关闭「显示标题」", error)
  }

  @Test
  fun `关闭标题显示后仍校验地点`() {
    val settings = WatermarkSettings(showTitle = false)
    assertEquals("水印地点为空，请先填写地点或关闭「显示地点」", settings.validate(today))
  }

  @Test
  fun `标题与地点都关闭后可以拍照`() {
    val settings = WatermarkSettings(showTitle = false, showLocation = false)
    assertNull(settings.validate(today))
  }

  @Test
  fun `指定日期未选择时不能拍照`() {
    val settings =
      WatermarkSettings(
        showTitle = false,
        showLocation = false,
        dateMode = WatermarkDateMode.FIXED,
      )
    assertEquals("水印日期为空，请选择具体日期", settings.validate(today))
  }

  @Test
  fun `当天日期按选择的格式输出`() {
    val base = WatermarkSettings(showTitle = false, showLocation = false)
    assertEquals("2026-11-29", base.dateText(today))
    assertEquals(
      "2026年11月29日",
      base.copy(dateFormat = WatermarkDateFormat.CN).dateText(today),
    )
    assertEquals("2026/11/29", base.copy(dateFormat = WatermarkDateFormat.SLASH).dateText(today))
    assertEquals("11月29日", base.copy(dateFormat = WatermarkDateFormat.MONTH_DAY).dateText(today))
  }

  @Test
  fun `指定日期优先于当天`() {
    val settings =
      WatermarkSettings(
        showTitle = false,
        showLocation = false,
        dateMode = WatermarkDateMode.FIXED,
        fixedDate = LocalDate.of(2026, 5, 26),
      )
    assertEquals("2026-05-26", settings.dateText(today))
  }

  @Test
  fun `关闭日期显示后不产生日期行`() {
    val settings =
      WatermarkSettings(
        showTitle = false,
        showLocation = false,
        showDate = false,
        showCoordinates = false,
      )
    assertTrue(settings.lines(point = null, today = today).isEmpty())
  }

  @Test
  fun `水印行按标题 日期 地点 经纬度排列`() {
    val settings =
      WatermarkSettings(
        title = "南昌西站巡检",
        location = "南昌西站",
        showCoordinates = true,
      )
    val lines = settings.lines(GeoPoint(28.6829, 115.8582), today)
    assertEquals(
      listOf("南昌西站巡检", "2026-11-29", "南昌西站", "纬度 28.682900  经度 115.858200"),
      lines,
    )
  }

  @Test
  fun `没有定位结果时隐藏经纬度行`() {
    val settings =
      WatermarkSettings(
        title = "巡检",
        location = "南昌西站",
        showCoordinates = true,
      )
    assertEquals(listOf("巡检", "2026-11-29", "南昌西站"), settings.lines(null, today))
  }

  @Test
  fun `经纬度保留六位小数`() {
    val settings =
      WatermarkSettings(
        showTitle = false,
        showLocation = false,
        showDate = false,
        showCoordinates = true,
      )
    val line = settings.lines(GeoPoint(1.5, -0.25), today).single()
    assertEquals("纬度 1.500000  经度 -0.250000", line)
  }
}
