package com.example.assistant.invoice

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * README §4.5.3 的金额回归样本。**样本值不得改动**，改解析器前先让这些用例通过。
 *
 * 阶段一（归一化 + 值形态匹配）与阶段二（`parse` 三层裁决）的用例都已启用。
 *
 * 文本里的 NUL 用 `\u0000` 显式写出，不要靠复制粘贴（编辑器会吞掉）。
 */
class InvoiceSummaryParserTest {
  private val parser = InvoiceSummaryParser()

  // ---------------------------------------------------------------- 阶段一：已启用

  @Test
  fun `归一化把全角符号与日元符号统一`() {
    assertEquals("(小写)¥145.28", parser.normalize("（小写）￥１４５．２８"))
    assertEquals("145.28", parser.normalize("１４５．２８"))
  }

  @Test
  fun `NUL换空格后不得把145和28粘成14528`() {
    val normalized = parser.normalize("（小写）¥145\u000028")

    assertEquals("(小写)¥145 28", normalized)
    assertFalse("NUL 不能删掉，否则 145 与 28 会粘成假数", normalized.contains("14528"))
  }

  @Test
  fun `大写金额串转分`() {
    assertEquals(listOf(14528), parser.upperAmounts("价税合计（大写）壹佰肆拾伍圆贰角捌分"))
    assertEquals(listOf(58200), parser.upperAmounts("伍佰捌拾贰圆整"))
    assertEquals(listOf(4800), parser.upperAmounts("肆拾捌圆整"))
    assertEquals(listOf(5800), parser.upperAmounts("伍拾捌圆整"))
    assertEquals(listOf(10600), parser.upperAmounts("壹佰零陆圆整"))
    assertEquals(listOf(102000), parser.upperAmounts("壹仟零贰拾圆整"))
  }

  @Test
  fun `日元符号前置后置都能取到`() {
    assertEquals(listOf(4800), parser.currencyAmounts("价税合计（小写）¥48.00"))
    assertEquals(listOf(4800), parser.currencyAmounts("价税合计（小写）¥ 48.00"))
    assertEquals(listOf(14528), parser.currencyAmounts("（小写）¥ 1 4 5 . 2 8"))
    // 滴滴票：¥ 在数字右侧
    assertEquals(listOf(2390), parser.currencyAmounts("合计 23.90¥"))
  }

  @Test
  fun `明细名跨行拼接且切掉行尾数量单价`() {
    assertEquals(listOf("*生产生活服务*枣香红烧肉套餐"), parser.itemNames(CATERING_1))
    assertEquals(listOf("*方便食品*福州振华红烧牛肉套餐"), parser.itemNames(CATERING_2))
    assertEquals(listOf("*方便食品*红烧肉虾仁套餐(南昌西热链)"), parser.itemNames(CATERING_3))
    // 明细与数量/单价/金额同一行时，只留明细名
    assertEquals(listOf("*生产生活服务*餐饮费"), parser.itemNames("*生产生活服务*餐饮费 1%39.60 0.40"))
  }

  @Test
  fun `餐饮票2的48元能排除42_47伪数`() {
    val digits = parser.digitAmounts(CATERING_2)
    val uppers = parser.upperAmounts(CATERING_2)

    assertTrue("5.5242.477…会被切成 42.47 伪数，实际=$digits", digits.contains(4247))
    assertEquals(listOf(4800), uppers)
    assertEquals("只有 48.00 被数字印证", listOf(4800), uppers.filter { it in digits })
  }

  @Test
  fun `餐饮票3的58元能排除51_32伪数`() {
    val digits = parser.digitAmounts(CATERING_3)
    val uppers = parser.upperAmounts(CATERING_3)

    assertTrue("6.6751.327…会被切成 51.32 伪数，实际=$digits", digits.contains(5132))
    assertEquals(listOf(5800), uppers)
    assertEquals(listOf(5800), uppers.filter { it in digits })
  }

  @Test
  fun `餐饮票1的48元不去猜长小数`() {
    val digits = parser.digitAmounts(CATERING_1)
    val uppers = parser.upperAmounts(CATERING_1)

    assertEquals(listOf(4800), uppers)
    assertTrue(digits.contains(4528))
    assertEquals(listOf(4800), uppers.filter { it in digits })
  }

