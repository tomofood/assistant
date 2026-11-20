# Agent 约束 — 工作助手 Android 原生版

## 语言与框架
- Kotlin only。UI 一律用 Jetpack Compose，禁止生成 XML 布局文件。
- 依赖版本必须与 AGP / Kotlin 兼容，不确定时先查询官方文档再写。

## Android 工具
- 涉及项目创建、SDK 管理、模拟器、构建部署时，优先使用 `android` 命令（Android CLI）。
- 不确定命令用法时，先运行 `android --help` 或对应子命令的 `--help`。

## 金额
- 金额一律用 Int（分）存储和运算。禁止用 Double / Float 做金额累加或裁决。
- `(amount * 100).roundToInt()` 是唯一的元转分方式。显示时再 /100 并格式化。

## 日期筛选
- 区间两端包含，比较前必须把 DateTime 截到零点。
- 不存在的日期（如 2026-02-30）必须拒绝入表，不能让 java.time 自动顺延。
- “上月”在 1 月应归一到上一年 12 月，不是空结果。

## Excel 导出（OOXML）
- 日期写 Excel 序列号 + number format，不写文本。
- 金额写数字，`<v>` 保留完整精度，不按显示值舍入。
- 文本用 `t="inlineStr"`，必须转义 `& < > " '` 并剔除禁用控制字符。
- `cellXfs` 索引按本工作簿实际格式现算，禁止硬编码样式索引。

## OSS 备份签名（V1）
- 待签串：`VERB\nContent-MD5\nContent-Type\nDate\n/<bucket>/<key>`。
- `Content-MD5` 是 body MD5 的 **base64**，不是 hex。
- Content-Type 空串也必须参与 GET/DELETE 的签名。
- 任何请求都不带查询串；列备份靠应用自己的 manifest。

## 隐私与密钥
- 授权码/OSS Secret 只存 DataStore + Tink（AEAD，密钥集由 Android Keystore 包裹；EncryptedSharedPreferences 已废弃，不再新增），日志用 maskSecret / maskEmail。
- 微信 AppID 走 BuildConfig 或 local.properties，不硬编码。
- 邮件方向只连 imap.qq.com:993，不使用明文传输。

## 修改规则
- 改金额解析、日期筛选、Excel 导出、OSS 签名逻辑前，必须先让对应测试通过。
- 发票管理模块的金额裁决（三层裁决、CMap 印证）不要“优化”逻辑，先跑回归样本。
- 改分组规则先改 `InvoiceGrouperTest`（14 例）并跑通；规则以本文件为准，代码与文档不一致时先停下确认，不许自行扩类型。
- OFD/XML 字段只经 `InvoiceMetadataReader` 读。`amountCents`：有 `parsedFrom` 的票只从 OFD/XML 取；类型 1 的票从 PDF 取，按大写为主、数字印证裁决；PDF 也取不到则 null，不猜。
- `project` 兜底：数电票 OFD/XML 无「项目名称」语义字段时，从 PDF 明细栏取 `*分类*品名`；PDF 也取不到时，用 `*生产生活服务*餐饮费` 兜底。同名不视为重复，报销模块可手动改备注区分。
- PDF 文本只经 `PdfTextExtractor` 提取；提取层不做归一化（NUL、全角、`¥` 原样保留），归一化与金额裁决只在 `InvoiceSummaryParser`。
- `invoiceNumber`：有 `parsedFrom` 的票只从 OFD/XML 取；类型 1 走 `InvoiceNumberParser`，优先级为**文件名 20 位数字 → PDF 全文唯一的 20 位数字 → null**。多个不同 20 位数字一律不猜（文件名多个就退到 PDF，PDF 也多个就留 null 并写 warning）。只认**连续** 20 位数字，不把被空格/NUL 分开的数字拼起来。
- 「CMap 读数」只能来自 `PdfTextExtractor` 的 `PdfText.variants`（按字体分组）；不要在 parser 里另开 PDF 解析。
- 金额裁决口径（第六轮定稿、第七轮补 ①，不要自行改）：
  - 判据是「一个大写金额 + 该金额能在全文数字里找到」；数字池 = `\d+\.\d{2}` ∪ 带 `¥` 的数字；
  - **① CMap 读数**：恰好一个字体「大写 + 该字体自己的数字」自证，且与合并文本首个大写不同 → 取它，标 `CMAP_UPPER`；两个字体各自自证时**不改判**，但要写 warning「可能违反一张 PDF 对应一张发票的前提，请人工确认」；
  - 印证必须用**同一字体自己的数字**，不能用合并文本的数字：合并文本里 542.00 与 582.00 都能各配一个，反而分不开；
  - 单个大写一律 `UPPER`，与数字冲突只写 `大写 X 与票面数字不一致，按大写取`，**不降 `FALLBACK`**；
  - `FALLBACK` 只用于「多个大写无法唯一定位」时取第一个；
  - 无大写且多个不同数字 → `null`，**不取众数、不猜**；CMap 的数字读数**不参与**这条兜底（它是全文数字的子集，没有新信息）；
  - PDF 分支只取**开票日期**；「出行日期优先」只在 OFD/XML 分支实现，PDF 分支不重复实现。
