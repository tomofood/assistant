package com.example.assistant.camera

import org.junit.Assert.assertEquals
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
  fun `九宫格九个位置都落在预期坐标`() {
    val expected =
      mapOf(
        WatermarkPosition.TOP_LEFT to (margin to margin),
        WatermarkPosition.TOP_CENTER to ((imageWidth - blockWidth) / 2f to margin),
        WatermarkPosition.TOP_RIGHT to (imageWidth - margin - blockWidth to margin),
        WatermarkPosition.MIDDLE_LEFT to (margin to (imageHeight - blockHeight) / 2f),
        WatermarkPosition.MIDDLE_CENTER to
          ((imageWidth - blockWidth) / 2f to (imageHeight - blockHeight) / 2f),
        WatermarkPosition.MIDDLE_RIGHT to
          (imageWidth - margin - blockWidth to (imageHeight - blockHeight) / 2f),
        WatermarkPosition.BOTTOM_LEFT to (margin to imageHeight - margin - blockHeight),
        WatermarkPosition.BOTTOM_CENTER to
          ((imageWidth - blockWidth) / 2f to imageHeight - margin - blockHeight),
        WatermarkPosition.BOTTOM_RIGHT to
          (imageWidth - margin - blockWidth to imageHeight - margin - blockHeight),
      )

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
}
