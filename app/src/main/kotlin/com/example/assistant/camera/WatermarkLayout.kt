package com.example.assistant.camera

/** 水印整块的左上角坐标（像素）。 */
data class WatermarkAnchor(
  val x: Float,
  val y: Float,
)

/**
 * 水印布局的纯数学部分：只算坐标，不碰 `Bitmap` / `Canvas`，可直接 JVM 单测。
 *
 * 两种坐标：
 * - [anchor]：整块在画面里的落点（四角，边距取短边的 [MARGIN_FRACTION]）；
 * - [block]：块内各元素的相对位置（标题居中、名称左对齐、内容右对齐、标题下横线）。
 */
object WatermarkLayout {
  const val MARGIN_FRACTION = 0.03f

  /** 行距：1.15 倍字号，比原来的 1.35 紧一些。 */
  const val LINE_HEIGHT_FACTOR = 1.15f

  /** 标题字号是正文字号的 1.2 倍。 */
  const val TITLE_SCALE = 1.2f

  /** 名称与内容之间至少隔一个字。 */
  const val MIN_GAP_EM = 1f

  const val PADDING_EM = 0.45f
  const val DIVIDER_GAP_EM = 0.25f
  const val DIVIDER_THICKNESS_EM = 0.06f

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
    val x = if (position.atLeft) margin else maxX
    val y = if (position.atTop) margin else maxY
    return WatermarkAnchor(
      x = x.coerceIn(0f, maxOf(0f, maxX)),
      y = y.coerceIn(0f, maxOf(0f, maxY)),
    )
  }

  /** 一行的两段文字宽度（像素），由绘制层量好后传进来。 */
  data class RowWidths(
    val label: Float,
    val value: Float,
  )

  /**
   * 块内几何，全部相对块左上角，单位像素。
   *
   * @property width 块宽 = max(标题宽, 每行「名称 + 1 字 + 内容」) + 两侧内边距
   * @property rowBaseline 第一行文字的基线
   * @property rowStep 行距（基线到基线）
   */
  data class Block(
    val textSize: Float,
    val titleSize: Float,
    val padding: Float,
    val width: Float,
    val height: Float,
    val titleWidth: Float,
    val titleBaseline: Float,
    val dividerTop: Float,
    val dividerThickness: Float,
    val rowBaseline: Float,
    val rowStep: Float,
  ) {
    val hasTitle: Boolean
      get() = titleWidth > 0f
  }

  /**
   * 计算块内几何。[titleWidth] 传 0 表示不显示标题（此时也不画分隔线）。
   */
  fun block(
    titleWidth: Float,
    rows: List<RowWidths>,
    textSize: Float,
  ): Block {
    val pad = textSize * PADDING_EM
    val gap = textSize * MIN_GAP_EM
    val rowsWidth =
      rows.maxOfOrNull { it.label + gap + it.value }?.plus(pad * 2f) ?: 0f
    val titleBlockWidth = if (titleWidth > 0f) titleWidth + pad * 2f else 0f
    val width = maxOf(titleBlockWidth, rowsWidth)

    val titleSize = textSize * TITLE_SCALE
    val titleLine = if (titleWidth > 0f) titleSize * LINE_HEIGHT_FACTOR else 0f
    val dividerThickness = if (titleWidth > 0f) textSize * DIVIDER_THICKNESS_EM else 0f
    val dividerBlock =
      if (titleWidth > 0f) textSize * DIVIDER_GAP_EM * 2f + dividerThickness else 0f
    val rowsHeight = rows.size * textSize * LINE_HEIGHT_FACTOR

    return Block(
      textSize = textSize,
      titleSize = titleSize,
      padding = pad,
      width = width,
      height = pad * 2f + titleLine + dividerBlock + rowsHeight,
      titleWidth = titleWidth,
      titleBaseline = pad + titleSize,
      dividerTop = pad + titleLine + textSize * DIVIDER_GAP_EM,
      dividerThickness = dividerThickness,
      rowBaseline = pad + titleLine + dividerBlock + textSize,
      rowStep = textSize * LINE_HEIGHT_FACTOR,
    )
  }
}
