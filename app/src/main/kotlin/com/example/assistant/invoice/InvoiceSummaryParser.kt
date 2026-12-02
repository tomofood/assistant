package com.example.assistant.invoice

import java.math.BigDecimal
import java.time.LocalDate

/** 金额来源，用于日志与人工核对。 */
enum class AmountSource {
  /** 大写金额（README §4.5.3：大写为主）。单大写与票面数字冲突时仍是 UPPER，另写 warning。 */
  UPPER,

  /**
   * 某个**字体自己**解出的大写金额，且该字体自己的数字印证了它（README §4.5.3 的 ①）。
   *
   * 只有当合并文本的首个大写与它不一致时才会走到这里：合并文本把多套 CMap 的解码混在一起，
   * 首个大写可能是跨字体解码的噪声。这条证据强于「合并文本里取第一个」。
   */
  CMAP_UPPER,

  /** PDF 内的数字（用于印证，或「全文只有一个不同数字」时单独采信）。 */
  DIGITS,

  /**
   * 多个大写互相矛盾、无法用数字唯一定位时退回的第一个，属候选值，需人工确认。
   *
   * **只用于「兜底取第一个」**：单大写与数字冲突不降级为 FALLBACK（按大写取），
   * 无大写时不产生 FALLBACK（唯一数字走 DIGITS，多个数字返回 null）。
   */
  FALLBACK,

  /**
   * 用户在打包前手动改过金额。
   *
   * 只由 `InvoiceEditSession` 产生：编辑后的值只影响本次打包与后续报销导入，
   * 不写回 PDF / OFD / XML。日志必须标注「用户手动修改」。
   */
  MANUAL,
}

/** 销售方来源；本轮只新增 PDF 提取。 */
enum class SellerSource {
  /** 从 PDF 文本的销售方栏提取（只用于类型 1；取不到为 null，不猜）。 */
  PDF,

  /** 从 PDF 内嵌 XML 读取（12306 铁路 XBRL）；结构字段优先于票面文本。 */
  PDF_EMBEDDED,
}

/**
 * 一个字体（一个 `/ToUnicode` CMap 分组）里读到的金额候选。
 *
 * @property fontName PDF 字体名（子集字体带 `ABCDEE+` 前缀），只用于日志。
 * @property uppers 该字体文本里的大写金额（分，去重保序）。
 * @property figures 该字体文本里的数字金额（分，`\d+\.\d{2}` 与带 `¥` 的数字并集）。
 */
data class CmapReading(
  val fontName: String,
  val uppers: List<Int>,
  val figures: List<Int>,
)

/**
 * PDF 文本解析结果。
 *
 * 只承载「文本 → 结构化字段」，不参与 OFD/XML 优先级的裁决：
 * 有 `parsedFrom` 的发票金额仍以 [InvoiceMetadataReader] 为准，本类只服务没有 OFD/XML 的类型 1。
 */
data class InvoiceSummary(
  /** 金额（分）。未识别为 null，不写 0。 */
  val amountCents: Int? = null,
  val amountSource: AmountSource? = null,
  /** 全部识别出的候选金额（分），供诊断与人工核对。 */
  val amountCandidates: List<Int> = emptyList(),
  /** 开票日期或出行日期。不存在的日期（如 2026-02-30）必须拒绝，不能顺延。 */
  val displayDate: LocalDate? = null,
  val warnings: List<String> = emptyList(),
  /** 逐字体的读数，供日志核对「哪个字体给出了 542」。 */
  val cmapReadings: List<CmapReading> = emptyList(),
  /** 销售方名称；PDF 提取不到为 null，不猜。 */
  val seller: String? = null,
  val sellerSource: SellerSource? = null,
)

/**
 * PDF 文本字段解析。
 *
 * 三块都已实现：
 * - **归一化 + 值形态匹配**：只回答「文本里有哪些值」，不做取舍；
 * - **金额裁决**（[parse]）：CMap 读数 → 大写 → 数字三层，外加开票日期；
 * - **逐字体读数**（[cmapReadings]）：按字体分组重解一遍，供 ① 自证。
 *
 * 匹配方法都接受**原始文本**，内部先过 [normalize]；[normalize] 幂等，重复调用无副作用。
 *
 * 金额一律用 Int（分）。超出 `Int.MAX_VALUE` 的金额返回 null，不截断。
 */