- 回归样本：`app/src/androidTest/assets/regression/`（`cmap-conflict.pdf` → 582.00、`nul-between-glyphs.pdf` → 106.00），由 `tools/PdfRegressionSamples.java` 生成，首次运行时复制到设备 `files/regression/`。改金额裁决先跑 `RegressionSampleDeviceTest`。
- 打包前强制补全：五字段（号码/日期/项目/金额/销售方）任一为 null 或空白必须逐张弹框；保存时仍缺字段**不能退出**，提示「还有字段为 null，请填写完整或选择放弃」；放弃的票不进列表也不进 ZIP。编辑只改内存，**不写回 PDF/OFD/XML**，也不改 `parsedFrom`；改过金额标 `AmountSource.MANUAL` 并打「用户手动修改」日志。
- ZIP 命名：金额全有 → `发票-共N张-<合计>.zip`，任一为 null → `发票-共N张.zip`；N **只数 PDF**；合计按分累加后 /100、固定两位小数；**绝不写部分和**。打包约束：总大小 >512MB 拒绝、单条目 >40MB 跳过并提示、流式写入、取消/失败删 `.part`、写完探测头 `PK\x03\x04` 与尾 `PK\x05\x06`、条目名 `<stableId>/<原始文件名>`。
- 遇到不确定的 Android API，先用 `android docs` 查询，不要猜。

## 项目导航
- 完整设计原因见 README.md（Flutter 版，但业务规则通用）。
- 工作量统计模块的字段与筛选逻辑见 README §4.10。
- 报销统计的身份键：发票号码优先，空则回退规范化文件名。

## 工程基线（2026-11-18）
- 项目骨架已搭好，真机（HUAWEI ELE-AL00, Android 10）IMAP 探针验证通过。
- compileSdk/targetSdk = 36，minSdk = 24，desugaring 已开启。
- Gradle wrapper = 9.3.1。
- 依赖已引入：Room、DataStore、Tink、serialization-json、Angus Mail 2.0.5、desugar。
- 测试骨架 5 个文件、15 个用例，全部 @Ignore，等业务实现后启用；凭据 4 个、发票/下载/取消/重试 31 个 JVM 单测已启用；`InvoiceScannerDeviceTest` 为手动真机全流程入口（默认跳过），`InboxStructureDumpTest` 为只读结构诊断（`-e assistant.dump true` 才跑，不下载、不落盘、不改已读）。
- 凭据存储已落 DataStore + Tink：IMAP 授权码密文存 Preferences DataStore，密钥集由 Android Keystore 包裹；扫描器只从加密存储读取。
- debug BuildConfig 已不再注入 IMAP 凭据，一次性迁移代码已删除；BuildConfig 不再含 IMAP 字段；local.properties 的 imap.user / imap.authCode 已删除。
- Angus Mail 已验证：Android 10 上 SSL 993 登录、BODY.PEEK 取头部正常，无 java.awt 崩溃。

## 发票附件分组规则（已定，不要自行扩展）
实现：`invoice/InvoiceGrouper.kt`。`warnings` 记需要人看一眼的异常（丢弃、混排、哈希重复），`infos` 记按规则正常忽略的冗余，两者都不产票。

