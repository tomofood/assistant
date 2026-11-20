package com.example.assistant.money

import org.junit.Ignore
import org.junit.Test

/**
 * 金额规则回归骨架（待业务实现后启用）。
 *
 * 约束：
 * - 金额一律 Int（分）存储与运算，禁止 Double/Float 累加或裁决。
 * - 元转分唯一方式：(amount * 100).roundToInt()。
 * - 非法输入必须拒绝，不能静默当作 0。
 */
@Ignore("待金额解析实现后启用")
class MoneyCentsTest {

  /** 元 -> 分样本：输入文本 / 期望分值（null 表示必须拒绝） */
  private val toCentsSamples =
    listOf(
      "0.01" to 1,
      "12.34" to 1234,
      "12.346" to 1235,
      "100" to 10000,
      "-3.50" to -350,
      "" to null,
      "abc" to null,
      "1,234.56" to null,
    )

  @Test
  fun `元转分使用 roundToInt 且拒绝非法输入`() {
    TODO("待金额解析实现：逐条跑 toCentsSamples")
  }

  @Test
  fun `累加与裁决全程只用 Int 分`() {
    TODO("待报销统计/发票裁决实现：禁止 Double 中间量")
  }
}