class InvoiceSummaryParser {

  /**
   * 文本归一化，按 README §4.5.3：
   * - 控制字符 → 空格（NUL **换空格不删除**，删了会把 `145 28` 粘成假数 `14528`）；
   * - 全角 ASCII（`０-９`、`（）`、`．` 等，U+FF01–U+FF5E）→ 半角；
   * - 全角空格 U+3000 → 半角空格；`￥`（U+FFE5）→ `¥`；
   * - `\r\n` / `\r` → `\n`，制表符 → 空格；连续空格不压缩（保留列位，避免把数字连起来）。
   *
   * 幂等：已归一化的文本再跑一遍结果不变。
   */
  fun normalize(raw: String): String {
    val sb = StringBuilder(raw.length)
    var index = 0
    while (index < raw.length) {
      val c = raw[index]
      when {
        c == '\r' -> {
          if (index + 1 < raw.length && raw[index + 1] == '\n') index++
          sb.append('\n')
        }
        c == '\n' -> sb.append('\n')
        c == '\u0000' -> sb.append(' ')
        c == '\u3000' -> sb.append(' ')
        c == '\uFFE5' || c == '\uFFE6' -> sb.append(CURRENCY)
        c == '\t' -> sb.append(' ')
        c.code < 0x20 || c.code == 0x7F -> sb.append(' ')
        c in '\uFF01'..'\uFF5E' -> sb.append((c.code - 0xFEE0).toChar())
        else -> sb.append(c)
      }
      index++
    }
    return sb.toString()
  }

  /**
   * 大写金额串 → 分。识别 `壹佰肆拾伍圆贰角捌分` / `肆拾捌圆整` 这类写法。
   *
   * 只做形态转换，不做取舍：返回全部命中值（按出现顺序去重）。认不出的串整条丢弃，不返回 0，不猜。
   */
  fun upperAmounts(text: String): List<Int> =
    UPPER_TOKEN.findAll(normalize(text)).mapNotNull { upperToCents(it.value) }.distinct().toList()

  /**
   * 全文 `\d+\.\d{2}` 数字 → 分（按出现顺序去重）。
   *
   * 故意不加边界断言：`5.5242.47787610619471` 会被切成 `5.52` 与 **`42.47` 伪数**，
   * `6.6751.327…` 会切出 `51.32` 伪数。伪数是票面真实形态，必须暴露给阶段二让大写排除；
   * 在这里「修正」会让回归样本失效。
   */
  fun digitAmounts(text: String): List<Int> =
    DIGIT_TOKEN.findAll(normalize(text)).mapNotNull { centsOf(it.value) }.distinct().toList()

  /**
   * 带 `¥` 的金额 → 分，**前置与后置都支持**：
   * - 餐饮/数电票：`¥48.00`、`¥ 48.00`、`¥ 1 4 5 . 2 8`（被字形分隔）；
   * - 滴滴票：`23.90¥`（README 只写「¥ 后拼回」，实测这类票 ¥ 在右侧）。
   *
   * 只取与 `¥` 相邻的数字，避免把税额、长串小数当价税合计。
   */
  fun currencyAmounts(text: String): List<Int> {
    val normalized = normalize(text)
    val result = LinkedHashSet<Int>()
    CURRENCY_FRONT.findAll(normalized).forEach { match ->
      centsOf(match.groupValues[1])?.let(result::add)
    }
    CURRENCY_BACK.findAll(normalized).forEach { match ->
      centsOf(match.groupValues[1])?.let(result::add)
    }
    return result.toList()
  }