- **类型 1 `PDF_ONLY`**：一个或多个 PDF，无 OFD/XML、无 ZIP。每个 PDF 算一张发票，`parsedFrom` 为 null。多个 PDF 且无元数据属于类型 1。
- **类型 2 `PDF_WITH_OFD`**：一个 PDF + 一个或多个 OFD/XML。合并为一张发票，`parsedFrom` 二选一（OFD 优先，XML 兜底，多个时取第一个），多余元数据记 info。
- **类型 3 `ZIP_WITH_PDF`**：一个或多个 ZIP，每个 ZIP 内分别判定：
  - 恰好一个 PDF + 一个或多个 OFD/XML → 算一张发票，`parsedFrom` 二选一（OFD 优先，XML 兜底），多余元数据记 info。
  - 只有 XML 无 PDF → 丢弃该 ZIP 并记 warning。
  - 只有 PDF 无 OFD/XML → 解压后按类型 1 处理，该 PDF 算一张发票，`parsedFrom` 为 null。
  - 多个 PDF（无论有无 OFD/XML）→ 解压后按类型 1 处理，每个 PDF 算一张发票，`parsedFrom` 为 null；有 OFD/XML 时记 info 说明未采用。
- **顶层 PDF 与 ZIP 混排**：不跳过，各按各的类型分别处理。顶层 PDF 按类型 1/2 判定（有 OFD/XML 配对即类型 2，否则类型 1；多个顶层 PDF 一律类型 1）；ZIP 按类型 3（有 OFD/XML 产类型 3，只有 PDF 或多个 PDF 则解压后按类型 1，只有 XML 无 PDF 则丢弃并记 warning）。混排本身记 warning。
- **顶层 XML 无对应 PDF**（PDF 已与 OFD 配对）→ 忽略并记 info 级日志，不是 warning。
- **不存在"其他组合"分支**：ZIP 内多个 PDF、顶层 PDF 与 ZIP 混排都不再记 warning 跳过，统一按上面各条降级处理。
- **容器边界**：ZIP 内没有 .pdf/.ofd/.xml、ZIP 损坏或加密 → 记 warning 并原样保留该 ZIP，不产票、不猜内容；ZIP 内条目同名 → 只取第一份并记 warning。
- `stableId` 和 `contentHash` 统一用分享原件 PDF 的 SHA-256 前 16 位。
- 同批哈希重复只保留一份并记 warning，不静默丢。

## 附件名解码（第三轮新增）
- 取附件名前必须先过 `AttachmentFileName.decode`：折行归一（CRLF + 缩进 → 单空格）→ `MimeUtility.decodeText` → trim。
- 不解码时 RFC 2047 编码名会取到 `pdf?=` 或空串，整封邮件的附件被静默丢弃（第三轮已修，曾漏 3 封 4 张票）。
- 扩展名统一走 `AttachmentFileName.extension`，不要再手写 `substringAfterLast('.')`。
- 回归样例见 `AttachmentFileNameTest`（Q 编码折行、B 编码中文、无扩展名、纯 ASCII）。

