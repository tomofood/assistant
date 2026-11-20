package com.example.assistant.invoice

/**
 * 发票去重合并。
 *
 * 本轮只落签名：实现时应按 [InvoicePreview.reimbursementKey] 去重，
 * 已存在的键优先，重复的 incoming 行跳过。
 */
object InvoiceMerger {
  /**
   * 按 [InvoicePreview.reimbursementKey] 去重：
   * existing 优先且保持原顺序，incoming 只追加新键。
   * 不排序、不合并字段值。
   */
  fun merge(
    existing: List<InvoicePreview>,
    incoming: List<InvoicePreview>,
  ): List<InvoicePreview> {
    val keys = existing.mapTo(mutableSetOf()) { it.reimbursementKey() }
    val merged = existing.toMutableList()
    incoming.forEach { preview ->
      if (keys.add(preview.reimbursementKey())) merged += preview
    }
    return merged
  }
}