  /**
   * `*分类*品名` 形式的明细名，按行序拼接跨行片段（按出现顺序去重）。
   *
   * 实测票面里明细名会被拆成两行：`*生产生活服务*配送服务` + `费`、
   * `*方便食品*红烧肉虾仁套` + `餐(南昌西热链)`。同一行后面跟着的数量/单价/金额会被切掉。
   */
  fun itemNames(text: String): List<String> {
    val lines = normalize(text).split('\n')
    val result = LinkedHashSet<String>()
    var index = 0
    while (index < lines.size) {
      val line = lines[index].trim()
      // 密码区密文也常带星号（如「*/69889><//+*32>+9<7757」），
      // 分类段必须含汉字才认，避免把密文当明细名。
      val head = ITEM_TOKEN.find(line)?.takeIf { hasChineseCategory(it.value) }
      if (head == null) {
        index++
        continue
      }
      val sb = StringBuilder(head.value)
      var next = index + 1
      // 分栏版式常在明细名中间插一个空行（pdftotext 与部分 PDFBox 输出都会），
      // 允许跨**一个**空行续行；连续两个空行仍视为栏位结束，避免把下一块内容粘上来。
      var blanks = 0
      while (next < lines.size) {
        val tail = lines[next].trim()
        if (tail.isEmpty()) {
          if (++blanks > 1) break
          next++
          continue
        }
        if (!isItemContinuation(tail)) break
        sb.append(tail)
        blanks = 0
        next++
      }
      result.add(sb.toString())
      index = next
    }
    return result.toList()
  }

  /**
   * `project` 的三层兜底：
   * 1. PDF 明细栏能取到 `*分类*品名` → 直接用；
   * 2. 数电票（有 OFD/XML 且非铁路票）取不到 → 固定 `*生产生活服务*餐饮费`；
   * 3. 非数电票但销售方/文件名命中 [CateringKeywords]（餐饮票）→ 同样用固定兜底。
   *
   * 第 3 层是 2026-11-27 新增：类型 1 的餐饮票没有 OFD/XML，原规则下项目恒为 null，
   * 列表只能显示「未识别」。判定只看销售方与文件名，不看金额/日期，避免乱猜。
   *
   * 同名不视为重复：报销模块可手动改备注区分。铁路票等非餐饮票不套兜底，返回 null。
   *
   * @param pdfText PDF 全文；null 表示没有 PDF 文本（未提取或提取失败）。
   * @param digitalInvoice 是否数电票（有 OFD/XML 且非铁路票）。
   * @param seller 销售方；类型 1 用 PDF 解析结果，数电票用 OFD/XML 结果。
   * @param fileName 分享原件文件名（含扩展名）。
   */
  fun resolveProject(
    pdfText: String?,
    digitalInvoice: Boolean,
    seller: String? = null,
    fileName: String? = null,
  ): String? {
    val item = pdfText?.let { itemNames(it).firstOrNull() }
    if (item != null) return item
    if (digitalInvoice) return FALLBACK_PROJECT
    return if (CateringKeywords.matches(seller, fileName)) FALLBACK_PROJECT else null
  }

