package com.example.assistant.invoice

import java.time.LocalDate

/**
 * 第一阶段邮件时间范围。
 *
 * 区间两端都包含；按邮件发送日期（缺失时退回接收日期）比较。
 */
sealed interface InvoiceScanRange {
  data object All : InvoiceScanRange

  data object Last5Days : InvoiceScanRange

  data object Last7Days : InvoiceScanRange

  data class Between(val start: LocalDate, val end: LocalDate) : InvoiceScanRange {
    init {
      require(!start.isAfter(end)) { "起始日期不能晚于结束日期" }
    }
  }

  fun includes(date: LocalDate, today: LocalDate): Boolean =
    when (this) {
      All -> true
      Last5Days -> !date.isBefore(today.minusDays(4)) && !date.isAfter(today)
      Last7Days -> !date.isBefore(today.minusDays(6)) && !date.isAfter(today)
      is Between -> !date.isBefore(start) && !date.isAfter(end)
    }
}
