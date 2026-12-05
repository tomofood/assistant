package com.example.assistant.ui.format

import java.math.BigDecimal
import java.time.LocalDate

/** 空值统一文案：日期/金额未识别时不填今天、不显示 ¥0。 */
internal const val UNKNOWN = "未识别"

internal fun dateLabel(date: LocalDate?): String = date?.toString() ?: UNKNOWN

internal fun moneyLabel(cents: Long): String = "¥" + BigDecimal.valueOf(cents, 2).toPlainString()

internal fun amountLabel(cents: Int?): String = cents?.let { moneyLabel(it.toLong()) } ?: UNKNOWN

internal fun totalLine(count: Int, cents: Long, unit: String): String =
  "合计 · 共 $count $unit · ${moneyLabel(cents)}"