  @Test
  fun `数电票project兜底两层`() {
    // 第一层：PDF 明细栏能取到就用明细名
    assertEquals(
      "*方便食品*红烧肉虾仁套餐(南昌西热链)",
      parser.resolveProject(CATERING_3, digitalInvoice = true),
    )
    // 第二层：PDF 也没有明细名 → 固定兜底
    assertEquals(
      InvoiceSummaryParser.FALLBACK_PROJECT,
      parser.resolveProject("电子发票（普通发票） 价税合计（小写）¥48.00", digitalInvoice = true),
    )
    assertEquals(
      InvoiceSummaryParser.FALLBACK_PROJECT,
      parser.resolveProject(null, digitalInvoice = true),
    )
    // 非数电票不套兜底
    assertNull(parser.resolveProject(null, digitalInvoice = false))
  }

  @Test
  fun `非数电餐饮票按销售方或文件名兜底`() {
    // 类型 1 餐饮票：没有 OFD/XML，销售方含「餐饮」
    assertEquals(
      InvoiceSummaryParser.FALLBACK_PROJECT,
      parser.resolveProject(
        "电子发票（普通发票） 价税合计（小写）¥48.00",
        digitalInvoice = false,
        seller = "南昌某某餐饮管理有限公司",
        fileName = "invoice.pdf",
      ),
    )
    // 销售方读不出，文件名含「餐饮」
    assertEquals(
      InvoiceSummaryParser.FALLBACK_PROJECT,
      parser.resolveProject(null, digitalInvoice = false, fileName = "餐饮发票-20261120.pdf"),
    )
    // PDF 明细栏能取到时优先明细，不套固定兜底
    assertEquals(
      "*方便食品*红烧肉虾仁套餐(南昌西热链)",
      parser.resolveProject(CATERING_3, digitalInvoice = false, seller = "某某餐饮公司"),
    )
    // 非餐饮票不猜
    assertNull(
      parser.resolveProject(
        null,
        digitalInvoice = false,
        seller = "某某科技有限公司",
        fileName = "a.pdf",
      ),
    )
  }

  @Test
  fun `餐饮关键词与报销种类共用一份词表`() {
    assertEquals(
      com.example.assistant.reimbursement.ReimbursementCategory.DINING_KEYWORDS,
      CateringKeywords.KEYWORDS,
    )
    assertTrue(CateringKeywords.matches(null, "  ", "XX食品有限公司"))
    assertFalse(CateringKeywords.matches(null, "XX科技有限公司"))
  }

  // ---------------------------------------------------------------- 阶段二：三层裁决

  @Test
  fun `CMap读数自证时优先于合并文本的首个大写`() {
    // README §4.5.3 的 582.00 样本：合并文本里两个大写都有数字对上（542.00 来自数字层），
    // 只有「黑体自己既写 582.00 又写伍佰捌拾贰圆整」这条自证能分出真假。
    val merged =
      """
      电子发票（普通发票）
      价税合计（大写）伍佰肆拾贰圆整
      价税合计（大写）伍佰捌拾贰圆整
      542.00
      合计 582.00
      """
        .trimIndent()
    val variants =
      listOf(
        PdfTextVariant("ABCDEE+SimSun", "电子发票（普通发票）"),
        PdfTextVariant("ABCDEF+SimKai", "价税合计（大写）伍佰肆拾贰圆整"),
        PdfTextVariant("ABCDEG+SimHei", "价税合计（大写）伍佰捌拾贰圆整 合计 582.00"),
        PdfTextVariant("Helvetica", "542.00"),
      )

    // 不给 CMap 读数时是纯文本裁决：两个大写都被印证，只能退回第一个。
    val plain = parser.parse(merged)
    assertEquals(54200, plain.amountCents)
    assertEquals(AmountSource.FALLBACK, plain.amountSource)

    val calibrated = parser.parse(merged, variants)
    assertEquals(58200, calibrated.amountCents)
    assertEquals(AmountSource.CMAP_UPPER, calibrated.amountSource)
    assertTrue(
      "应说明是哪个字体改的判，实际=${calibrated.warnings}",
      calibrated.warnings.any { it.contains("ABCDEG+SimHei") && it.contains("582.00") },
    )
  }

  @Test
  fun `两个字体各自自证时不改判`() {
    // 合并了多张发票的 PDF：每个字体都自证，谁的都不比谁的更有理 → 保持纯文本裁决，
    // 但前提（一张 PDF 对应一张发票）已被违反，必须留 warning 让人看见。
    val merged = "伍佰肆拾贰圆整 542.00 伍佰捌拾贰圆整 582.00"
    val variants =
      listOf(
        PdfTextVariant("A", "伍佰肆拾贰圆整 542.00"),
        PdfTextVariant("B", "伍佰捌拾贰圆整 582.00"),
      )

    val summary = parser.parse(merged, variants)

    assertEquals(54200, summary.amountCents)
    assertEquals(AmountSource.FALLBACK, summary.amountSource)
    assertEquals(2, summary.cmapReadings.size)
    assertTrue(
      "应提示可能违反一张 PDF 一张发票的前提，实际=${summary.warnings}",
      summary.warnings.any {
        it.contains("各自自证不同金额") && it.contains("请人工确认")
      },
    )
  }

