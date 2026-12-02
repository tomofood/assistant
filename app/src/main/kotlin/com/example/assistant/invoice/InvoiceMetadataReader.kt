package com.example.assistant.invoice

import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource

/**
 * 从 `parsedFrom` 指向的 OFD/XML 读取发票字段。
 *
 * 只读结构化字段，不解析 PDF、不算金额、不做裁决：
 * - 铁路电子客票（12306）：OFD 内 `Doc_0/Attachs/rai_issuer_*.xml` 的 XBRL 字段；
 *   新版只有 PDF 时，同一个 XML 藏在 PDF 的 `/EmbeddedFiles`，经 [readEmbeddedXml] 走同一套解析；
 *   销售方固定 [RAILWAY_SELLER]，项目名为「车票：出发站-到达站」；
 * - 数电票 OFD：`OFD.xml` 的 `CustomData`（号码/日期/金额），销售方与价税合计经
 *   `Tags/CustomTag.xml` 的 `ObjectRef` 回到页面 `TextObject` 取文本；
 * - 独立 XML：数电票 `EInvoice` 或铁路 XBRL。
 *
 * 结构不可读（损坏、非 ZIP、无 OFD.xml）时返回 null；单个字段缺失只留 null，不猜值。
 */
class InvoiceMetadataReader {

  /** [parsedFrom] 是 `invoices/<stableId>/` 下的文件名；null 表示类型 1，直接返回 null。 */
  fun read(invoiceDir: File, parsedFrom: String?): InvoiceMetadata? {
    if (parsedFrom.isNullOrBlank()) return null
    return read(File(invoiceDir, parsedFrom))
  }

  fun read(file: File): InvoiceMetadata? {
    if (!file.isFile) return null
    return runCatching {
      when (file.extension.lowercase()) {
        "ofd" -> readOfd(file)
        "xml" -> readXml(file.readBytes(), file.name)
        else -> null
      }
    }.getOrNull()
  }

  /**
   * 解析 PDF 内嵌的 XML（12306 铁路电子客票的 `rai_issuer_*.xml`）。
   *
   * [displayName] 只用于 sources/日志，建议传 `pdf-embedded:<文件名>`。
   * XML 里一个可识别字段都没有时返回 null，交给 PDF 文本兜底。
   */
  fun readEmbeddedXml(displayName: String, bytes: ByteArray): InvoiceMetadata? =
    runCatching { readXml(bytes, displayName).takeUnless { it.isEmpty } }.getOrNull()

  private fun readOfd(file: File): InvoiceMetadata? =
    ZipFile(file).use { zip ->
      val railEntry =
        zip.entries().asSequence().firstOrNull { entry ->
          entry.name.startsWith("Doc_0/Attachs/rai_issuer_", ignoreCase = true) &&
            entry.name.endsWith(".xml", ignoreCase = true)
        }
      if (railEntry != null) {
        readRailway(zip.readEntry(railEntry.name) ?: return null, railEntry.name)
      } else {
        readStandardOfd(zip)
      }
    }

  /** 铁路电子客票：号码、出行日期、票价、车票项目名；销售方固定 `12306`。 */
  private fun readRailway(bytes: ByteArray, entry: String): InvoiceMetadata {
    val doc = parseXml(bytes)
    val number = doc.textOf("ElectronicInvoiceRailwayETicketNumber")
    val travelRaw = doc.textOf("TravelDate")
    val issueRaw = doc.textOf("DateOfIssue")
    val travelDate = parseDate(travelRaw)
    val displayDate = travelDate ?: parseDate(issueRaw)
    val amountCents = parseCents(doc.textOf("Fare"))
    val departure = doc.textOf("DepartureStation")
    val destination = doc.textOf("DestinationStation")
    // 车票项目名固定为「车票：出发站-到达站」，两站缺一不拼。
    val project =
      if (departure != null && destination != null) {
        "$TRAIN_PROJECT_PREFIX$departure-$destination"
      } else {
        null
      }
    val seller = RAILWAY_SELLER

    val sources = linkedMapOf<String, String>()
    if (number != null) sources[FIELD_INVOICE_NUMBER] = "$entry <rai:ElectronicInvoiceRailwayETicketNumber>"
    if (displayDate != null) {
      sources[FIELD_DISPLAY_DATE] =
        if (travelDate != null) "$entry <rai:TravelDate>" else "$entry <rai:DateOfIssue>"
    }
    if (amountCents != null) sources[FIELD_AMOUNT_CENTS] = "$entry <rai:Fare>"
    sources[FIELD_SELLER] = "固定值 $RAILWAY_SELLER（铁路电子客票）"
    if (project != null) {
      sources[FIELD_PROJECT] = "$entry <rai:DepartureStation> + <rai:DestinationStation>"
    }

    return InvoiceMetadata(
      invoiceNumber = number,
      displayDate = displayDate,
      amountCents = amountCents,
      seller = seller,
      project = project,
      sources = sources,
    )
  }

