package com.example.assistant.invoice

import android.util.Log
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** 打包前必须非空的字段。文件名不在此列（只读，天然存在）。 */
enum class InvoiceField(val label: String) {
  INVOICE_NUMBER("发票号码"),
  DISPLAY_DATE("日期"),
  PROJECT("项目"),
  AMOUNT("金额"),
  SELLER("销售方"),
}

/** 编辑框里的一份草稿。字段为 null 表示用户清空了它。 */
data class InvoiceEditDraft(
  val invoiceNumber: String? = null,
  val displayDate: LocalDate? = null,
  val project: String? = null,
  val amountCents: Int? = null,
  val seller: String? = null,
) {
  fun missing(): List<InvoiceField> =
    buildList {
      if (invoiceNumber.isNullOrBlank()) add(InvoiceField.INVOICE_NUMBER)
      if (displayDate == null) add(InvoiceField.DISPLAY_DATE)
      if (project.isNullOrBlank()) add(InvoiceField.PROJECT)
      if (amountCents == null) add(InvoiceField.AMOUNT)
      if (seller.isNullOrBlank()) add(InvoiceField.SELLER)
    }
}

/** 一张发票里为空（或空白）的字段。 */
fun InvoicePreview.missingFields(): List<InvoiceField> =
  buildList {
    if (invoiceNumber.isNullOrBlank()) add(InvoiceField.INVOICE_NUMBER)
    if (displayDate == null) add(InvoiceField.DISPLAY_DATE)
    if (project.isNullOrBlank()) add(InvoiceField.PROJECT)
    if (amountCents == null) add(InvoiceField.AMOUNT)
    if (seller.isNullOrBlank()) add(InvoiceField.SELLER)
  }

/** 保存结果：要么落盘、要么字段不全、要么这张票已经被放弃。 */
sealed interface InvoiceSaveOutcome {
  data class Applied(
    val invoice: InvoicePreview,
    /** 相对保存前真正变了的字段，按字段顺序。 */
    val changed: List<InvoiceField>,
  ) : InvoiceSaveOutcome

  /** 字段不全，**不修改任何字段**，编辑框不能退出。 */
  data class Incomplete(val missing: List<InvoiceField>) : InvoiceSaveOutcome

  data class Unknown(val stableId: String) : InvoiceSaveOutcome
}

/**
 * 打包前的逐张强制编辑。
 *
 * 规则（README §4.5.4）：
 * - 五字段（号码/日期/项目/金额/销售方）任一为 null 或空白，这张票就进待编辑队列；
 * - [save] 要求五字段全部非空，否则返回 [InvoiceSaveOutcome.Incomplete] 且**不改任何值**，
 *   UI 用 [MISSING_FIELDS_MESSAGE] 提示并留住编辑框；
 * - [abandon] 的票不再进入打包列表，也不进最终 ZIP；
 * - 编辑只改内存里的 [InvoicePreview]，**不写回 PDF / OFD / XML**；
 *   金额被改动时 `amountSource` 记为 [AmountSource.MANUAL] 并打「用户手动修改」日志。
 *
 * 队列顺序与扫描结果一致，一次只弹一张。
 */
class InvoiceEditSession(initial: List<InvoicePreview>) {
  private val kept = initial.toMutableList()
  private val dropped = mutableListOf<InvoicePreview>()

  /** 当前保留的发票（含尚未编辑的），顺序同扫描结果。 */
  val retained: List<InvoicePreview>
    get() = kept.toList()

  /** 被放弃的发票，顺序为放弃顺序。 */
  val abandoned: List<InvoicePreview>
    get() = dropped.toList()

  /** 待编辑队列：五字段不全的发票。 */
  fun pending(): List<InvoicePreview> = kept.filter { it.missingFields().isNotEmpty() }

  fun pendingCount(): Int = pending().size

  /** 队首那张；null 表示可以进入打包前列表了。 */
  fun nextPending(): InvoicePreview? = kept.firstOrNull { it.missingFields().isNotEmpty() }