## 当前进度（第九轮：补全、列表与 ZIP 打包）
- 新增 `invoice/InvoiceEditSession.kt`：五字段（`invoiceNumber` / `displayDate` / `project` / `amountCents` / `seller`）任一为 null 或**空白**即进待编辑队列；`save` 要求五字段全部非空，否则返回 `Incomplete` 且**一个字段都不写**，UI 用常量 `MISSING_FIELDS_MESSAGE`（「还有字段为 null，请填写完整或选择放弃」）提示并留住编辑框；`abandon` 的票不进列表也不进 ZIP。编辑只改内存 `InvoicePreview`，**不写回 PDF / OFD / XML**。
- 金额输入走 `AmountInput.parse`：接受 `500` / `500.50` / `¥1,234.56` / `48.00元`，转整数分；留空是 `Blank`（→ null，不是 0）；`1.234`、`-1`、`1e3` 一律 `Invalid`，不四舍五入。金额被改动时 `amountSource = MANUAL`，日志打「用户手动修改」。
- `InvoicePreview` 新增 `amountSource` 字段（扫描阶段由 `parsePdf` 回填），`AmountSource` 新增 `MANUAL`（只由编辑产生，`InvoiceScanner` 的 when 里显式忽略）。
- 新增 `invoice/InvoiceBundler.kt`：`BundlePlan.of(rows)` 决定命名 —— 金额全有 → `发票-共N张-<合计>.zip`，任一为 null → `发票-共N张.zip`，**绝不写部分和**；N **只数 PDF**（本模型里一行即一张 PDF）。打包前算总大小，超 512MB 直接 `Rejected` 不落文件；单条目超 40MB 跳过并写 `skipped`；流式 64KB 写入；取消/异常删 `.part` 半成品；写完做头 `PK\x03\x04` + 尾 `PK\x05\x06` 探测，失败即删。条目名 `<stableId>/<原始文件名>`。
- 新增 `ui/invoice/InvoiceReviewScreen.kt` + `InvoiceReviewViewModel.kt`：扫描 → 逐张补全（模态 Dialog，禁返回键/点外部关闭，日期用 `DatePickerDialog` 且可「清空」）→ 打包前列表（日期/项目/金额，末行合计，null 显示「未识别」并记 warning）→ 打包结果。换下一张时清焦点，避免输入法浮层盖住按钮。入口在主页「发票打包」按钮（`NavKey InvoiceReview`）。
- 测试：新增 `InvoiceEditSessionTest`（9 例）、`AmountInputTest`（5 例）、`InvoiceBundlerTest`（7 例，含超限拒绝、跳过、取消删半成品、条目布局）。JVM **127 例通过**。`build.gradle.kts` 开 `unitTests.isReturnDefaultValues`（`android.util.Log` 在单测里是桩）。
- 真机 `Between(2026-06-01, 2026-07-31)`（`InvoiceBundleDeviceTest`，`-e assistant.bundle true`）：35 张 → 待编辑 **4 张**（3 张滴滴/餐饮缺 `seller`、行程报销单缺号码/项目/销售方），4 次保存全部先被拦下，最终 3 保存 1 放弃；列表 34 行、0 个 null；`发票-共34张-2554.80.zip`，34 条目、1,236,128 字节、头尾探测通过、0 跳过；行程报销单确认不在 ZIP 内。`.餐饮发票` 3 张另起一段：3 次弹框、全保存，其中一张故意把 48.00 改成 48.50 验证 `MANUAL`，打包出 `发票-共3张-154.50.zip`（合计随编辑变化）。
- 金额自检：35 张合计 2578.70，减去放弃的 23.90 = 2554.80，与 ZIP 名一致；拉回 ZIP 用 `zipfile.testzip()` 校验无坏条目。
- 已知抖动：同一命令连跑时出现过 `download total=40`（应为 45）导致只出 30 张，重跑即恢复 35 张 —— 与第六轮记的下载抖动同源，尚未修。
- 本轮不做：分享（微信/系统面板）、报销模块、临时文件生命周期（README §4.5.5）。

