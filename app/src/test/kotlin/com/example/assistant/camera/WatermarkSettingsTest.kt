package com.example.assistant.camera

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatermarkSettingsTest {
  private val today = LocalDate.of(2026, 11, 30)

  @Test
  fun `标题默认值是现场踏勘`() {
    assertEquals("现场踏勘", WatermarkSettings().title)
  }

  @Test
  fun `默认地点为空时拍照被拦下`() {
    assertEquals("水印地点为空，请先填写地点或关闭「显示地点」", WatermarkSettings().validate())
  }

  @Test
  fun `标题清空且仍显示时拍照被拦下`() {
    val settings = WatermarkSettings(showLocation = false, title = "   ")
    assertEquals("水印标题为空，请先填写标题或关闭「显示标题」", settings.validate())
  }

  @Test
  fun `标题与地点都关闭后可以拍照`() {
    val settings = WatermarkSettings(showTitle = false, showLocation = false)
    assertNull(settings.validate())
  }

  @Test
  fun `日期统一为年月日格式`() {
    assertEquals("2026年11月30日", WatermarkSettings().dateText(today))
  }

  @Test
  fun `指定日期优先于今天`() {
    val settings = WatermarkSettings(date = LocalDate.of(2026, 5, 26))
    assertEquals("2026年5月26日", settings.dateText(today))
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
    assertTrue(settings.content(point = null, today = today).isEmpty)
  }

  @Test
  fun `水印内容按标题 日期 地点 经度 纬度排列`() {
    val settings = WatermarkSettings(title = "南昌西站巡检", location = "南昌西站")
    val content = settings.content(GeoPoint(28.6829, 115.8582), today)
    assertEquals("南昌西站巡检", content.title)
    assertEquals(
      listOf(
        "日期" to "2026年11月30日",
        "地点" to "南昌西站",
        "经度" to "115.858200°E",
        "纬度" to "28.682900°N",
      ),
      content.rows.map { it.label to it.value },
    )
  }

  @Test
  fun `经度在纬度的上一行`() {
    val rows =
      WatermarkSettings(showDate = false, showLocation = false)
        .content(GeoPoint(28.6829, 115.8582), today)
        .rows
    assertEquals(listOf("经度", "纬度"), rows.map { it.label })
  }

  @Test
  fun `南纬西经换算成方向单位且不带负号`() {
    val rows =
      WatermarkSettings(showTitle = false, showLocation = false, showDate = false)
        .content(GeoPoint(-33.8688, -70.6693), today)
        .rows
    assertEquals(listOf("经度" to "70.669300°W", "纬度" to "33.868800°S"), rows.map { it.label to it.value })
  }

  @Test
  fun `没有定位结果时隐藏经纬度两行`() {
    val settings = WatermarkSettings(title = "巡检", location = "南昌西站")
    assertEquals(
      listOf("日期" to "2026年11月30日", "地点" to "南昌西站"),
      settings.content(null, today).rows.map { it.label to it.value },
    )
  }

  @Test
  fun `关闭经纬度时两行一起消失`() {
    val settings = WatermarkSettings(showLocation = false, showCoordinates = false)
    assertTrue(settings.content(GeoPoint(1.5, -0.25), today).rows.none { it.label == "纬度" })
  }

  @Test
  fun `经纬度保留六位小数并带方向`() {
    val settings =
      WatermarkSettings(
        showTitle = false,
        showLocation = false,
        showDate = false,
        showCoordinates = true,
      )
    val rows = settings.content(GeoPoint(1.5, -0.25), today).rows
    assertEquals(listOf("经度" to "0.250000°W", "纬度" to "1.500000°N"), rows.map { it.label to it.value })
  }

  @Test
  fun `关闭标题显示时内容里没有标题`() {
    val content = WatermarkSettings(showTitle = false, showLocation = false).content(null, today)
    assertNull(content.title)
  }

  @Test
  fun `旧版九宫格位置迁移到四角`() {
    assertEquals(WatermarkPosition.TOP_LEFT, WatermarkPosition.fromStored("TOP_CENTER"))
    assertEquals(WatermarkPosition.BOTTOM_LEFT, WatermarkPosition.fromStored("MIDDLE_CENTER"))
    assertEquals(WatermarkPosition.BOTTOM_RIGHT, WatermarkPosition.fromStored("MIDDLE_RIGHT"))
    assertEquals(WatermarkPosition.BOTTOM_LEFT, WatermarkPosition.fromStored(null))
    assertEquals(WatermarkPosition.TOP_RIGHT, WatermarkPosition.fromStored("TOP_RIGHT"))
  }
}