  fun save(stableId: String, draft: InvoiceEditDraft): InvoiceSaveOutcome {
    val index = kept.indexOfFirst { it.stableId == stableId }
    if (index < 0) return InvoiceSaveOutcome.Unknown(stableId)

    val missing = draft.missing()
    if (missing.isNotEmpty()) return InvoiceSaveOutcome.Incomplete(missing)

    val before = kept[index]
    val amountChanged = before.amountCents != draft.amountCents
    val updated =
      before.copy(
        invoiceNumber = draft.invoiceNumber?.trim()?.takeIf { it.isNotEmpty() },
        displayDate = draft.displayDate,
        project = draft.project?.trim()?.takeIf { it.isNotEmpty() },
        amountCents = draft.amountCents,
        seller = draft.seller?.trim()?.takeIf { it.isNotEmpty() },
        amountSource = if (amountChanged) AmountSource.MANUAL else before.amountSource,
      )
    kept[index] = updated

    val changed =
      buildList {
        if (before.invoiceNumber != updated.invoiceNumber) add(InvoiceField.INVOICE_NUMBER)
        if (before.displayDate != updated.displayDate) add(InvoiceField.DISPLAY_DATE)
        if (before.project != updated.project) add(InvoiceField.PROJECT)
        if (amountChanged) add(InvoiceField.AMOUNT)
        if (before.seller != updated.seller) add(InvoiceField.SELLER)
      }

    if (amountChanged) {
      Log.i(
        TAG,
        "用户手动修改 stableId=$stableId file=${before.fileName} " +
          "amount ${before.amountCents} → ${updated.amountCents} amountSource=MANUAL",
      )
    }
    Log.i(
      TAG,
      "save stableId=$stableId file=${before.fileName} changed=${changed.map { it.label }} " +
        "number=${updated.invoiceNumber} date=${updated.displayDate} " +
        "project=${updated.project} amount=${updated.amountCents} seller=${updated.seller}",
    )
    return InvoiceSaveOutcome.Applied(updated, changed)
  }

  fun abandon(stableId: String): Boolean {
    val index = kept.indexOfFirst { it.stableId == stableId }
    if (index < 0) return false
    val removed = kept.removeAt(index)
    dropped += removed
    Log.i(TAG, "abandon stableId=$stableId file=${removed.fileName} 不进入打包列表")
    return true
  }

  companion object {
    const val TAG = "InvoiceEditSession"

    /** 保存时仍有 null 的提示语（UI 原样展示）。 */
    const val MISSING_FIELDS_MESSAGE = "还有字段为 null，请填写完整或选择放弃"
  }
}

/** 金额输入框的解析结果。 */
sealed interface AmountParse {
  /** 输入为空（含纯空格）→ 金额为 null。 */
  data object Blank : AmountParse

  data class Cents(val value: Int) : AmountParse

  /** 格式不合法（负数、超过两位小数、非数字）。 */
  data object Invalid : AmountParse
}

/**
 * 金额输入：接受 `500` / `500.5` / `500.50` / `¥500.50` / `1,234.56`，转成整数分。
 *
 * 拒绝负数、超过两位小数（不四舍五入，宁可让用户重输）、超过 `Int.MAX_VALUE` 的值。
 * 留空按 null 处理，见 [AmountParse.Blank]。
 */
object AmountInput {
  private val PLAIN = Regex("""\d{1,9}(\.\d{1,2})?""")

  fun parse(raw: String): AmountParse {
    val cleaned =
      raw.trim()
        .removeSuffix("元")
        .replace("¥", "")
        .replace("￥", "")
        .replace(",", "")
        .replace(" ", "")
    if (cleaned.isEmpty()) return AmountParse.Blank
    if (!PLAIN.matches(cleaned)) return AmountParse.Invalid
    return runCatching {
        val cents =
          BigDecimal(cleaned).movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).intValueExact()
        AmountParse.Cents(cents)
      }
      .getOrElse { AmountParse.Invalid }
  }

  /** 分 → 输入框回显文本（两位小数），null → 空串。 */
  fun format(cents: Int?): String =
    cents?.let { BigDecimal.valueOf(it.toLong(), 2).toPlainString() }.orEmpty()
}