  private fun readXml(bytes: ByteArray, name: String): InvoiceMetadata {
    val doc = parseXml(bytes)
    val railway =
      doc.findElements("TypeOfVoucher").isNotEmpty() ||
        doc.findElements("ElectronicInvoiceRailwayETicketNumber").isNotEmpty()
    return if (railway) readRailway(bytes, name) else readEInvoice(doc, name)
  }

  /** 数电票 XML：`EInvoice` 结构。 */
  private fun readEInvoice(doc: Document, entry: String): InvoiceMetadata {
    val number = doc.textOf("InvoiceNumber") ?: doc.textOf("EIid")
    val date = parseDate(doc.textOf("IssueTime") ?: doc.textOf("IssueDate"))
    val amount =
      parseCents(doc.textOf("TotalTax-includedAmount"))
        ?: sumCents(doc.textOf("TotalAmWithoutTax"), doc.textOf("TotalTaxAm"))
    val seller = doc.textOf("SellerName")

    val sources = linkedMapOf<String, String>()
    if (number != null) sources[FIELD_INVOICE_NUMBER] = "$entry <InvoiceNumber>"
    if (date != null) sources[FIELD_DISPLAY_DATE] = "$entry <IssueTime>"
    if (amount != null) sources[FIELD_AMOUNT_CENTS] = "$entry <TotalTax-includedAmount>"
    if (seller != null) sources[FIELD_SELLER] = "$entry <SellerName>"

    return InvoiceMetadata(
      invoiceNumber = number,
      displayDate = date,
      amountCents = amount,
      seller = seller,
      project = null,
      sources = sources,
    )
  }

  /** 数电票 OFD：号码/日期在 `OFD.xml`，销售方与价税合计靠 `CustomTag.xml` 的文本引用。 */
  private fun readStandardOfd(zip: ZipFile): InvoiceMetadata? {
    val ofdEntry = zip.entries().asSequence()
      .firstOrNull { it.name == "OFD.xml" }
      ?.name
      ?: return null
    val ofdDoc = parseXml(zip.readEntry(ofdEntry) ?: return null)

    val custom = linkedMapOf<String, String>()
    ofdDoc.findElements("CustomData").forEach { element ->
      val key = element.getAttribute("Name")
      if (key.isNotBlank()) custom[key] = element.textContent.orEmpty().trim()
    }

    val number = custom["发票号码"]?.takeIf { it.isNotEmpty() }
    val date = parseDate(custom["开票日期"])
    val index = OfdContentIndex(zip)

    val tagAmount = index.taxInclusiveAmount()
    val amount = tagAmount?.cents ?: sumCents(custom["合计金额"], custom["合计税额"])
    val seller = index.sellerName()

    val sources = linkedMapOf<String, String>()
    if (number != null) sources[FIELD_INVOICE_NUMBER] = "$ofdEntry <CustomData Name=\"发票号码\">"
    if (date != null) sources[FIELD_DISPLAY_DATE] = "$ofdEntry <CustomData Name=\"开票日期\">"
    if (amount != null) {
      sources[FIELD_AMOUNT_CENTS] =
        if (tagAmount != null) {
          "${index.tagEntry} <TaxInclusiveTotalAmount> → ${tagAmount.entry}"
        } else {
          "$ofdEntry <CustomData 合计金额+合计税额>"
        }
    }
    if (seller != null) {
      sources[FIELD_SELLER] = "${index.tagEntry} <SellerName> → ${seller.entry}"
    }

    return InvoiceMetadata(
      invoiceNumber = number,
      displayDate = date,
      amountCents = amount,
      seller = seller?.text,
      project = null,
      sources = sources,
    )
  }