  @Test
  fun `单个字体自证但与合并文本一致时来源不变`() {
    // 只有一套字体（数电票的常态）：CMap 读数等于合并文本的大写，不该改标来源。
    val merged = "价税合计（大写）壹佰零陆圆整 （小写）￥1\u000006.00"
    val variants = listOf(PdfTextVariant("ABCDEE+SimHei", merged))

    val summary = parser.parse(merged, variants)

    assertEquals(10600, summary.amountCents)
    assertEquals(AmountSource.UPPER, summary.amountSource)
    assertTrue("CMap 读数应被记下来，实际=${summary.cmapReadings}", summary.cmapReadings.isNotEmpty())
  }

  @Test
  fun `CMap读数只有数字没有大写时不算自证`() {
    // 数字读数恒为全文数字的子集，单靠它分不开 542 / 582，不做裁决。
    val merged = "542.00 582.00"
    val variants =
      listOf(
        PdfTextVariant("Helvetica", "542.00"),
        PdfTextVariant("ABCDEG+SimHei", "582.00"),
      )

    val summary = parser.parse(merged, variants)

    assertNull("无大写且多个数字，必须留空", summary.amountCents)
    assertNull(summary.amountSource)
    assertTrue(summary.warnings.any { it.contains("金额留空") })
  }

  @Test
  fun `单个大写与票面数字冲突时仍取大写并写warning`() {
    // 第六轮定稿：单大写不降 FALLBACK，按「大写为主」取，只补一条 warning。
    val text =
      """
      价税合计（大写）伍佰捌拾贰圆整
      （小写）¥542.00
      合 计 ¥540.00
      """
        .trimIndent()

    val summary = parser.parse(text)

    assertEquals(58200, summary.amountCents)
    assertEquals(AmountSource.UPPER, summary.amountSource)
    assertTrue(
      "应提示大写与数字不一致，实际=${summary.warnings}",
      summary.warnings.any { it.contains("大写 582.00 与票面数字不一致，按大写取") },
    )
  }

  @Test
  fun `无大写且数字有多个不同值时返回null不猜`() {
    // 第六轮定稿：不取出现次数最多的数字，宁可留空等人工确认。
    val text =
      """
      合 计 ¥48.00
      税 额 ¥2.72
      """
        .trimIndent()

    val summary = parser.parse(text)

    assertNull("多个不同数字时不能猜", summary.amountCents)
    assertNull(summary.amountSource)
    assertEquals(listOf(4800, 272), summary.amountCandidates)
    assertTrue(
      "应提示金额留空，实际=${summary.warnings}",
      summary.warnings.any { it.contains("金额留空") },
    )
  }

  @Test
  fun `跨字体CMap冲突时以大写582元为准`() {
    // 回归来源：发票-共5张-542.00.zip 里的那张，数字层被 CMap 字形冲突读成 542.00，大写是 582.00。
    val text =
      """
      电子发票（普通发票）
      价税合计（大写）伍佰捌拾贰圆整
      （小写）¥542.00
      合计 ¥582.00
      """
        .trimIndent()

    val summary = parser.parse(text)

    assertEquals(58200, summary.amountCents)
    assertEquals(AmountSource.UPPER, summary.amountSource)
  }

  @Test
  fun `NUL换空格后仍要靠大写拿14528`() {
    // 回归来源：发票-共2张.zip 的字形间 NUL。删 NUL 会得到 14528.00（假数），
    // 换空格得到「145 28」，此时只能靠大写拿 145.28。
    val text =
      """
      价税合计（大写）壹佰肆拾伍圆贰角捌分
      （小写）¥145${'\u0000'}28
      """
        .trimIndent()

    val summary = parser.parse(text)

    assertEquals(14528, summary.amountCents)
    assertEquals(AmountSource.UPPER, summary.amountSource)
  }

  @Test
  fun `日元符号后被分隔的数字拼回14528`() {
    val text = "（小写）¥ 1 4 5 . 2 8"

    val summary = parser.parse(text)

    assertEquals(14528, summary.amountCents)
    assertEquals(AmountSource.DIGITS, summary.amountSource)
  }

