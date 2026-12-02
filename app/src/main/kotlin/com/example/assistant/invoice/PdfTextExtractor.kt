package com.example.assistant.invoice

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一个字体（一个 `/ToUnicode` CMap 分组）解出来的文本。
 *
 * 为什么按字体重切一份：把每个 CMap 的解码合并成一个字符串时，某个字体的字形码会被另一个
 * 字体的 CMap 解成完全无关的文字（子集字体的小码位），价税合计大写里就会混进一段噪声，
 * 「取第一个大写」于是取到噪声。按字体分开才问得出「哪一份读数被它自己的数字印证」。
 *
 * @property fontName PDF 里的字体名（子集字体带 `ABCDEE+` 前缀），只用于日志与分组。
 */
data class PdfTextVariant(
  val fontName: String,
  val text: String,
)

/**
 * PDF 内嵌文件。12306 铁路电子发票把 `rai_issuer_*.xml` 放在 `/EmbeddedFiles` 里，
 * 结构字段比票面文本完整；这里只读 XML，避免把图片等大文件载入内存。
 */
data class PdfEmbeddedFile(
  val name: String,
  val bytes: ByteArray,
)

/**
 * PDF 逐页文本。
 *
 * 文本**保留原样**：不替换 NUL、不归一化全角/`￥`、不拼回被分隔的数字 —— 这些属于
 * `InvoiceSummaryParser` 的预处理，放在这里会掩盖 README §4.5.3 里要靠 NUL 判断的回归样本。
 *
 * @property pages 下标 0 对应第 1 页。
 * @property variants 按字体分组的文本，供「CMap 读数」使用；`text` 仍是全部字体的合并文本。
 */
data class PdfText(
  val pageCount: Int,
  val pages: List<String>,
  val variants: List<PdfTextVariant> = emptyList(),
  /** PDF 内嵌的 XML 文件；没有则为空。 */
  val embeddedFiles: List<PdfEmbeddedFile> = emptyList(),
) {
  val text: String = pages.joinToString(separator = "\n")

  val length: Int
    get() = text.length

  /** NUL 出现次数：README §4.5.3 的「字形间 NUL」样本靠它识别。 */
  val nulCount: Int
    get() = text.count { it == '\u0000' }
}

/**
 * 用 PDFBox-Android（`com.tom-roush:pdfbox-android`）提取文本。
 *
 * 选它而不是桌面 PDFBox 2.x：后者的字体/渲染路径依赖 `java.awt`，Android 上没有。
 * 文本提取走 `PDFTextStripper`，只读内容流与字体 ToUnicode，不做渲染。
 *
 * 一次提取同时产出两种视图：
 * - **合并文本** —— `PDFTextStripper` 的原始输出，顺序即内容流顺序；
 * - **按字体分组（CMap 读数）** —— 每次 `Tj/TJ` 都带着它用的字体，按字体名累计。
 *   分组只切分不重排，所以「同一个字体里的大写 + 数字」是同一份解码，能自证。
 *
 * 约定：
 * - 不可读（损坏、加密、缺字体）→ 返回 null，不抛异常、不猜文本；
 * - 不落临时文件，直接对磁盘文件 `PDDocument.load`。
 */
class PdfTextExtractor(
  context: Context? = null,
  private val sortByPosition: Boolean = false,
) {
  init {
    // PDFBox 预置 CMap/字体资源放在 AAR 的 assets 里，必须先 init 才能解 UniGB-UCS2-H 这类编码。
    context?.let { ensureInitialized(it.applicationContext) }
  }

  fun extract(file: File): PdfText? =
    runCatching {
        PDDocument.load(file).use { document ->
          // 内嵌 XML 先读：票面文本提取失败（字体/CMap 损坏）时仍能靠结构化字段。
          val embeddedFiles = readEmbeddedFiles(document)
          val extracted =
            runCatching {
                val stripper =
                  VariantCollectingStripper().apply {
                    setSortByPosition(this@PdfTextExtractor.sortByPosition)
                    // 不在页尾补换行，避免把空白算进长度
                    setPageEnd("")
                    setPageStart("")
                  }
                val pages =
                  (1..document.numberOfPages).map { page ->
                    stripper.startPage = page
                    stripper.endPage = page
                    stripper.getText(document)
                  }
                val variants =
                  stripper.groups
                    .map { (fontName, text) -> PdfTextVariant(fontName, text.toString()) }
                    .filter { it.text.isNotEmpty() }
                pages to variants
              }
              .getOrDefault(emptyList<String>() to emptyList())
          PdfText(
            pageCount = document.numberOfPages,
            pages = extracted.first,
            variants = extracted.second,
            embeddedFiles = embeddedFiles,
          )
        }
      }
      .getOrNull()

  /** 读取 PDF 的 `/EmbeddedFiles`，只保留 .xml；损坏或不可读的条目跳过。 */
  private fun readEmbeddedFiles(document: PDDocument): List<PdfEmbeddedFile> =
    runCatching {
        val names =
          document.documentCatalog.names?.embeddedFiles?.names
            ?: return@runCatching emptyList()
        names.entries
          .filter { (name, _) -> name.endsWith(".xml", ignoreCase = true) }
          .mapNotNull { (name, spec) ->
            runCatching {
                val bytes = spec.embeddedFile?.toByteArray() ?: return@runCatching null
                PdfEmbeddedFile(name, bytes)
              }
              .getOrNull()
          }
      }
      .getOrDefault(emptyList())

  /**
   * 收集「每个字体解出了什么」。
   *
   * `writeString` 每被调用一次就对应一次 `Tj/TJ`（一次 show 操作只用一个字体），把 `text`
   * 累加到当前字体名下、再交给父类保证合并文本不变。没有 `TextPosition` 的调用（页面/行的
   * 合成换行）不参与分组。
   */
  private class VariantCollectingStripper : PDFTextStripper() {
    val groups = LinkedHashMap<String, StringBuilder>()

    override fun writeString(text: String, textPositions: List<TextPosition>) {
      val fontName = textPositions.firstOrNull()?.font?.name
      if (fontName != null) groups.getOrPut(fontName) { StringBuilder() }.append(text)
      super.writeString(text, textPositions)
    }
  }

  private companion object {
    private val initialized = AtomicBoolean(false)

    fun ensureInitialized(context: Context) {
      if (initialized.compareAndSet(false, true)) {
        PDFBoxResourceLoader.init(context)
      }
    }
  }
}
