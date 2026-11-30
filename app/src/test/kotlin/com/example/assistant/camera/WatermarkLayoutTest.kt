package com.example.assistant.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatermarkLayoutTest {
  private val imageWidth = 1000
  private val imageHeight = 2000
  private val blockWidth = 200f
  private val blockHeight = 100f
  private val margin = WatermarkLayout.margin(imageWidth, imageHeight)

  @Test
  fun `边距取短边的百分之三`() {
    assertEquals(30f, margin, 0.001f)
    assertEquals(9f, WatermarkLayout.margin(300, 300), 0.001f)
  }

  @Test
  fun `四角位置都落在预期坐标`() {
    val expected =
      mapOf(
        WatermarkPosition.TOP_LEFT to (margin to margin),
        WatermarkPosition.TOP_RIGHT to (imageWidth - margin - blockWidth to margin),
        WatermarkPosition.BOTTOM_LEFT to (margin to imageHeight - margin - blockHeight),
        WatermarkPosition.BOTTOM_RIGHT to
          (imageWidth - margin - blockWidth to imageHeight - margin - blockHeight),
      )

    assertEquals(4, WatermarkPosition.display.size)
    expected.forEach { (position, pair) ->
      val anchor =
        WatermarkLayout.anchor(blockWidth, blockHeight, imageWidth, imageHeight, position)
      assertEquals("$position x", pair.first, anchor.x, 0.001f)
      assertEquals("$position y", pair.second, anchor.y, 0.001f)
    }
  }

  @Test
  fun `整块比画面还大时夹到左上角不画到图外`() {
    val anchor =
      WatermarkLayout.anchor(
        blockWidth = 2000f,
        blockHeight = 3000f,
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        position = WatermarkPosition.BOTTOM_RIGHT,
      )
    assertEquals(0f, anchor.x, 0.001f)
    assertEquals(0f, anchor.y, 0.001f)
  }

  @Test
  fun `宽高相同的正方形画面左右对称`() {
    val left = WatermarkLayout.anchor(100f, 50f, 800, 800, WatermarkPosition.TOP_LEFT)
    val right = WatermarkLayout.anchor(100f, 50f, 800, 800, WatermarkPosition.TOP_RIGHT)
    assertEquals(800f, left.x + 100f + right.x, 0.001f)
  }

  @Test
  fun `块宽取最宽的一行加上两侧内边距`() {
    val block =
      WatermarkLayout.block(
        titleWidth = 0f,
        rows = listOf(WatermarkLayout.RowWidths(label = 100f, value = 50f)),
        textSize = 10f,
      )
    // 名称 100 + 间隔 1 字 10 + 内容 50 = 160，再加两侧 4.5
    assertEquals(169f, block.width, 0.001f)
  }

  @Test
  fun `标题比所有行都宽时按标题算块宽`() {
    val block =
      WatermarkLayout.block(
        titleWidth = 300f,
        rows = listOf(WatermarkLayout.RowWidths(label = 20f, value = 20f)),
        textSize = 10f,
      )
    assertEquals(309f, block.width, 0.001f)
  }

  @Test
  fun `名称与内容之间至少留一个字`() {
    val textSize = 10f
    val narrow = WatermarkLayout.RowWidths(label = 100f, value = 20f)
    val wide = WatermarkLayout.RowWidths(label = 100f, value = 200f)
    val block = WatermarkLayout.block(0f, listOf(narrow, wide), textSize)
    val narrowGap = block.width - block.padding * 2f - narrow.label - narrow.value
    assertTrue("窄行间隔应 ≥ 1 字，实际 $narrowGap", narrowGap >= textSize)
  }

  @Test
  fun `标题字号是正文的12倍且行距115倍`() {
    val block = WatermarkLayout.block(100f, listOf(WatermarkLayout.RowWidths(10f, 10f)), 10f)
    assertEquals(12f, block.titleSize, 0.001f)
    assertEquals(11.5f, block.rowStep, 0.001f)
    assertEquals(4.5f, block.padding, 0.001f)
    assertEquals(0.6f, block.dividerThickness, 0.001f)
  }

  @Test
  fun `没有标题时没有分隔线也不占标题高度`() {
    val rows = listOf(WatermarkLayout.RowWidths(50f, 50f))
    val withTitle = WatermarkLayout.block(100f, rows, 10f)
    val without = WatermarkLayout.block(0f, rows, 10f)
    assertEquals(0f, without.dividerThickness, 0.001f)
    assertTrue(without.height < withTitle.height)
    assertEquals(9f + 11.5f, without.height, 0.001f)
  }

  @Test
  fun `标题块高度含标题行 两条间距 与分隔线`() {
    val textSize = 10f
    val block = WatermarkLayout.block(100f, listOf(WatermarkLayout.RowWidths(50f, 50f)), textSize)
    val expected =
      textSize * WatermarkLayout.PADDING_EM * 2f +
        block.titleSize * WatermarkLayout.LINE_HEIGHT_FACTOR +
        textSize * WatermarkLayout.DIVIDER_GAP_EM * 2f +
        block.dividerThickness +
        textSize * WatermarkLayout.LINE_HEIGHT_FACTOR
    assertEquals(expected, block.height, 0.001f)
  }

  @Test
  fun `标题基线在首行上方`() {
    val block = WatermarkLayout.block(100f, listOf(WatermarkLayout.RowWidths(50f, 50f)), 10f)
    assertTrue(block.titleBaseline < block.dividerTop)
    assertTrue(block.dividerTop < block.rowBaseline)
  }
}
