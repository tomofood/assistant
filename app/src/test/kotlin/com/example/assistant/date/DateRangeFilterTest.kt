package com.example.assistant.date

import org.junit.Ignore
import org.junit.Test

/**
 * 日期筛选规则回归骨架（待业务实现后启用）。
 *
 * 约束：
 * - 区间两端包含，比较前把 DateTime 截到零点。
 * - 不存在的日期（2026-02-30）必须拒绝，不能让 java.time 顺延到 3 月。
 * - “上月”在 1 月归一到上一年 12 月。
 */
@Ignore("待日期筛选实现后启用")
class DateRangeFilterTest {

  /** 日期合法性样本：输入 / 是否应接受 */
  private val validitySamples =
    listOf(
      "2026-02-28" to true,
      "2026-02-29" to false, // 2026 不是闰年
      "2026-02-30" to false,
      "2026-13-01" to false,
      "2024-02-29" to true, // 闰年
    )

  /** 上月归一化样本：基准年月 / 期望年月 */
  private val previousMonthSamples =
    listOf(
      "2026-01" to "2025-12",
      "2026-03" to "2026-02",
      "2026-12" to "2026-11",
    )

  @Test
  fun `不存在的日期必须拒绝`() {
    TODO("待日期解析实现：逐条跑 validitySamples")
  }

  @Test
  fun `区间两端包含且先截到零点`() {
    TODO("待筛选实现：同日 00:00:00 与 23:59:59 都必须命中")
  }

  @Test
  fun `一月减一个月是上一年十二月`() {
    TODO("待筛选实现：逐条跑 previousMonthSamples")
  }
}
