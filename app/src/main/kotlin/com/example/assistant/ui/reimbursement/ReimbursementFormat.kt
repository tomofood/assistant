package com.example.assistant.ui.reimbursement

import java.math.BigDecimal
import java.time.LocalDate

/** 日期列为空 → 「未识别」；不填今天。 */
internal fun dateLabel(date: LocalDate?): String = date?.toString() ?: "未识别"

/** 金额列为空 → 「未识别」；不按 ¥0 显示。 */
internal fun amountLabel(cents: Int?): String =
  cents?.let { "¥" + BigDecimal.valueOf(it.toLong(), 2).toPlainString() } ?: "未识别"

internal fun moneyLabel(cents: Long): String = "¥" + BigDecimal.valueOf(cents, 2).toPlainString()

/** 底部合计原文：合计 · 共 N 张 · ¥X。 */
internal fun totalLine(count: Int, totalCents: Long): String =
  "合计 · 共 $count 张 · ${moneyLabel(totalCents)}"
