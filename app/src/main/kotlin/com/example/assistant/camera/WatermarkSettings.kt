package com.example.assistant.camera

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 水印在画面里的九宫格位置。 */
enum class WatermarkPosition(val label: String) {
  TOP_LEFT("左上"),
  TOP_CENTER("上中"),
  TOP_RIGHT("右上"),
  MIDDLE_LEFT("左中"),
  MIDDLE_CENTER("居中"),
  MIDDLE_RIGHT("右中"),
  BOTTOM_LEFT("左下"),
  BOTTOM_CENTER("下中"),
  BOTTOM_RIGHT("右下"),
  ;

  val row: Int
    get() = ordinal / 3

  val column: Int
    get() = ordinal % 3
}

/**
 * 字号档位：按成品图片**宽度**的比例计算，不写死像素。
 *
 * 同一档位在 1080p 与 4K 上占画面比例一致，换手机不用重调。
 */
enum class WatermarkFontSize(val label: String, val fraction: Float) {
  SMALL("小", 0.032f),
  MEDIUM("中", 0.042f),
  LARGE("大", 0.055f),
}

enum class WatermarkColor(val label: String) {
  WHITE("白色"),
  BLACK("黑色"),
  YELLOW("黄色"),
}

/** 底色：无 / 文字描边阴影 / 半透明底板。 */
enum class WatermarkBackdrop(val label: String) {
  NONE("无"),
  SHADOW("描边阴影"),
  PANEL("半透明黑底"),
}

enum class WatermarkDateMode(val label: String) {
  TODAY("当天"),
  FIXED("指定日期"),
}

enum class WatermarkDateFormat(val label: String, val pattern: String) {
  ISO("2026-11-29", "yyyy-MM-dd"),
  CN("2026年11月29日", "yyyy年M月d日"),
  SLASH("2026/11/29", "yyyy/MM/dd"),
  MONTH_DAY("11月29日", "M月d日"),
}

/** 一次定位结果；不用 GMS 的 LatLng，避免和 Play Services 类型混淆。 */
data class GeoPoint(
  val latitude: Double,
  val longitude: Double,
)

/**
 * 水印配置（DataStore `camera_settings`）。
 *
 * 字段全部有默认值，读到未知/损坏的枚举名时逐项回退默认值，不抛异常。
 */
data class WatermarkSettings(
  val showTitle: Boolean = true,
  val title: String = "",
  val showDate: Boolean = true,
  val dateMode: WatermarkDateMode = WatermarkDateMode.TODAY,
  val fixedDate: LocalDate? = null,
  val dateFormat: WatermarkDateFormat = WatermarkDateFormat.ISO,
  val showLocation: Boolean = true,
  val location: String = "",
  val showCoordinates: Boolean = true,
  val position: WatermarkPosition = WatermarkPosition.BOTTOM_LEFT,
  val fontSize: WatermarkFontSize = WatermarkFontSize.MEDIUM,
  val color: WatermarkColor = WatermarkColor.WHITE,
  val backdrop: WatermarkBackdrop = WatermarkBackdrop.SHADOW,
) {
  /** 日期行文本；[showDate] 为 false 或指定日期为空时返回 null。 */
  fun dateText(today: LocalDate = LocalDate.now()): String? {
    if (!showDate) return null
    val date = if (dateMode == WatermarkDateMode.TODAY) today else fixedDate
    return date?.format(DateTimeFormatter.ofPattern(dateFormat.pattern, Locale.CHINA))
  }

  /** 按显示项拼出要画的行；没有可画内容时返回空列表。 */
  fun lines(point: GeoPoint?, today: LocalDate = LocalDate.now()): List<String> =
    buildList {
      if (showTitle) {
        title.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
      }
      dateText(today)?.let { add(it) }
      if (showLocation) {
        location.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
      }
      if (showCoordinates && point != null) {
        add(String.format(Locale.US, "纬度 %.6f  经度 %.6f", point.latitude, point.longitude))
      }
    }

  /**
   * 拍照前校验：显示标题/地点时不能为空，指定日期必须已选。
   *
   * 返回 null 表示可以拍；否则是给用户看的原因（拍照按钮会拦下并提示）。
   */
  fun validate(today: LocalDate = LocalDate.now()): String? =
    when {
      showTitle && title.isBlank() -> "水印标题为空，请先填写标题或关闭「显示标题」"
      showLocation && location.isBlank() -> "水印地点为空，请先填写地点或关闭「显示地点」"
      showDate && dateText(today) == null -> "水印日期为空，请选择具体日期"
      else -> null
    }
}