  /**
   * 阶段二入口：金额裁决 + 开票日期。
   *
   * 判据（README §4.5.3，第六/七轮定稿）：「一个大写金额 + 该金额能在数字里找到」即为可信。
   *
   * 0. **CMap 读数（本轮新增，即 ①）**：按字体分组（[variants]）各解一份文本，
   *    若**恰好一个字体**里的大写能被**该字体自己的数字**印证，且该值与合并文本的首个大写
   *    不同 → 取它，标 [AmountSource.CMAP_UPPER]。
   *
   *    为什么印证必须用「同一字体自己的数字」而不是全文字符串拼出来的数字：合并文本里
   *    既有两个大写，也有两种字体各自的数字，542.00 与 582.00 都能对上一个数字，谁都不比谁
   *    更有理；只有「这个字体自己既写出 582.00、也写出伍佰捌拾贰圆整」才是自证。
   *    同一字体自己的数字必然出现在全文数字里，所以「与全文数字对得上」自动成立。
   *    两个字体各自自证时不动手（这是「一张 PDF 装了多张发票」的样子），继续走下面的 ②，
   *    但会补一条「可能违反一张 PDF 对应一张发票的前提」的 warning，让异常可见。
   * 1. **恰好一个大写** → 取大写，标 [AmountSource.UPPER]。
   *    该值能在数字里找到即印证通过；找不到（票面数字冲突或数字层读不出）仍取大写，
   *    只补一条 `大写 X 与票面数字不一致，按大写取` 的 warning，**不降 FALLBACK**。
   * 2. **≥2 个不同大写** → 只有恰好一个能被数字印证时取它（UPPER）；否则无法定位，
   *    退回第一个并标 [AmountSource.FALLBACK]，写 `⚠ 文档中存在 N 个不同的大写金额`。
   *    这是 FALLBACK 唯一的用途。
   * 3. **无大写** → 全部数字只有一个不同值时单独采信（[AmountSource.DIGITS]）；
   *    有多个不同值时返回 null 并记 warning，**不取出现次数最多的数字**，不猜。
   *
   * 数字池 = 全文 `\d+\.\d{2}` ∪ 带 `¥` 的数字。后者覆盖 `¥145 28`（字形间 NUL 被换成
   * 空格后拼不回小数）这类票面，既用于印证大写，也用于无大写时的唯一性判定。
   *
   * 日期：**PDF 分支只取开票日期**（`yyyy年M月d日` / `yyyy-MM-dd`）。
   * 「出行日期优先」的规则在 OFD/XML 分支（[InvoiceMetadataReader]）已实现，PDF 分支不重复实现：
   * 铁路票的出行日期只在 XBRL 里有结构化字段，PDF 面上只有开票日期，按票面顺序取会误判。
   *
   * 日期不存在的（如 2026-02-30）必须拒绝，不能让 `java.time` 顺延成 03-02。
   *
   * @param variants 按字体分组的文本（`PdfText.variants`）。不传或只有一组时退化为纯文本裁决。
   */
  fun parse(text: String, variants: List<PdfTextVariant> = emptyList()): InvoiceSummary {
    val normalized = normalize(text)
    val uppers = upperAmounts(normalized)
    val digits = digitAmounts(normalized)
    val currency = currencyAmounts(normalized)
    val numeric = LinkedHashSet<Int>().apply { addAll(digits); addAll(currency) }.toList()
    val readings = cmapReadings(variants)

    val warnings = mutableListOf<String>()
    var amountCents: Int? = null
    var amountSource: AmountSource? = null
    var candidates: List<Int> = uppers

    // ① CMap 读数：恰好一个字体「大写 + 自己的数字」自证。
    val corroborated =
      readings
        .mapNotNull { reading ->
          reading.uppers.firstOrNull { it in reading.figures }?.let { reading.fontName to it }
        }
        .distinctBy { it.second }

    // 两个字体各自自证 = 一份 PDF 里出现了两套完整证据。多半是「一张 PDF 装了多张发票」，
    // 前提被违反。不改判（谁都不比谁更有理），只让异常可见。
    if (corroborated.size > 1) {
      val detail = corroborated.joinToString("、") { "${it.first} ${yuanOf(it.second)}" }
      warnings +=
        "检测到 ${corroborated.size} 个字体各自自证不同金额（$detail），" +
          "可能违反一张 PDF 对应一张发票的前提，请人工确认"
    }

    when {
      corroborated.size == 1 && (uppers.isEmpty() || uppers[0] != corroborated[0].second) -> {
        val (fontName, value) = corroborated[0]
        amountCents = value
        amountSource = AmountSource.CMAP_UPPER
        candidates = uppers.ifEmpty { readings.flatMap { it.uppers }.distinct() }
        warnings +=
          "合并文本首个大写 ${uppers.firstOrNull()?.let(::yuanOf) ?: "无"} 与字体「$fontName」的读数 " +
            "${yuanOf(value)} 不一致，按被自身数字印证的字体读数取"
      }

      uppers.size == 1 -> {
        val upper = uppers[0]
        amountCents = upper
        amountSource = AmountSource.UPPER
        // 票面一个数字都没读出来时不算「冲突」，无从比较。
        if (numeric.isNotEmpty() && upper !in numeric) {
          warnings += "大写 ${yuanOf(upper)} 与票面数字不一致，按大写取"
        }
      }

      uppers.size > 1 -> {
        val matched = uppers.filter { it in numeric }
        if (matched.size == 1) {
          amountCents = matched[0]
          amountSource = AmountSource.UPPER
        } else {
          warnings += "⚠ 文档中存在 ${uppers.size} 个不同的大写金额"
          amountCents = uppers[0]
          amountSource = AmountSource.FALLBACK
        }
      }

      else -> {
        candidates = numeric.distinct()
        when (candidates.size) {
          1 -> {
            amountCents = candidates[0]
            amountSource = AmountSource.DIGITS
          }
          in 2..Int.MAX_VALUE -> {
            val values = candidates.joinToString("、", transform = ::yuanOf)
            warnings += "无大写金额，票面有 ${candidates.size} 个不同数字（$values），金额留空待人工确认"
          }
        }
      }
    }

    val displayDate = findInvoiceDate(normalized, warnings)
    val seller = extractSeller(normalized)
    return InvoiceSummary(
      amountCents = amountCents,
      amountSource = amountSource,
      amountCandidates = candidates,
      displayDate = displayDate,
      warnings = warnings,
      cmapReadings = readings,
      seller = seller,
      sellerSource = if (seller != null) SellerSource.PDF else null,
    )
  }

