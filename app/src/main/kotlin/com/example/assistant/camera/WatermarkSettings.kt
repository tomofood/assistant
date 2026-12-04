package com.example.assistant.camera

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 水印在画面里的位置：只有四角。 */
enum class WatermarkPosition(val label: String) {
  TOP_LEFT("左上"),
  TOP_RIGHT("右上"),
  BOTTOM_LEFT("左下"),
  BOTTOM_RIGHT("右下"),
  ;

  val atTop: Boolean
    get() = this == TOP_LEFT || this == TOP_RIGHT

  val atLeft: Boolean
    get() = this == TOP_LEFT || this == BOTTOM_LEFT

  companion object {
    /** 旧版九宫格（上中/居中/下中…）的迁移：中列归左，中间行归下，保持原来的观感。 */
    private val LEGACY: Map<String, WatermarkPosition> =
      mapOf(
        "TOP_CENTER" to TOP_LEFT,
        "MIDDLE_LEFT" to BOTTOM_LEFT,
        "MIDDLE_CENTER" to BOTTOM_LEFT,
        "MIDDLE_RIGHT" to BOTTOM_RIGHT,
        "BOTTOM_CENTER" to BOTTOM_LEFT,
      )

    val display: List<WatermarkPosition> = listOf(TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT)

    fun fromStored(raw: String?): WatermarkPosition =
      display.firstOrNull { it.name == raw } ?: LEGACY[raw] ?: BOTTOM_LEFT
  }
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

/** 一次定位结果；不用 GMS 的 LatLng，避免和 Play Services 类型混淆。 */
data class GeoPoint(
  val latitude: Double,
  val longitude: Double,
)

/** 水印里的一行：左侧项目名称 + 右侧项目内容。 */
data class WatermarkRow(
  val label: String,
  val value: String,
)

/**
 * 要画到图上的内容。
 *
 * 标题单独拿出来（居中 + 加粗 + 下方横线）；其余都是「名称 / 内容」两段式，
 * 绘制时名称左对齐、内容右对齐。
 */
data class WatermarkContent(
  val title: String?,
  val rows: List<WatermarkRow>,
) {
  val isEmpty: Boolean
    get() = title == null && rows.isEmpty()
}

/**
 * 水印配置（DataStore `camera_settings`）。
 *
 * 字段全部有默认值，读到未知/损坏的枚举名时逐项回退默认值，不抛异常。
 */
data class WatermarkSettings(
  val showTitle: Boolean = true,
  val title: String = DEFAULT_TITLE,
  val showDate: Boolean = true,
  /** 水印上的日期；null 表示今天。只在本次进程内有效，不写入 DataStore。 */
  val date: LocalDate? = null,
  val showLocation: Boolean = true,
  val location: String = "",
  /** 纬度和经度是两行，但只有一个开关。 */
  val showCoordinates: Boolean = true,
  val position: WatermarkPosition = WatermarkPosition.BOTTOM_LEFT,
  val fontSize: WatermarkFontSize = WatermarkFontSize.MEDIUM,
  val color: WatermarkColor = WatermarkColor.WHITE,
  val backdrop: WatermarkBackdrop = WatermarkBackdrop.SHADOW,
) {
  /** 日期行文本；[showDate] 为 false 时返回 null。 */
  fun dateText(today: LocalDate = LocalDate.now()): String? =
    if (!showDate) null else DATE_FORMATTER.format(date ?: today)

  /** 按显示项拼出标题与各行；没有可画内容时 [WatermarkContent.isEmpty] 为真。 */
  fun content(point: GeoPoint?, today: LocalDate = LocalDate.now()): WatermarkContent =
    WatermarkContent(
      title = if (showTitle) title.trim().ifEmpty { null } else null,
      rows =
        buildList {
          dateText(today)?.let { add(WatermarkRow("日期", it)) }
          if (showLocation) {
            location.trim().ifEmpty { null }?.let { add(WatermarkRow("地点", it)) }
          }
          // 经度在上、纬度在下；数值带方向单位（东经/西经、北纬/南纬），不带负号。
          if (showCoordinates && point != null) {
            add(WatermarkRow("经度", coordinate(point.longitude, positive = "E", negative = "W")))
            add(WatermarkRow("纬度", coordinate(point.latitude, positive = "N", negative = "S")))
          }
        },
    )

  /**
   * 拍照前校验：显示标题/地点时不能为空。
   *
   * 日期永远有值（未指定就取当天），不再需要校验。
   * 返回 null 表示可以拍；否则是给用户看的原因（拍照按钮会拦下并提示）。
   */
  fun validate(): String? =
    when {
      showTitle && title.isBlank() -> "水印标题为空，请先填写标题或关闭「显示标题」"
      showLocation && location.isBlank() -> "水印地点为空，请先填写地点或关闭「显示地点」"
      else -> null
    }

  companion object {
    /** 标题默认值：场地踏勘是主要用途。 */
    const val DEFAULT_TITLE = "现场踏勘"

    private val DATE_FORMATTER: DateTimeFormatter =
      DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)
  }
}

/** 经纬度：6 位小数 + 方向单位，负值换算成西经/南纬，不写负号。 */
private fun coordinate(value: Double, positive: String, negative: String): String =
  String.format(Locale.US, "%.6f°%s", kotlin.math.abs(value), if (value < 0) negative else positive)
