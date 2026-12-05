package com.example.assistant.ui.invoice

import com.example.assistant.invoice.BundlePlan
import com.example.assistant.invoice.InvoicePreview

/**
 * 列表勾选口径：空集合表示“全部”。
 *
 * 统计与打包共用同一份选择逻辑，避免 UI 显示的行与实际打包的行不一致；
 * 金额沿用 [BundlePlan]，任一金额为 null 时不做部分和。
 */
internal object InvoiceSelection {
  fun rows(all: List<InvoicePreview>, selectedIds: Set<String>): List<InvoicePreview> =
    if (selectedIds.isEmpty()) all else all.filter { it.stableId in selectedIds }

  fun summaryText(
    all: List<InvoicePreview>,
    selectedIds: Set<String>,
    batchMode: Boolean,
  ): String {
    if (batchMode && selectedIds.isEmpty()) return "未选择发票 · 共 ${all.size} 张"
    val rows = rows(all, selectedIds)
    val money = BundlePlan.of(rows).totalYuan?.let { "¥$it" } ?: "金额未识别"
    val selectedCount = if (selectedIds.isEmpty()) 0 else rows.size
    return if (batchMode) {
      "已选 $selectedCount / 共 ${all.size} 张 · $money"
    } else {
      "共 ${all.size} 张 · $money"
    }
  }
}
