package com.example.assistant.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream

/**
 * 把水印烧进 JPEG。
 *
 * 流程：按 EXIF 摆正方向 → 按显示项逐行绘制 → 重新编码 JPEG(95) 覆盖目标文件。
 * 只做像素操作，不读写配置、不决定位置（位置由 [WatermarkLayout] 算）。
 *
 * 长边超过 [MAX_EDGE] 时按 2 的幂降采样，避免 4K 原图在低端机上 OOM；
 * 降采样后仍保留原始宽高比，水印字号按新宽度重算，观感不变。
 */
object WatermarkPainter {
  private const val MAX_EDGE = 4096
  private const val JPEG_QUALITY = 95

  /** 绘制并保存；任何一步失败返回 false，调用方保留原图并提示。 */
  fun paint(
    source: File,
    destination: File,
    lines: List<String>,
    settings: WatermarkSettings,
  ): Boolean {
    val decoded = runCatching { decode(source) }.getOrNull() ?: return false
    val oriented = runCatching { applyExif(decoded, source) }.getOrDefault(decoded)
    val painted =
      runCatching {
          if (lines.isEmpty()) oriented else draw(oriented, lines, settings)
        }
        .getOrNull() ?: return false
    return runCatching {
        destination.parentFile?.mkdirs()
        FileOutputStream(destination).use { out ->
          painted.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        }
      }
      .getOrDefault(false)
  }

  private fun decode(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > MAX_EDGE) {
      sample *= 2
    }
    val options =
      BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
      }
    return BitmapFactory.decodeFile(file.absolutePath, options)
  }

  private fun applyExif(bitmap: Bitmap, file: File): Bitmap {
    val orientation =
      runCatching {
          ExifInterface(file.absolutePath)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
        .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
      ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
      ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
      ExifInterface.ORIENTATION_TRANSPOSE -> {
        matrix.postRotate(90f)
        matrix.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_TRANSVERSE -> {
        matrix.postRotate(270f)
        matrix.postScale(-1f, 1f)
      }
      else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
  }

  private fun draw(source: Bitmap, lines: List<String>, settings: WatermarkSettings): Bitmap {
    val bitmap = source.copy(Bitmap.Config.ARGB_8888, true) ?: source
    val canvas = Canvas(bitmap)

    var textSize = bitmap.width * settings.fontSize.fraction
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun configure(size: Float) {
      val color = settings.color.toArgb()
      paint.reset()
      paint.isAntiAlias = true
      paint.color = color
      paint.textSize = size
      paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
      titlePaint.reset()
      titlePaint.isAntiAlias = true
      titlePaint.color = color
      titlePaint.textSize = size
      titlePaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun painter(index: Int): Paint = if (index == 0 && settings.showTitle) titlePaint else paint
    fun widest(): Float =
      lines.indices.maxOfOrNull { index -> painter(index).measureText(lines[index]) } ?: 0f

    configure(textSize)
    val margin = WatermarkLayout.margin(bitmap.width, bitmap.height)
    val available = (bitmap.width - margin * 2f).coerceAtLeast(1f)
    var padding = textSize * 0.45f
    var maxWidth = widest()
    // 标题过长时按可用宽度等比缩小字号，宁可小一点，也不把文字画到画面外。
    if (maxWidth + padding * 2f > available) {
      textSize *= (available - padding * 2f).coerceAtLeast(textSize * 0.2f) / maxWidth
      configure(textSize)
      padding = textSize * 0.45f
      maxWidth = widest()
    }

    val lineHeight = textSize * 1.35f
    val blockWidth = maxWidth + padding * 2f
    val blockHeight = lineHeight * lines.size + padding * 2f
    val anchor =
      WatermarkLayout.anchor(
        blockWidth = blockWidth,
        blockHeight = blockHeight,
        imageWidth = bitmap.width,
        imageHeight = bitmap.height,
        position = settings.position,
      )

    when (settings.backdrop) {
      WatermarkBackdrop.NONE -> Unit
      WatermarkBackdrop.SHADOW -> {
        val radius = textSize * 0.12f
        val offset = textSize * 0.06f
        paint.setShadowLayer(radius, 0f, offset, Color.BLACK)
        titlePaint.setShadowLayer(radius, 0f, offset, Color.BLACK)
      }
      WatermarkBackdrop.PANEL -> {
        val panel =
          Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color =
              if (settings.color == WatermarkColor.BLACK) 0x99FFFFFF.toInt()
              else 0x99000000.toInt()
          }
        val radius = textSize * 0.3f
        canvas.drawRoundRect(
          anchor.x,
          anchor.y,
          anchor.x + blockWidth,
          anchor.y + blockHeight,
          radius,
          radius,
          panel,
        )
      }
    }

    lines.forEachIndexed { index, line ->
      val baseline = anchor.y + padding + textSize + index * lineHeight
      canvas.drawText(line, anchor.x + padding, baseline, painter(index))
    }
    return bitmap
  }

  private fun WatermarkColor.toArgb(): Int =
    when (this) {
      WatermarkColor.WHITE -> Color.WHITE
      WatermarkColor.BLACK -> Color.BLACK
      WatermarkColor.YELLOW -> 0xFFFFEB3B.toInt()
    }
}