  /**
   * 逐字体读数：大字与数字都从**该字体自己的文本**里取，不跨字体合并。
   *
   * 合并文本（[parse] 的 `text`）用于常规裁决，这里只服务 ①：分组让「大写」与「数字」来自
   * 同一次解码，才能互证。
   */
  fun cmapReadings(variants: List<PdfTextVariant>): List<CmapReading> =
    variants
      .filter { it.text.isNotBlank() }
      .map { variant ->
        val text = normalize(variant.text)
        CmapReading(
          fontName = variant.fontName,
          uppers = upperAmounts(text),
          figures = (digitAmounts(text) + currencyAmounts(text)).distinct(),
        )
      }

  // ---------------------------------------------------------------- 内部实现

  /**
   * 取开票日期。两种写法都试，返回第一个能解析出的合法日期；
   * 不存在的日期记 warning 后继续试下一个候选，全部失败返回 null。
   */
  private fun findInvoiceDate(text: String, warnings: MutableList<String>): LocalDate? {
    for (pattern in DATE_PATTERNS) {
      pattern.findAll(text).forEach { match ->
        val (year, month, day) = match.destructured
        val date =
          runCatching {
              LocalDate.of(year.toInt(), month.toInt(), day.toInt())
            }
            .getOrNull()
        if (date != null) return date
        warnings += "开票日期 ${year}-${month}-${day} 不存在，已忽略"
      }
    }
    return null
  }

  /** 分 → 元文本（两位小数，不带 `¥`），只用于日志与 warning。 */
  private fun yuanOf(cents: Int): String =
    BigDecimal.valueOf(cents.toLong(), 2).toPlainString()

  /** 明细名的分类段（两个星号之间）至少含一个汉字；密码区密文不含汉字。 */
  private fun hasChineseCategory(item: String): Boolean {
    val first = item.indexOf('*')
    val second = item.indexOf('*', startIndex = first + 1)
    if (first < 0 || second <= first) return false
    return item.substring(first + 1, second).any { it.code in 0x4E00..0x9FFF }
  }

  private fun isItemContinuation(line: String): Boolean {
    if (line.isEmpty() || line.length > 12) return false
    if (line.any { it.isDigit() || it == '*' || it == ' ' || it == '\t' }) return false
    if (ITEM_STOP_ANY.any { line.contains(it) }) return false
    return line.all { it.isLetter() || it == '(' || it == ')' || it == '-' }
  }

  /** `12.34` 或 `1 2 . 3 4` 拼回后的值 → 分；格式不符返回 null。 */
  private fun centsOf(raw: String): Int? {
    val value = raw.replace(" ", "").trim()
    if (!DECIMAL_PLAIN.matches(value)) return null
    val dot = value.indexOf('.')
    val yuan = value.substring(0, dot).toLongOrNull() ?: return null
    val fraction = value.substring(dot + 1).padEnd(2, '0')
    val cents = yuan * 100 + (fraction.toIntOrNull() ?: return null)
    return if (cents in 0..Int.MAX_VALUE) cents.toInt() else null
  }