## 历史进度
### 第八轮（类型 1 号码提取）
- 新增 `invoice/InvoiceNumberParser.kt`：`parse(fileName, pdfText)` → `InvoiceNumberResult(invoiceNumber, source, candidates, warnings)`，`source` 为 `FILE_NAME` / `PDF_TEXT`。归一化复用 `InvoiceSummaryParser.normalize`（全角数字 → 半角），正则 `(?<!\d)\d{20}(?!\d)` —— 前后都断言不为数字，19 位 / 21 位不会截出 20 位；不跨空格/NUL 拼接。
- 不猜的两条：文件名有多个不同 20 位数字 → warning 后退到 PDF 全文；PDF 全文也有多个 → `null` + warning「号码留空待人工确认」。都没号码不算异常，不写 warning。
- `InvoiceScanner.parsePdf`：只为类型 1（`parsedFrom == null`）补 `invoiceNumber`，已有值不覆盖；有 `parsedFrom` 的票号码仍只来自 OFD/XML。汇总行新增 `numberFileName` / `numberPdfText` / `numberNull` / `withNumber`。
- `InvoiceSummaryParser.parse` 新增异常提示：`corroborated.size > 1`（两个字体各自自证不同金额）时写 `检测到 N 个字体各自自证不同金额（…），可能违反一张 PDF 对应一张发票的前提，请人工确认`，**不改裁决结果**。
- 测试：新增 `InvoiceNumberParserTest` 8 例（文件名优先、文件名无号码退 PDF、PDF 多个号码 null、文件名多个退 PDF、19/21 位不截断、长小数不拼号码、全角数字、无号码不写 warning）；`InvoiceSummaryParserTest` 的「两个字体各自自证」补 warning 断言。全量 JVM **106 例通过**。
- 真机（`Between(2026-06-01, 2026-07-31)`）：`pdf done total=35 type1=4 … numberFileName=1 numberPdfText=2 numberNull=1 withNumber=34`，`withNumber` 31 → 34。4 张类型 1：`dzfp_26364000000064324231_…pdf` → `26364000000064324231`（文件名）；两张 `滴滴电子发票.pdf` → `26367000000159338212` / `26367000000162997414`（PDF 全文）；`滴滴出行行程报销单.pdf` → null（不是发票，票面无号码）。金额/来源/日期/项目与第七轮 **35/35 完全一致**；0 条号码 warning（每张都只有一个 20 位数字）。
- `.餐饮发票` 3 张：号码全部来自文件名（26422000003880810471 / 26362000001848096061 / 26362000001907715376），与票面文本一致；金额 48/48/58 与 project 不变。
- 回归样本 `cmap-conflict.pdf`（582.00）与 `nul-between-glyphs.pdf`（106.00）仍通过。
- 仍未做：CMap 读数扩展、最终打包、UI。号码只认连续 20 位；将来若遇到被字形分隔的票面，另开一轮处理。


### 第七轮（CMap 读数）
- `PdfTextExtractor` 一次提取同时给出两个视图：合并文本（`PdfText.text`，仍是 `PDFTextStripper` 原样输出）与 **按字体分组**（`PdfText.variants: List<PdfTextVariant>`）。分组靠重写 `PDFTextStripper.writeString(text, positions)` 取 `positions[0].font.name` 后累计，再交父类写合并文本，所以分组只切分不重排。
- `InvoiceSummaryParser.cmapReadings(variants)` 逐字体给 `CmapReading(fontName, uppers, figures)`：大写与数字都从**该字体自己的文本**里取。
- 裁决 ①：**恰好一个字体**的「大写 + 该字体自己的数字」自证，且该值与合并文本首个大写不同 → 取它，`AmountSource.CMAP_UPPER`，warning 写明改判来自哪个字体。两个字体各自自证 → 不改判（第八轮补了 warning）。
- **印证范围必须是同一字体自己的数字**：合并文本里 542.00 与 582.00 各配一个，用全文数字印证两个大写都成立，`cmap-conflict` 会退回 542.00。这一点写进了 `parse` 的 KDoc 与 AGENTS 裁决口径。
- CMap 的**纯数字读数不参与裁决**（无大写时的兜底仍是「唯一数字 DIGITS，多数字 null」）：数字读数是全文数字的子集，没有新证据。
- 回归样本已入库：`app/src/androidTest/assets/regression/cmap-conflict.pdf`（582.00）、`nul-between-glyphs.pdf`（106.00），由 `tools/PdfRegressionSamples.java` 用桌面 PDFBox + 系统字体（黑体/楷体）生成；NUL 那份把小写金额 `￥1 06.00` 里空格字形的 ToUnicode 改成 U+0000，复现「字形间 NUL」。测试侧 `RegressionSamples` 首次运行时复制到 `files/regression/`。
- 真机：35 张与第六轮逐张完全一致，`amountCmap=0`；`.餐饮发票` 3 张 48/48/58 不变。