  @Test
  fun `无大写且全文只有一个不同数字时单独采信106`() {
    val text =
      """
      价税合计（小写）¥106.00
      """
        .trimIndent()

    val summary = parser.parse(text)

    assertEquals(10600, summary.amountCents)
    assertEquals(AmountSource.DIGITS, summary.amountSource)
  }

  @Test
  fun `两个大写都被数字印证时退回第一个并写warning`() {
    // 两个金额都在票面上被印证，解析器不猜，取第一个并标注候选数。
    val text =
      """
      合计金额：伍佰捌拾贰圆整
      合计金额：壹佰零陆圆整
      ¥582.00
      ¥106.00
      """
        .trimIndent()

    val summary = parser.parse(text)

    assertEquals(58200, summary.amountCents)
    assertEquals(AmountSource.FALLBACK, summary.amountSource)
    assertTrue(summary.amountCandidates.size >= 2)
    assertTrue(
      "warning 应说明不同大写金额的个数，实际=${summary.warnings}",
      summary.warnings.any { it.contains("2 个不同的大写金额") },
    )
  }

  @Test
  fun `不存在的日期2026-02-30必须拒绝而不是顺延到03-02`() {
    val summary = parser.parse("开票日期：2026年02月30日")

    assertNull("2 月 30 日不存在，必须留 null", summary.displayDate)
  }

  @Test
  fun `合法日期2026-02-28正常解析`() {
    val summary = parser.parse("开票日期：2026年02月28日")

    assertNotNull(summary.displayDate)
    assertEquals(LocalDate.of(2026, 2, 28), summary.displayDate)
  }

  @Test
  fun `空格分隔的开票日期能识别`() {
    val summary = parser.parse("开票日期：2026  12  01")

    assertEquals(LocalDate.of(2026, 12, 1), summary.displayDate)
  }

  @Test
  fun `密码区密文不当作明细名`() {
    val text = "0387*/69889><//+*32>+9<7757\n*方便食品*（长沙南）39元香菇蒸肉 1"

    assertEquals(listOf("*方便食品*(长沙南)39元香菇蒸肉"), parser.itemNames(text))
  }

  // ---------------------------------------------------------------- 销售方（类型 1，PDF）

  @Test
  fun `类型1从两个18位信用代码之间取销售方`() {
    assertEquals("武汉武铁旅服传媒有限责任公司乘务分公司", parser.extractSeller(CATERING_1_FULL))
    assertEquals("江西南铁商务旅行服务有限公司", parser.extractSeller(CATERING_2_FULL))
    assertEquals("江西南铁商务旅行服务有限公司", parser.extractSeller(CATERING_3_FULL))
  }

  @Test
  fun `只有一个信用代码时不猜销售方`() {
    assertNull(parser.extractSeller("江西圣坤达科技有限公司 91360103MAK4DLQ51R"))
  }

  @Test
  fun `两个代码旁只有人名时返回null`() {
    assertNull(parser.extractSeller("张三 91360103MAK4DLQ51R 李四 91420103587987237P"))
  }

  @Test
  fun `滴滴票的名称前缀要剥掉再判销售方`() {
    assertEquals("江西滴滴出行科技有限公司", parser.extractSeller(DIDI_1))
  }

  @Test
  fun `parse把销售方与PDF来源一起回填`() {
    val summary = parser.parse(CATERING_1_FULL)

    assertEquals("武汉武铁旅服传媒有限责任公司乘务分公司", summary.seller)
    assertEquals(SellerSource.PDF, summary.sellerSource)
  }

