package com.example.assistant.ui.records

import java.math.BigDecimal
import java.time.LocalDate

/** 日期列为空 → 「未识别」；不填今天。 */
internal fun dateLabel(date: LocalDate?): String = date?.toString() ?: "未识别"

/** 分 → ¥X.XX。 */
internal fun moneyLabel(cents: Long): String = "¥" + BigDecimal.valueOf(cents, 2).toPlainString()

/** 底部合计原文：合计 · 共 N 条 · ¥X。 */
internal fun totalLine(count: Int, feeCents: Long): String =
  "合计 · 共 $count 条 · ${moneyLabel(feeCents)}"