  /** 惰性索引 OFD 内 `Content.xml` 的 `TextObject` 文本与 `CustomTag.xml` 引用。 */
  private class OfdContentIndex(private val zip: ZipFile) {
    private val texts: Map<String, TextRef> by lazy { loadTexts() }

    private val tagDocument: Document? by lazy {
      val entry = tagFilePath() ?: return@lazy null
      zip.readEntry(entry)?.let { parseXml(it) }
    }

    val tagEntry: String
      get() = tagFilePath().orEmpty()

    fun sellerName(): TextRef? {
      val node = tagDocument?.findElements("SellerName")?.firstOrNull() ?: return null
      val id = node.childElements("ObjectRef").firstOrNull()?.textContent?.trim() ?: return null
      return texts[id]
    }

    fun taxInclusiveAmount(): AmountRef? {
      val node = tagDocument?.findElements("TaxInclusiveTotalAmount")?.firstOrNull() ?: return null
      node.childElements("ObjectRef").forEach { ref ->
        val text = texts[ref.textContent.trim()] ?: return@forEach
        parseCents(text.text)?.let { return AmountRef(it, text.entry) }
      }
      return null
    }

    private fun tagFilePath(): String? =
      zip.entries().asSequence().firstOrNull {
        it.name.endsWith("/Tags/CustomTag.xml")
      }?.name

    private fun loadTexts(): Map<String, TextRef> {
      val result = linkedMapOf<String, TextRef>()
      zip.entries().asSequence()
        .filter { it.name.endsWith("/Content.xml") }
        .forEach { entry ->
          val doc = zip.readEntry(entry.name)?.let { parseXml(it) } ?: return@forEach
          doc.findElements("TextObject").forEach { objectElement ->
            val id = objectElement.getAttribute("ID")
            if (id.isBlank() || result.containsKey(id)) return@forEach
            val text = objectElement.childElements("TextCode")
              .joinToString("") { it.textContent.orEmpty() }
              .trim()
            if (text.isNotEmpty()) result[id] = TextRef(entry.name, text)
          }
        }
      return result
    }
  }

  companion object {
    const val FIELD_INVOICE_NUMBER = "invoiceNumber"
    const val FIELD_DISPLAY_DATE = "displayDate"
    const val FIELD_AMOUNT_CENTS = "amountCents"
    const val FIELD_SELLER = "seller"
    const val FIELD_PROJECT = "project"

    /** 铁路电子客票的销售方固定展示值（XBRL 的 `IssueParty` 恒为 nil）。 */
    const val RAILWAY_SELLER = "12306"

    /** 车票项目名前缀，格式为「车票：出发站-到达站」。 */
    const val TRAIN_PROJECT_PREFIX = "车票："
  }
}

/** 解析结果。字段为 null 表示该字段在 OFD/XML 中不存在或不可信。 */
data class InvoiceMetadata(
  val invoiceNumber: String? = null,
  val displayDate: LocalDate? = null,
  val amountCents: Int? = null,
  val seller: String? = null,
  val project: String? = null,
  /** 字段 → 来源（容器条目 + 标签名），只记非空字段。 */
  val sources: Map<String, String> = emptyMap(),
) {
  val isEmpty: Boolean
    get() = invoiceNumber == null &&
      displayDate == null &&
      amountCents == null &&
      seller == null &&
      project == null

  /** 单行摘要，供日志使用。 */
  fun describe(): String = buildString {
    append("number=").append(invoiceNumber)
    append(" date=").append(displayDate)
    append(" amountCents=").append(amountCents)
    append(" seller=").append(seller)
    append(" project=").append(project)
    if (sources.isNotEmpty()) {
      append(" sources=")
      append(sources.entries.joinToString("; ") { "${it.key}=${it.value}" })
    }
  }
}