  private companion object {
    /**
     * `.餐饮发票/26422000003880810471_江西圣坤达科技有限公司.pdf` 的提取文本（保留票面顺序）。
     * 大写 48.00；`45.2830188679245` 会切出重复的 45.28，不产生伪数。
     */
    val CATERING_1 =
      """
      电⼦发票（普通发票）
      项目名称 规格型号 单  位 数  量 单  价 金  额 税率/征收率 税  额
      发票号码：
      开票日期：
      合 计
      价税合计（大写） （小写）
      ¥45.28 ¥2.72
      肆拾捌圆整 ¥ 48.00
      26422000003880810471
      2026年10月30日
      *生产生活服务*枣香红烧
      肉套餐
      1 45.2830188679245 45.28 6% 2.72
      """
        .trimIndent()

    /**
     * `.餐饮发票/dzfp_26362000001848096061_….pdf` 的提取文本。
     * 大写 48.00；`5.5242.47787610619471` 会切出 **42.47 伪数**。
     */
    val CATERING_2 =
      """
      电子发票（普通发票） 发票号码：
      开票日期：
      项目名称 规格型号 单 位 数 量 单 价 金 额 税率/征收率 税 额
      合 计
      价税合计（大写） （小写）
      26362000001848096061
      2026年10月22日
      ¥42.48 ¥5.52
      肆拾捌圆整 ¥48.00
      *方便食品*福州振华红烧
      牛肉套餐
      13%42.48 5.5242.47787610619471
      """
        .trimIndent()

    /**
     * `.餐饮发票/dzfp_26362000001907715376_….pdf` 的提取文本。
     * 大写 58.00；`6.6751.32743362831861` 会切出 **51.32 伪数**。
     */
    val CATERING_3 =
      """
      电子发票（普通发票） 发票号码：
      开票日期：
      项目名称 规格型号 单 位 数 量 单 价 金 额 税率/征收率 税 额
      合 计
      价税合计（大写） （小写）
      26362000001907715376
      2026年10月30日
      ¥51.33 ¥6.67
      伍拾捌圆整 ¥58.00
      *方便食品*红烧肉虾仁套
      餐（南昌西热链）
      13%51.33 6.6751.32743362831861
      """
        .trimIndent()

    /** 滴滴票：名称与标签在同一个 token，必须剥掉「名称：」才能判公司名。 */
    val DIDI_1 =
      """
      didi
      电子发票（普通发票）
      旅客运输服务 发票号码: 26367000000162997414
      开票日期: 2026年06月12日
      销
      售
      方
      信
      息
      购
      买
      方
      信
      息
      名称：江西圣坤达科技有限公司
      统一社会信用代码/纳税人识别号：91360103MAK4DLQ51R
      名称：江西滴滴出行科技有限公司
      统一社会信用代码/纳税人识别号：91360103MA38KAYN0P
      价税合计（大写） （小写） 23.90¥
      贰拾叁圆玖角整
      """
        .trimIndent()

    /** 餐饮票 1 的完整值区（含买卖双方名称与两个 18 位信用代码）。 */
    val CATERING_1_FULL =
      """
      电子发票（普通发票）
      项目名称 规格型号 单  位 数  量 单  价 金  额 税率/征收率 税  额
      发票号码：
      开票日期：
      合 计
      价税合计（大写） （小写）
      备 注
      开票人：
      国家税务总局
      湖 北 省 税务局
      ¥45.28 ¥2.72
      肆拾捌圆整 ¥ 48.00
      李诗佳
      26422000003880810471
      2026年10月30日
      江西圣坤达科技有限公司 武汉武铁旅服传媒有限责任公司乘务分公司
      91360103MAK4DLQ51R 91420103587987237P
      购买方地址:-;    电话:-;
      购方开户银行:-;    银行账号:-;
      销售方地址:武汉市东湖生态风景区青王路399号附1号;    电话:51138041;
      销方开户银行:中国工商银行武汉市汉北支行;    银行账号:3202003419200127895;
      订单号：WD326320261030182927890422
      *生产生活服务*枣香红烧
      肉套餐
      1 45.2830188679245 45.28 6% 2.72
      """
        .trimIndent()

    /** 餐饮票 2 的完整值区：买卖双方名称各占一行。 */
    val CATERING_2_FULL =
      """
      电子发票（普通发票） 发票号码：
      开票日期：
      合 计
      价税合计（大写） （小写）
      26362000001848096061
      2026年10月22日
      江西圣坤达科技有限公司
      91360103MAK4DLQ51R
      江西南铁商务旅行服务有限公司
      91360000158264428R
      ¥42.48 ¥5.52
      肆拾捌圆整 ¥48.00
      王子奇
      *方便食品*福州振华红烧
      牛肉套餐
      13%42.48 5.5242.47787610619471
      """
        .trimIndent()

    /** 餐饮票 3 的完整值区。 */
    val CATERING_3_FULL =
      """
      电子发票（普通发票） 发票号码：
      开票日期：
      合 计
      价税合计（大写） （小写）
      26362000001907715376
      2026年10月30日
      江西圣坤达科技有限公司
      91360103MAK4DLQ51R
      江西南铁商务旅行服务有限公司
      91360000158264428R
      ¥51.33 ¥6.67
      伍拾捌圆整 ¥58.00
      王子奇
      *方便食品*红烧肉虾仁套
      餐（南昌西热链）
      13%51.33 6.6751.32743362831861
      """
        .trimIndent()
  }
}
