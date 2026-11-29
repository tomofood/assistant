package com.example.assistant.camera

/** 水印整块的左上角坐标（像素）。 */
data class WatermarkAnchor(
  val x: Float,
  val y: Float,
)

/**
 * 水印布局的纯数学部分：只算坐标，不碰 `Bitmap` / `Canvas`，可直接 JVM 单测。
 *
 * 边距取短边的 [MARGIN_FRACTION]；整块超出画面时把坐标夹回画面内（宁可贴边，不画到图外）。
 */
object WatermarkLayout {
  const val MARGIN_FRACTION = 0.03f

  fun margin(imageWidth: Int, imageHeight: Int): Float =
    minOf(imageWidth, imageHeight) * MARGIN_FRACTION

  fun anchor(
    blockWidth: Float,
    blockHeight: Float,
    imageWidth: Int,
    imageHeight: Int,
    position: WatermarkPosition,
    margin: Float = margin(imageWidth, imageHeight),
  ): WatermarkAnchor {
    val maxX = imageWidth - margin - blockWidth
    val maxY = imageHeight - margin - blockHeight
    val x =
      when (position.column) {
        0 -> margin
        1 -> (imageWidth - blockWidth) / 2f
        else -> maxX
      }
    val y =
      when (position.row) {
        0 -> margin
        1 -> (imageHeight - blockHeight) / 2f
        else -> maxY
      }
    return WatermarkAnchor(
      x = x.coerceIn(0f, maxOf(0f, maxX)),
      y = y.coerceIn(0f, maxOf(0f, maxY)),
    )
  }
}
