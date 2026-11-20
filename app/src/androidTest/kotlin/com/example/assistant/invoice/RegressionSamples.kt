package com.example.assistant.invoice

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/**
 * README §4.5.3 的两份合成回归样本，随 androidTest 的 assets 一起装到设备上。
 *
 * 真机那份 zip 已不在工作区（见 README §4.5.3），样本由 `tools/PdfRegressionSamples.java`
 * 生成后放在 `app/src/androidTest/assets/regression/`；首次用到时复制到
 * `files/regression/`，与本文档约定的路径一致，也不依赖 adb push。
 */
internal object RegressionSamples {
  const val DIR = "regression"
  const val CMAP_CONFLICT = "cmap-conflict.pdf"
  const val NUL_BETWEEN_GLYPHS = "nul-between-glyphs.pdf"

  /** `files/regression/`，缺文件时先从 assets 复制。 */
  fun ensure(context: Context): File {
    val target = File(context.filesDir, DIR)
    target.mkdirs()
    val assets = InstrumentationRegistry.getInstrumentation().context.assets
    assets.list(DIR).orEmpty().forEach { name ->
      val file = File(target, name)
      if (file.exists() && file.length() > 0) return@forEach
      runCatching {
        assets.open("$DIR/$name").use { input ->
          file.outputStream().use { output -> input.copyTo(output) }
        }
      }
    }
    return target
  }

  fun file(context: Context, name: String): File = File(ensure(context), name)
}