private data class TextRef(val entry: String, val text: String)

private data class AmountRef(val cents: Int, val entry: String)

private const val XSI_NS = "http://www.w3.org/2001/XMLSchema-instance"

private val DATE_FORMATS = listOf(
  DateTimeFormatter.ISO_LOCAL_DATE,
  DateTimeFormatter.ofPattern("uuuu年M月d日").withResolverStyle(ResolverStyle.STRICT),
  DateTimeFormatter.ofPattern("uuuu/M/d").withResolverStyle(ResolverStyle.STRICT),
  DateTimeFormatter.ofPattern("uuuu.M.d").withResolverStyle(ResolverStyle.STRICT),
)

private fun ZipFile.readEntry(name: String): ByteArray? {
  val entry = getEntry(name) ?: return null
  return getInputStream(entry).use { it.readBytes() }
}

private fun parseXml(bytes: ByteArray): Document {
  val factory = DocumentBuilderFactory.newInstance().apply {
    isNamespaceAware = true
    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
  }
  val builder = factory.newDocumentBuilder()
  builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
  return builder.parse(ByteArrayInputStream(bytes))
}

/** 按本地名匹配，兼容 `rai:DepartureStation` 与默认命名空间。 */
private fun Document.findElements(tag: String): List<Element> {
  val nodes = getElementsByTagName("*")
  val result = ArrayList<Element>()
  for (index in 0 until nodes.length) {
    val element = nodes.item(index) as? Element ?: continue
    val name = element.localName ?: element.nodeName
    if (name == tag || element.nodeName == tag || element.nodeName.endsWith(":$tag")) {
      result += element
    }
  }
  return result
}

/** 取元素子树内按本地名匹配的后代（含自身子节点）。 */
private fun Element.childElements(tag: String): List<Element> {
  val nodes = getElementsByTagName("*")
  val result = ArrayList<Element>()
  for (index in 0 until nodes.length) {
    val element = nodes.item(index) as? Element ?: continue
    val name = element.localName ?: element.nodeName
    if (name == tag || element.nodeName == tag || element.nodeName.endsWith(":$tag")) {
      result += element
    }
  }
  return result
}

/** 取第一个非空文本；`xsi:nil="true"` 视为缺失。 */
private fun Document.textOf(tag: String): String? =
  findElements(tag).asSequence()
    .filterNot { element ->
      element.getAttributeNS(XSI_NS, "nil") == "true" || element.getAttribute("xsi:nil") == "true"
    }
    .map { it.textContent.orEmpty().trim() }
    .firstOrNull { it.isNotEmpty() }

private fun parseDate(raw: String?): LocalDate? {
  val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  // 只处理日期部分：IssueTime 可能带时间。
  val candidate = if (value.length > 10 && value[4] == '-') value.substring(0, 10) else value
  return DATE_FORMATS.firstNotNullOfOrNull { format ->
    runCatching { LocalDate.parse(candidate, format) }.getOrNull()
  }
}

/** 元 → 分，全程 BigDecimal；超过两位小数视为不可信，返回 null 不四舍五入。 */
private fun parseCents(raw: String?): Int? {
  val cleaned = raw.orEmpty()
    .replace(",", "")
    .replace("¥", "")
    .replace("￥", "")
    .trim()
  if (cleaned.isEmpty()) return null
  val value = cleaned.toBigDecimalOrNull() ?: return null
  if (value.signum() < 0) return null
  return runCatching {
    value.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).intValueExact()
  }.getOrNull()
}

private fun sumCents(first: String?, second: String?): Int? {
  val a = first.toBigDecimalOrNull() ?: return null
  val b = second.toBigDecimalOrNull() ?: return null
  return runCatching {
    (a + b).movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).intValueExact()
  }.getOrNull()
}

private fun String?.toBigDecimalOrNull(): BigDecimal? {
  val value = this?.trim()?.replace(",", "") ?: return null
  if (value.isEmpty()) return null
  return runCatching { BigDecimal(value) }.getOrNull()
}
