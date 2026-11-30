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
 * 只做像素操作，不读写配置、不决定位置（位置与块内几何由 [WatermarkLayout] 算）。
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
    content: WatermarkContent,
    settings: WatermarkSettings,
  ): Boolean {
    val decoded = runCatching { decode(source) }.getOrNull() ?: return false
    val oriented = runCatching { applyExif(decoded, source) }.getOrDefault(decoded)
    val painted =
      runCatching {
          if (content.isEmpty) oriented else draw(oriented, content, settings)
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

  private fun draw(source: Bitmap, content: WatermarkContent, settings: WatermarkSettings): Bitmap {
    val bitmap = source.copy(Bitmap.Config.ARGB_8888, true) ?: source
    val canvas = Canvas(bitmap)

    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val args = Args(content, settings, paint, titlePaint)

    var textSize = bitmap.width * settings.fontSize.fraction
    var block = args.measure(textSize)
    val margin = WatermarkLayout.margin(bitmap.width, bitmap.height)
    val available = (bitmap.width - margin * 2f).coerceAtLeast(1f)
    // 整块比可用宽度还宽时按比例缩字号；宽度与字号近似线性，两三轮就收敛。
    var guard = 0
    while (block.width > available && guard++ < 4 && textSize > 2f) {
      textSize = (textSize * (available / block.width)).coerceAtLeast(textSize * 0.2f)
      block = args.measure(textSize)
    }

    val anchor =
      WatermarkLayout.anchor(
        blockWidth = block.width,
        blockHeight = block.height,
        imageWidth = bitmap.width,
        imageHeight = bitmap.height,
        position = settings.position,
      )

    when (settings.backdrop) {
      WatermarkBackdrop.NONE -> Unit
      WatermarkBackdrop.SHADOW -> {
        val radius = block.textSize * 0.12f
        val offset = block.textSize * 0.06f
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
        val radius = block.textSize * 0.3f
        canvas.drawRoundRect(
          anchor.x,
          anchor.y,
          anchor.x + block.width,
          anchor.y + block.height,
          radius,
          radius,
          panel,
        )
      }
    }

    val left = anchor.x + block.padding
    val right = anchor.x + block.width - block.padding

    content.title?.let { title ->
      val x = anchor.x + (block.width - block.titleWidth) / 2f
      canvas.drawText(title, x, anchor.y + block.titleBaseline, titlePaint)
      val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = settings.color.toArgb() }
      val top = anchor.y + block.dividerTop
      canvas.drawRect(left, top, right, top + block.dividerThickness, divider)
    }

    content.rows.forEachIndexed { index, row ->
      val baseline = anchor.y + block.rowBaseline + index * block.rowStep
      canvas.drawText(row.label, left, baseline, paint)
      val valueWidth = paint.measureText(row.value)
      canvas.drawText(row.value, right - valueWidth, baseline, paint)
    }
    return bitmap
  }

  /** 量一遍块内各段文字宽度；[measure] 与 [draw] 必须用同一组 Paint。 */
  private class Args(
    private val content: WatermarkContent,
    private val settings: WatermarkSettings,
    private val paint: Paint,
    private val titlePaint: Paint,
  ) {
    fun measure(textSize: Float): WatermarkLayout.Block {
      configure(textSize)
      val titleWidth = content.title?.let { titlePaint.measureText(it) } ?: 0f
      val rows =
        content.rows.map {
          WatermarkLayout.RowWidths(
            label = paint.measureText(it.label),
            value = paint.measureText(it.value),
          )
        }
      return WatermarkLayout.block(titleWidth = titleWidth, rows = rows, textSize = textSize)
    }

    private fun configure(size: Float) {
      val color = settings.color.toArgb()
      paint.reset()
      paint.isAntiAlias = true
      paint.color = color
      paint.textSize = size
      paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
      titlePaint.reset()
      titlePaint.isAntiAlias = true
      titlePaint.color = color
      titlePaint.textSize = size * WatermarkLayout.TITLE_SCALE
      titlePaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
  }

  private fun WatermarkColor.toArgb(): Int =
    when (this) {
      WatermarkColor.WHITE -> Color.WHITE
      WatermarkColor.BLACK -> Color.BLACK
      WatermarkColor.YELLOW -> 0xFFFFEB3B.toInt()
    }
}