  /** 大写金额串 → 分。整数部分走 [parseUpperInteger]，角/分单独累计。 */
  private fun upperToCents(raw: String): Int? {
    val yuanAt = raw.indexOfFirst { it == '圆' || it == '元' }
    val integerPart = if (yuanAt >= 0) raw.substring(0, yuanAt) else raw
    val fractionPart = if (yuanAt >= 0) raw.substring(yuanAt + 1) else ""
    val yuan = parseUpperInteger(integerPart) ?: return null

    var cents = 0
    var pending: Int? = null
    for (c in fractionPart) {
      when {
        c == '角' -> {
          cents += (pending ?: 1) * 10
          pending = null
        }
        c == '分' -> {
          cents += pending ?: 1
          pending = null
        }
        c == '整' -> Unit
        c in UPPER_DIGITS -> pending = UPPER_DIGITS.getValue(c)
        else -> return null
      }
    }
    // 末尾孤立的数字（如「伍圆零」）不猜单位，直接忽略。
    val total = yuan * 100 + cents
    return if (total in 0..Int.MAX_VALUE) total.toInt() else null
  }

  private fun parseUpperInteger(raw: String): Long? {
    if (raw.isEmpty()) return 0L
    var total = 0L
    var section = 0L
    var number = 0L
    for (c in raw) {
      when {
        c in UPPER_DIGITS -> number = UPPER_DIGITS.getValue(c).toLong()
        c == '拾' -> {
          section += (if (number == 0L) 1 else number) * 10
          number = 0
        }
        c == '佰' -> {
          section += (if (number == 0L) 1 else number) * 100
          number = 0
        }
        c == '仟' -> {
          section += (if (number == 0L) 1 else number) * 1000
          number = 0
        }
        c == '万' -> {
          total += (section + number) * 10_000
          section = 0
          number = 0
        }
        c == '亿' -> {
          total = (total + section + number) * 100_000_000
          section = 0
          number = 0
        }
        else -> return null
      }
    }
    val value = total + section + number
    return if (value in 0..MAX_YUAN) value else null
  }

  /**
   * 从 PDF 文本提取销售方名称（只服务类型 1）。
   *
   * 票面结构：购买方与销售方各有一个名称和一串 18 位统一社会信用代码；提取顺序是
   * 内容流顺序，名称与代码集中在模板标签之后。做法：
   * 1. 全文必须恰好出现 **两个不同的 18 位统一社会信用代码**，否则无法区分买卖双方 → null；
   * 2. 取第二个代码前一段窗口内的「公司/厂/店/中心…」名称，按出现顺序去重；
   * 3. 至少要有两个名称，第二个即销售方；只有一个或与第一个相同 → null。
   *
   * 取不到就返回 null，不猜。行程报销单这类没有代码的 PDF 自然为 null。
   */
  fun extractSeller(text: String): String? {
    val normalized = normalize(text)
    val taxIds = TAX_ID_TOKEN.findAll(normalized).map { it.value }.distinct().toList()
    if (taxIds.size != 2) return null

    val first = normalized.indexOf(taxIds[0])
    val second = normalized.indexOf(taxIds[1], startIndex = first + taxIds[0].length)
    if (first < 0 || second < 0) return null

    val window =
      normalized.substring(
        maxOf(0, first - SELLER_WINDOW_BEFORE),
        minOf(normalized.length, second + SELLER_WINDOW_AFTER),
      )
    val names =
      window
        .split(Regex("[\\s\\n]+"))
        .map { token ->
          token
            .trim()
            .trim('：', ':', '，', ',', '。', '；', ';')
            // 滴滴票是「名称：江西滴滴…」同一个 token；先剥标签再判公司名。
            .substringAfterLast('：')
            .substringAfterLast(':')
            .trim()
        }
        .filter { it.isNotEmpty() && it != taxIds[0] && it != taxIds[1] }
        .filter(::isSellerName)
        .distinct()
    if (names.size < 2) return null
    val buyer = names.first()
    val seller = names.last()
    return seller.takeIf { it != buyer }
  }

