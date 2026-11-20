package com.example.assistant.export

import org.junit.Ignore
import org.junit.Test

/**
 * Excel（OOXML）导出规则回归骨架（待业务实现后启用）。
 *
 * 约束：
 * - 日期写 Excel 序列号 + number format，不写文本。
 * - 金额写数字，<v> 保留完整精度，不按显示值舍入。
 * - 文本用 t="inlineStr"，转义 & < > " ' 并剔除禁用控制字符。
 * - cellXfs 索引按本工作簿实际格式现算，禁止硬编码。
 */
@Ignore("待 Excel 导出实现后启用")
class ExcelOoxmlTest {

  /** 文本转义样本：原始文本 / 期望 cell 值（含 XML 转义） */
  private val escapeSamples =
    listOf(
      "A&B" to "A&amp;B",
      "1<2>3" to "1&lt;2&gt;3",
      "\"quote\"" to "&quot;quote&quot;",
      "it's" to "it&apos;s",
      "tab\tok" to "tab\tok",
      "bad\u0001char" to "badchar", // 禁用控制字符必须剔除
    )

  /** 日期序列号样本：日期 / 期望序列号（1900 日期系统） */
  private val dateSerialSamples =
    listOf(
      "2026-01-01" to 46023,
      "1900-01-01" to 1,
      "2024-02-29" to 45351,
    )

  @Test
  fun `文本走 inlineStr 并完成转义`() {
    TODO("待导出实现：逐条跑 escapeSamples")
  }

  @Test
  fun `日期写序列号并带 number format`() {
    TODO("待导出实现：逐条跑 dateSerialSamples")
  }

  @Test
  fun `金额写数字且 v 保留完整精度`() {
    TODO("待导出实现：1234 分应输出 12.34，不按显示格式截断")
  }

  @Test
  fun `cellXfs 索引按工作簿现算`() {
    TODO("待导出实现：禁止硬编码样式索引，追加格式后编号必须递增")
  }
}