### 第六轮（InvoiceSummaryParser）
- 阶段一（归一化 + 值形态匹配，不裁决）：`normalize`（NUL **换空格不删除**、全角→半角、`￥`→`¥`、幂等）、`upperAmounts`、`digitAmounts`（故意不加边界，保留 42.47 / 51.32 伪数）、`currencyAmounts`（`¥` 前置与后置、被空格分隔拼回）、`itemNames`（跨行拼接明细名、切掉行尾数量单价）、`resolveProject`（PDF 明细 → `*生产生活服务*餐饮费` 兜底，仅数电票）。
- 阶段二（`parse` 三层裁决）：单大写 → `UPPER`（冲突只加 warning）；≥2 大写且恰好一个被数字印证 → `UPPER`，否则取第一个 `FALLBACK` + `⚠ 文档中存在 N 个不同的大写金额`；无大写 → 唯一数字 `DIGITS`，多个不同数字 `null` + warning。
- 日期：`parse` 只取开票日期（`yyyy年M月d日` / `yyyy-MM-dd`），用 `LocalDate.of` 校验，2026-02-30 拒绝并记 warning，不顺延。
- `InvoiceScanner.parsePdf`：类型 1 回填 `amountCents`（三层裁决）与 `displayDate`（开票日期）；数电票 `project` 走两层兜底；有 `parsedFrom` 的票金额仍只从 OFD/XML 取；铁路票 `project`（`车票：A-B`）不覆盖。
- 测试：`InvoiceSummaryParserTest` 18 例全部启用；全量 JVM 单测 94 例通过。
- 真机：35 张（4-5-26），`type1=4 amountUpper=3 amountDigits=1 fallback=0 null=0 withProject=34 withAmount=35`，0 条金额 warning；`withProject` 26→34（铁路 26 张不动，5 张数电票 + 3 张类型 1 取到 PDF 明细栏，**兜底常量一次没用**）。
- `.餐饮发票` 3 张独立 PDF（推 `files/catering/` 跑）：48.00 / 48.00 / 58.00 全部 `UPPER`，`project` 全走 PDF 明细栏；新增 `CateringPdfDeviceTest`（`-e assistant.catering true`）。

### 第五轮（PDF 文本提取）
- 引入 `com.tom-roush:pdfbox-android:2.0.27.0`（桌面 PDFBox 2.x 依赖 `java.awt`，Android 不可用）。代价：APK 25 MB、多 dex，华为真机安装需亮屏，否则 `InstallStaging` 会卡住等确认。
- 新增 `invoice/PdfTextExtractor`：`PDDocument.load` + `PDFTextStripper` 逐页取文本，失败返回 null；**不做任何归一化**，NUL/全角原样保留，归一化属 `InvoiceSummaryParser`。
- 新增 `invoice/InvoiceSummaryParser`：当时只落契约（`InvoiceSummary` + `AmountSource`）与方法签名，方法体 `TODO`；归一化与值形态匹配在第六轮补上。
- 真机 35 张 PDF 全部可提取：均 1 页、文本 269–466 字符、NUL 数全为 0。
- **提取顺序是内容流顺序，不是阅读顺序**：模板标签（`项目名称`、`价税合计（大写）`、`开票日期：`）集中在开头，实际值集中在末尾。取值必须按值的形态匹配，不能依赖「标签：值」邻近。
- **`¥` 在数值右侧**：滴滴两张是 `23.90¥`、`23.20¥`，README §4.5.3 的「只在 ¥ 后拼回被分隔的数字」在这类票上不成立，需同时支持前置与后置。
- 票面会出现长串小数（`51.48514851485151`），是 README 所提伪数风险的来源。
- 明细名会跨行拆分：`*生产生活服务*配送服务` + `费`、`*交通运输服务*客运服` + `务费`，取值要按 ObjectRef/行序拼接。
- 9 张样本（类型 1 四张 + 数电票五张）全部含金额数字，除滴滴行程单外都含大写金额与「项目名称」表头；行程单不是发票，无大写、无项目名，只有 `23.90` 合计与车型「快车」。
- 测试骨架：`InvoiceSummaryParserTest`（当时 7 例全 `@Ignore`，第六轮已启用其中 9 例并扩到 16 例）、`PdfTextExtractorTest`（5 例，androidTest，因依赖 assets 资源不能在 JVM 跑）。
- 新增只读诊断 `PdfTextDumpTest`（`-e assistant.pdf true`），逐张把全文写到 `files/pdftext/<stableId>.txt`，不改业务数据。
- **约束冲突（第六轮已定稿）**：「`amountCents` 只从 OFD/XML 取」只适用于有 `parsedFrom` 的类型 2/3；类型 1 金额从 PDF 取，按大写为主、数字印证裁决。