  /** 公司名形态：带常见后缀，且不含数字/标签词。宁缺毋滥。 */
  private fun isSellerName(token: String): Boolean {
    if (token.length !in 4..50) return false
    if (token.any { it.isDigit() }) return false
    if (SELLER_STOP_WORDS.any { token.contains(it) }) return false
    return SELLER_SUFFIXES.any { token.contains(it) }
  }

  companion object {
    /** 数电票「项目名称」兜底值：OFD/XML 与 PDF 都取不到明细时使用。 */
    const val FALLBACK_PROJECT = "*生产生活服务*餐饮费"

    /** 日元/人民币符号，归一化后的唯一写法。 */
    const val CURRENCY = '¥'

    private const val MAX_YUAN = Long.MAX_VALUE / 100

    private val UPPER_DIGITS: Map<Char, Int> =
      mapOf(
        '零' to 0,
        '壹' to 1,
        '贰' to 2,
        '叁' to 3,
        '肆' to 4,
        '伍' to 5,
        '陆' to 6,
        '柒' to 7,
        '捌' to 8,
        '玖' to 9,
      )

    private val UPPER_TOKEN = Regex("[零壹贰叁肆伍陆柒捌玖拾佰仟万亿圆元角分整]{2,}")

    private val DIGIT_TOKEN = Regex("""\d+\.\d{2}""")

    /**
     * 开票日期写法。PDF 分支只认这两种（OFD/XML 分支另有 `uuuu/M/d` 等格式）。
     * 用 `LocalDate.of` 校验，不存在的日期直接抛异常，不做顺延。
     */
    private val DATE_PATTERNS =
      listOf(
        Regex("""(\d{4})年(\d{1,2})月(\d{1,2})日"""),
        Regex("""(\d{4})-(\d{1,2})-(\d{1,2})"""),
        // 旧版电子发票常把开票日期排版成「2026  12  01」；只允许单行空格，避免跨行拼数。
        Regex("""(?<!\d)((?:19|20)\d{2})[ \t]+(\d{1,2})[ \t]+(\d{1,2})(?!\d)"""),
      )

    private val DECIMAL_PLAIN = Regex("""\d+\.\d{1,2}""")

    private val ITEM_TOKEN = Regex("""\*[^*\s]{2,16}\*[^*\s]{0,60}""")

    private val CURRENCY_FRONT = Regex("""¥[ \t]*(\d[\d .]{0,20})""")

    private val CURRENCY_BACK = Regex("""(\d[\d .]{0,20}?)[ \t]*¥""")

    /** 统一社会信用代码：18 位数字/大写字母，前后不能再接同字符，避免从 19/20/24 位长串里截。 */
    private val TAX_ID_TOKEN = Regex("(?<![0-9A-Z])[0-9A-Z]{18}(?![0-9A-Z])")

    /** 销售方名称通常紧挨着第二个代码；窗口只覆盖值区，避免扫到税务局/银行。 */
    private const val SELLER_WINDOW_BEFORE = 200
    private const val SELLER_WINDOW_AFTER = 80

    private val SELLER_SUFFIXES =
      listOf("公司", "厂", "店", "中心", "集团", "商行", "门市部", "合作社", "事务所", "酒店", "餐厅", "馆", "服务部", "经营部")

    private val SELLER_STOP_WORDS =
      listOf("税务局", "监制", "开票人", "购买方", "销售方", "名称", "统一社会信用", "银行", "支行", "分行")

    /** 跨行片段里出现这些词说明已经到下一栏，不是明细名续行。 */
    private val ITEM_STOP_ANY =
      listOf(
        "合计",
        "价税",
        "税率",
        "征收率",
        "备注",
        "开票",
        "名称",
        "单位",
        "数量",
        "单价",
        "金额",
        "税额",
        "发票",
      )
  }
}
