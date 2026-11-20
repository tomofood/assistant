package com.example.assistant.invoice

/** 发票号码的来源，用于日志与人工核对。 */
enum class InvoiceNumberSource {
  /** 文件名里的 20 位数字（分享原件的命名通常直接带号码）。 */
  FILE_NAME,

  /** PDF 全文里唯一的 20 位数字。 */
  PDF_TEXT,
}

/**
 * 号码提取结果。
 *
 * @property invoiceNumber 20 位号码；不确定时为 null，不猜。
 * @property source 号码来自文件名还是 PDF 全文；null 表示没取到。
 * @property candidates 全部候选（按出现顺序去重），供日志核对。
 * @property warnings 需要人看一眼的异常（多个不同号码等）。
 */
data class InvoiceNumberResult(
  val invoiceNumber: String? = null,
  val source: InvoiceNumberSource? = null,
  val candidates: List<String> = emptyList(),
  val warnings: List<String> = emptyList(),
)

/**
 * 类型 1（`parsedFrom == null`）的发票号码提取。
 *
 * 优先级（README §4.3 的字段契约）：
 * 1. **文件名里的 20 位数字** —— 平台导出的文件名形如
 *    `dzfp_26364000000064324231_销售方_20260716162432.pdf`，号码是直接可信的；
 * 2. **PDF 全文唯一的 20 位数字** —— 文件名没有号码时（如 `滴滴电子发票.pdf`）从票面取，
 *    只有恰好一个不同值时才采信；
 * 3. 都不满足 → `null`。
 *
 * 多个不同号码一律不猜：文件名有多个时记 warning 并退到 PDF；PDF 也有多个时返回 null
 * 并记 warning，等人工确认。号码错比号码空更糟 —— 报销统计以号码为身份键。
 *
 * 只认**连续** 20 位数字（`(?<!\d)\d{20}(?!\d)`），不把被空格/NUL 分开的数字拼起来：
 * 拼数字会把相邻两栏的无关数字粘成一个不存在的号码，与「不猜」的原则冲突。
 * 今天提取到的票面号码都是连续串；若将来遇到被字形分隔的票面，另开一轮处理。
 */
class InvoiceNumberParser(
  /** 归一化沿用 [InvoiceSummaryParser.normalize]：全角数字 → 半角、NUL → 空格、`￥` → `¥`。 */
  private val normalizer: InvoiceSummaryParser = InvoiceSummaryParser(),
) {

  /**
   * @param fileName 分享原件的文件名（未解码也可，[AttachmentFileName] 已在扫描阶段解过）。
   * @param pdfText PDF 全文；null 表示没有文本（未提取或提取失败）。
   */
  fun parse(fileName: String?, pdfText: String?): InvoiceNumberResult {
    val warnings = mutableListOf<String>()

    val fromName = numbersIn(fileName)
    if (fromName.size == 1) {
      return InvoiceNumberResult(
        invoiceNumber = fromName[0],
        source = InvoiceNumberSource.FILE_NAME,
        candidates = fromName,
      )
    }
    if (fromName.size > 1) {
      warnings +=
        "文件名里有 ${fromName.size} 个不同的 20 位数字（${fromName.joinToString("、")}），" +
          "无法确定哪个是发票号码，改用 PDF 全文"
    }

    val fromText = numbersIn(pdfText)
    return when (fromText.size) {
      1 ->
        InvoiceNumberResult(
          invoiceNumber = fromText[0],
          source = InvoiceNumberSource.PDF_TEXT,
          candidates = fromText,
          warnings = warnings,
        )
      0 -> InvoiceNumberResult(warnings = warnings)
      else -> {
        warnings +=
          "PDF 全文有 ${fromText.size} 个不同的 20 位数字（${fromText.joinToString("、")}），" +
            "无法确定哪个是发票号码，号码留空待人工确认"
        InvoiceNumberResult(candidates = fromText, warnings = warnings)
      }
    }
  }

  /**
   * 全部连续 20 位数字（按出现顺序去重）。
   *
   * 入参可以是文件名或 PDF 全文：先归一化全角数字，再按「前后都不是数字」断言，
   * 避免 19 位 / 21 位数字被截出 20 位。
   */
  fun numbersIn(raw: String?): List<String> {
    val text = normalizer.normalize(raw.orEmpty())
    if (text.isEmpty()) return emptyList()
    return NUMBER.findAll(text).map { it.value }.distinct().toList()
  }

  private companion object {
    /** 20 位号码：前后都不能紧邻数字，否则会把更长的数字串截成 20 位。 */
    private val NUMBER = Regex("""(?<!\d)\d{20}(?!\d)""")
  }
}