### 第四轮（OFD/XML 字段解析）
- 新增 `invoice/InvoiceMetadataReader`：输入 `parsedFrom` 路径，输出 `invoiceNumber` / `displayDate` / `amountCents` / `seller` / `project`，每个非空字段带来源（条目 + 标签名）。
- 铁路票（12306）：OFD 内 `Doc_0/Attachs/rai_issuer_*.xml`，号码取 `rai:ElectronicInvoiceRailwayETicketNumber`、日期取 `rai:TravelDate`（缺则 `DateOfIssue`）、金额取 `rai:Fare`；项目名由 `rai:DepartureStation` + `rai:DestinationStation` 拼成 `车票：出发站-到达站`（缺一不拼），销售方固定为 `12306`（XBRL 的 `IssueParty` 恒为 nil，不再读）。
- 数电票 OFD：`OFD.xml` 的 `CustomData` 取号码/开票日期，`Tags/CustomTag.xml` 的 `SellerName`、`TaxInclusiveTotalAmount` 经 `ObjectRef` 回到页面 `TextObject` 取文本；读不到价税合计时回落到 `合计金额 + 合计税额`。数电票没有“项目名称”语义字段，`project` 留 null。
- `InvoiceScanner.parseMetadata` 回填预览字段并逐张写日志；类型 1（`parsedFrom == null`）跳过；结构不可读记 warning、字段留空，不抛异常。
- 真机 `Between(2026-06-01, 2026-07-31)`：35 张里 31 张有 `parsedFrom` 全部解析成功（`withNumber/withDate/withAmount = 31`），销售方 31 张（铁路固定 `12306`、餐饮取 `SellerName`），项目名 26 张（铁路 `车票：A-B`）；类型 1 的 4 张按设计跳过。
- 4 张类型 1 的 PDF 已用系统 `PdfRenderer` 打开验证（页数/首页尺寸正常），可交给后续 PDF 解析。
- 与设备上 31 个 OFD 原文逐张比对，号码/日期/金额/项目名全部一致（铁路销售方按固定值 `12306`，不参与比对）；第二次跑 45/45 复用。
- 仍未做：PDF 解析、金额三层裁决、最终打包、UI。`amountCents` 不从 PDF 兜底。

### 第三轮（2026-11-19）
- 修附件名解码（RFC 2047 折行 + `MimeUtility.decodeText`），漏掉的 1090/1947/1956 三封 4 张票恢复；31 张变 35 张。
- 分组规则收敛：删掉 `groupByStem` 与“其他组合”分支，`infos` 记录冗余元数据；1076/1091 顶层 PDF+OFD 按类型 2 出票。

### 第二轮（2026-11-18）
- 附件下载（会话选中/重连/退避/复用/40MB/净化/落盘）、`InvoiceGrouper`、PDF 哈希去重、`InvoiceMerger` 实现完成；第二阶段开始枚举 .pdf/.zip/.ofd/.xml。
- 真机 19 封候选、41 个附件、31 张发票（类型 1/2/3 = 0/5/26）、28 个 ZIP 解压目录（其中 2 个 XML-only 无 PDF，仅 warning）、0 哈希重复；第二次 41/41 复用。
- 当时把 1080/1090/1947/1956 记为"无附件"；第三轮查明后三封是编码文件名被丢弃。
- 清 BuildConfig 后升级安装仍能从 DataStore + Tink 解密连接 imap.qq.com:993（INBOX 71 封），APK 中未检出邮箱/授权码明文。

### 第一轮（2026-11-18）
- `InvoicePreview`（含 reimbursementKey 三分支）、`InvoiceMerger` 签名、`ReadCancellation`、`InvoiceScanner` 两阶段骨架完成；`ImapProbe` 删除，正式流程不再有临时探针。