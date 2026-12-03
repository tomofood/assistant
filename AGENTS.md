# Agent 约束 — 工作助手 Android 原生版

> 分工：本文 = 怎么继续干（硬性规则、命令、当前架构、决策索引）；[README.md](README.md) = 为什么（取舍、证据、边界）。每轮的实现细节和验证输出在 `git log`，本文件只留结论。

## 功能范围（已取消，不要实现）
- 报销统计的 Excel 导入：从未实现，也不再实现；不要新增导入入口、解析器或相关测试。
- 工作记录的「自定义字段」：功能已取消。`WorkRecord.extras` / `WorkRecordEntity.extras` / `RecordFieldDefinition.builtIn` 只为兼容旧备份与旧数据库保留，**不要**新增字段定义 UI、编辑入口或写入逻辑。
- 微信 OpenSDK / AppID：不再接入微信 SDK，不读取也不配置 `wechat.appId`；分享只走系统分享面板（`Intent.ACTION_SEND`），微信由用户在系统面板里自行选择。

## 语言与框架
- Kotlin only。UI 一律用 Jetpack Compose，禁止生成 XML 布局文件。
- 依赖版本必须与 AGP / Kotlin 兼容，不确定时先查询官方文档再写。

## Android 工具
- 涉及项目创建、SDK 管理、模拟器、构建部署时，优先使用 `android` 命令（Android CLI）；不确定用法先跑 `android --help`。
- 不确定的 Android API 先用 `android docs` 查询，不要猜。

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
- 无 body 的 GET/DELETE 必须**显式**写空 Content-Type。Android 的 HttpURLConnection 对 DELETE 仍会走 getOutputStream() 并补 application/x-www-form-urlencoded（同时发 Content-Length: 0），OSS 按收到的头算签名，与空串签名不一致 → 403 SignatureDoesNotMatch。回归入口 OssHeaderDeviceTest。
- 任何请求都不带查询串；列备份靠应用自己的 manifest。
- 报销备份键：`reimbursements.json`（恢复只读它）、`reimbursements-manifest.json`、`backups/reimbursements-<stamp>.json`；前缀来自 `record_settings`。
- 恢复 = 下载 latest → 事务替换本地全部行，**无回退**。
- 设置页保存：IMAP 先真实登录成功再写密钥库；OSS 先写 1 字节 `.oss-probe` 再删，成功才保存；Secret/授权码只进加密存储，日志只打 maskEmail / endpoint / bucket / keyId。

## 隐私与密钥
- 授权码/OSS Secret 只存 DataStore + Tink（AEAD，密钥集由 Android Keystore 包裹；EncryptedSharedPreferences 已废弃，不再新增），日志用 maskSecret / maskEmail。
- 邮件方向只连 imap.qq.com:993，不使用明文传输。

## 修改规则
- 改金额解析、日期筛选、Excel 导出、OSS 签名逻辑前，必须先让对应测试通过。
- 工作记录/报销的云端备份与恢复是阻塞 `HttpURLConnection`，ViewModel 里必须 `withContext(ioDispatcher)`；不要在主线程序列化或联网。
- 发票管理模块的金额裁决（三层裁决、CMap 印证）不要“优化”逻辑，先跑回归样本。
- 改分组规则先改 `InvoiceGrouperTest`（14 例）并跑通；规则以本文件为准，代码与文档不一致时先停下确认，不许自行扩类型。
- OFD/XML 字段只经 `InvoiceMetadataReader` 读。**OFD/XML 优先、PDF 兜底**：OFD/XML 读到的字段不覆盖，为 null 的才用 PDF 补（号码：文件名 → PDF 唯一 20 位；金额：大写为主、数字印证；日期：开票日期；销售方：PDF 名称）。类型 1 与纯视觉 OFD 的五字段全部从 PDF 取，PDF 也取不到则 null，不猜。
- 12306 新版只有 PDF 时，PDF `/EmbeddedFiles` 里的 `rai_issuer_*.xml` 交给同一 `InvoiceMetadataReader.readEmbeddedXml`；优先级 OFD/XML → PDF 内嵌 XML → PDF 文本，内嵌 XML 只补 null。只认 `rai_issuer_*.xml`，多个候选不猜；XML 不可读时回落 PDF 文本。
- 数电票判定只看 `InvoiceFallback.isDigitalInvoice`：`parsedFrom != null` 且销售方不是 `12306` 且 OFD/XML 真的给出号码或价税合计。**纯视觉 OFD**（只有 `OFD.xml` + `Content.xml` + 图片）读出来全 null，必须按类型 1 走 PDF，否则五字段全空且项目会被误套餐饮兜底（2026-11-29 滴滴样本）。
- `project` 兜底（三层）：PDF 明细栏取 `*分类*品名` 优先（明细名可跨**一个**空行续行，分栏版式会在中间插空行；连续两个空行视为结束；明细名的分类段必须含汉字，密码区密文不当作明细名）；数电票 OFD/XML 无「项目名称」语义字段且 PDF 取不到时，用 `*生产生活服务*餐饮费`；**非数电票**若销售方或文件名命中 `CateringKeywords`（餐饮/餐费/食品/外卖/配送），同样用该固定值兜底，否则保持 null。`CateringKeywords` 是唯一词表，`ReimbursementCategory.DINING_KEYWORDS` 直接引用它。同名不视为重复，报销模块可手动改备注区分。
- 未识别字段日志：只在**打包流程结束时**写 `files/logs/未识别字段-YYYYMMDD-HHmmss.csv`（UTF-8 BOM + CRLF + RFC 4180 转义），保留最近 10 份；扫描后不写中间态。列固定为 `文件名,邮件标题,邮件日期,未识别字段,处理方法`，处理方法是「手动补全 / 已放弃 / 仍缺失 / 未打包」之一。缺失字段必须用**扫描结束时**的快照（打包后已被补全），不要事后重算。邮件标题/日期来自 `InvoicePreview.mailSubject` / `mailDate`，只在 `downloadAttachments` 回填（reuse 分支也要 copy 回填）。日志**自动落盘**，写成功后发票首页弹 Snackbar「发现 N 张发票共 M 个字段未识别，日志已保存」，点「查看」用 FileProvider + `ACTION_VIEW`（`text/csv`）直接打开；无 CSV 查看器时退化为系统分享。导出仍是可选操作，走 `ShareCoordinator`（`text/csv`），不导出也保留在私有目录。
- PDF 文本只经 `PdfTextExtractor` 提取；提取层不做归一化（NUL、全角、`¥` 原样保留），归一化与金额裁决只在 `InvoiceSummaryParser`。
- `invoiceNumber`：有 OFD/XML 号码就以它为准；OFD/XML 没给号码（含纯视觉 OFD、类型 1）走 `InvoiceNumberParser`，优先级为**文件名 20 位数字 → 文件名 12 位发票代码+8 位号码 → PDF 全文唯一的 20 位数字 → PDF 旧版 12+8 → null**。多个不同 20 位数字一律不猜（文件名多个就退到 PDF，PDF 也多个就留 null 并写 warning）。数电票只认**连续** 20 位数字，不把被空格/NUL 分开的数字拼起来；旧版发票的 12 位代码与 8 位号码之间只允许 `_`/`-`/空白，按顺序拼成 20 位，仍只在唯一时采信。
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
- ZIP 命名：金额全有 → `发票-共N张-<合计>.zip`，任一为 null → `发票-共N张.zip`；N **只数 PDF**；合计按分累加后 /100、固定两位小数；**绝不写部分和**。打包约束：总大小 >512MB 拒绝、单条目 >40MB 跳过并提示、流式写入、取消/失败删 `.part`、写完探测头 `PK\x03\x04` 与尾 `PK\x05\x06`、条目名直接用 PDF 原始文件名（不建子目录），跨票同名第二个起加 ` (2)`、` (3)` 后缀。

## 项目导航
- 设计原因见 [README.md](README.md)；工作记录字段与筛选见 README §4.10，报销统计见 §4.11，构建与签名见 §5。
- 报销统计的身份键：发票号码优先，空则回退规范化文件名。
- 历史 Flutter 版取舍见 Git 历史，不在当前工程内。

## 当前架构

### 分层（`app/src/main/kotlin/com/example/assistant/`）

| 包 | 职责 |
|---|---|
| `MainActivity` / `Navigation.kt` | 入口；Navigation3，`NavKey` 为 `@Serializable data object`（`Main`、`Settings`、`ExportTemplates`） |
| `ui/main`, `ui/invoice`, `ui/reimbursement`, `ui/records`, `ui/camera`, `ui/settings` | Compose 页面 + ViewModel；**无 DI 框架**，ViewModel 用 `from(context)` 手工装配 |
| `ui/components` | 共享组件：`AppScaffold` / `FilterCard` / `BatchToolbar` / `ListHeader` / `RecordRow` / `DataTable` / `TotalBar` / `AppDialogs` / `DatePickers` / `MonthCalendar` / `CloudBackupDialog` / `ButtonIcon` |
| `mail/` | `InvoiceScanner` 编排：IMAP 连接、取邮件、下载、调用各解析器、临时文件生命周期 |
| `invoice/` | 纯 Kotlin 领域层（可 JVM 直测）：分组、元数据（OFD/XML + PDF 内嵌 XML）、PDF 文本、金额/号码裁决、补全、打包、餐饮词表、未识别字段日志 |
| `reimbursement/` | 报销领域层（纯 Kotlin）：记录模型、种类关键词、按 key 去重导入、导出 |
| `records/` | 工作记录领域层（纯 Kotlin）：记录模型、筛选/合计、候选、导入、导出与模板 |
| `camera/` | 现场拍照：`WatermarkSettings`（DataStore `camera_settings`）、`WatermarkLayout`（九宫格）、`WatermarkPainter`（Bitmap 合成 + EXIF 摆正）、`LocationProvider`（LocationManager） |
| `export/` | 通用 OOXML（`.xlsx`）写入器 |
| `backup/` | OSS V1 签名、Http 客户端、探针、两套备份服务 |
| `security/` | DataStore + Tink 凭据存储、`LogMask` 脱敏 |
| `data/` | 报销 Room（`assistant.db`）、工作记录 Room（`workbench.db`）、共享 `record_settings` |

### 发票主链路（`InvoiceReviewViewModel.start()`）

`fetchRecentMessages`（取 UID）→ `uidFetchMessages`（头部/附件 → `InvoicePreview`，`stableId` = PDF SHA-256 前 16）→ `downloadAttachments`（**每 5 个 UID 一批** `BODY.PEEK[]`，批内失败降级逐 UID 重试；落 `files/invoices/<stableId>/` + `index.json`）→ `groupAttachments`（`InvoiceGrouper`）→ `parseMetadata`（`InvoiceMetadataReader`，OFD/XML）→ `parsePdf`（`PdfTextExtractor` → `InvoiceSummaryParser` 金额/日期/项目 + `InvoiceNumberParser` 类型 1 号码）→ `InvoiceEditSession`（五字段逐张补全）→ `InvoiceBundler`（`BundlePlan` 命名 + 流式 ZIP 到 `files/archives/`）。

关键契约：`InvoicePreview` 定义字段与 `reimbursementKey()`（`no:` → `hash:` → `fn:`）；`InvoiceFieldPriority` 写明各字段的 OFD/XML 与 PDF 优先级。**字段只经 `InvoiceMetadataReader`（OFD/XML）与 `PdfTextExtractor`/`InvoiceSummaryParser`（PDF）读写，不要在别处另开解析。**

## 发票附件分组规则（已定，不要自行扩展）
实现：`invoice/InvoiceGrouper.kt`。`warnings` 记需要人看一眼的异常（丢弃、混排、哈希重复），`infos` 记按规则正常忽略的冗余，两者都不产票。

- **类型 1 `PDF_ONLY`**：一个或多个 PDF，无 OFD/XML、无 ZIP。每个 PDF 算一张发票，`parsedFrom` 为 null。
- **类型 2 `PDF_WITH_OFD`**：一个 PDF + 一个或多个 OFD/XML。合并为一张发票，`parsedFrom` 二选一（OFD 优先，XML 兜底，多个时取第一个），多余元数据记 info。
- **类型 3 `ZIP_WITH_PDF`**：一个或多个 ZIP，每个 ZIP 内分别判定：
  - 恰好一个 PDF + 一个或多个 OFD/XML → 算一张发票，`parsedFrom` 二选一，多余元数据记 info。
  - 只有 XML 无 PDF → 丢弃该 ZIP 并记 warning。
  - 只有 PDF 无 OFD/XML → 解压后按类型 1 处理，`parsedFrom` 为 null。
  - 多个 PDF（无论有无 OFD/XML）→ 解压后按类型 1 处理，每个 PDF 算一张发票；有 OFD/XML 时记 info 说明未采用。
- **顶层 PDF 与 ZIP 混排**：不跳过，各按各的类型处理；混排本身记 warning。
- **顶层 XML 无对应 PDF** → 忽略并记 info，不是 warning。
- **不存在「其他组合」分支**：ZIP 内多个 PDF、顶层混排都按上面降级处理，不再整体跳过。
- **容器边界**：ZIP 内没有 .pdf/.ofd/.xml、ZIP 损坏或加密 → 记 warning 并原样保留该 ZIP，不产票、不猜内容；ZIP 内条目同名 → 只取第一份并记 warning。
- `stableId` 和 `contentHash` 统一用分享原件 PDF 的 SHA-256 前 16 位；同批哈希重复只保留一份并记 warning，不静默丢。

## 附件名解码
- 取附件名前必须先过 `AttachmentFileName.decode`：折行归一（CRLF + 缩进 → 单空格）→ `MimeUtility.decodeText` → trim。
- 不解码时 RFC 2047 编码名会取到 `pdf?=` 或空串，整封邮件的附件被静默丢弃（曾漏 3 封 4 张票）。
- 扩展名统一走 `AttachmentFileName.extension`，不要再手写 `substringAfterLast('.')`。
- 回归样例见 `AttachmentFileNameTest`。

## 报销统计导入规则（第十二轮定稿）
- 身份键只取 `InvoicePreview.reimbursementKey()`（`no:` → `hash:` → `fn:`）；同 key **只保留第一条**，不合并字段。号码为空或「未识别」时 `invoiceNumber` 存 null，key 仍按上面的顺序兜底。
- `category` 只在导入时由 `ReimbursementCategory.guess(project)` 产出；内置三项（交通运输/餐饮/其他）不可删，自定义项原文保留。关键词：交通优先于餐饮；`配送` 归餐饮；`服务费` 这类通用词不猜，落「其他」。
- 导入只做内存转换，不写 Room、不改 PDF/OFD/XML；日期/项目/金额读不出保持 null，不填今天、不当 0。
- Room 的 `upsertAll` **不是 REPLACE**：先查 key 是否存在，存在就跳过。种类/备注允许用户编辑，再次分享同一张票不能把用户值覆盖回解析结果。
- **唯一入口**：发票打包成功后由 `InvoiceReviewViewModel` 自动导入 `BundleResult.plan.rows`（即进入 ZIP 的行，含被跳过的大文件/缺原件条目）。不提供报销页手动导入按钮，也不导入「已扫描但没打包」的票。
- 导入失败只记日志，不影响打包与分享结果；提示文案追加「已加入报销统计 X 张」，X=0 时写「报销统计已是最新」。
- 报销页刷新：`HomeScaffold` 切到「报销统计」tab 时调 `ReimbursementViewModel.refresh()`（重读 Room + recompute，**不置 loading**）；首次加载与云端恢复仍走 `reload()`。

## 工作记录 Excel 导入规则（第二十三轮定稿）
- 只认第一行表头的内置七字段 label，精确匹配；列顺序任意、缺列按 null/默认值、多余列忽略。
- 不猜关键词、不扫前 12 行、不读模板列标题；表头一个内置 label 都没有就拒绝，不尝试“修正”。
- 替换前必须写 `records.before-import.json` 快照；替换用 `@Transaction` 清空 + 插入，失败回滚；可导入行为空时禁止清空本地。
- 合并去重：日期 + 企业 + 地点 + 类别 + 事由 + 费用 + 备注七字段完全相同视为重复并跳过，任一项不同保留；文件无 id 列，不要为了“按 id 去重”去改导出格式。
- `.xls` 与加密工作簿按 OLE 头（`D0 CF 11 E0`）拒绝，不能当普通 zip 解析。
- 导出模板的 `showTotals` 控制末行合计，**默认关闭**；导入端仍跳过旧文件里的「合计 / 共 N 条」行。

## 工程基线（2026-11-18 建立，2026-11-25 更新）
- 真机：HUAWEI E-AL00 / Android 10，IMAP 探针与全链路验证通过。
- compileSdk/targetSdk = 36，minSdk = 24，desugaring 已开启。
- 工具链：Gradle wrapper 9.3.1 / AGP 9.0.1 / Kotlin 2.3.20 / KSP 2.3.14 / JDK 17 toolchain；Compose BOM 2026.03.01；`android` CLI 1.1.x 已在 PATH。
- 依赖：Room 2.8.5、DataStore 1.3.0、Tink 1.24.0、kotlinx-serialization-json、Angus Mail 2.0.5、PDFBox-Android 2.0.27.0、Navigation3 1.0.1、core-splashscreen；图标只用 `material-icons-core`。
- 凭据：DataStore + Tink，密钥集由 Android Keystore 包裹；BuildConfig 不含 IMAP/微信字段，`local.properties` 只有 `sdk.dir`。
- release：`isMinifyEnabled` + `isShrinkResources`；`proguard-rules.pro` 必须 keep `jakarta.mail.**` / `jakarta.activation.**` / `org.eclipse.angus.mail.**` —— Provider 表按类名字符串反射加载，被 R8 改名后 **release 包在 `Session.getStore("imaps")` 直接失败，debug 看不出**。

## 常用命令

```bash
# JVM 单测（全量，当前 56 个测试类 / 360 个 @Test / 3 个 @Ignore）
./gradlew testDebugUnitTest

# 单个测试类 / 单个方法
./gradlew testDebugUnitTest --tests "com.example.assistant.invoice.InvoiceGrouperTest"
./gradlew testDebugUnitTest --tests "com.example.assistant.invoice.InvoiceGrouperTest.<method>"

# Lint
./gradlew lintDebug

# 构建 debug APK + 测试 APK
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest

# 构建正式签名 release APK（读根目录 key.properties，缺失则回退 debug 签名；R8 首次约 30 分钟）
./gradlew :app:assembleRelease
# 产物 app/build/outputs/apk/release/app-release.apk

# 安装（华为真机必须亮屏解锁，否则 InstallStaging 挂起；debug APK 约 25MB、多 dex）
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

- Git Bash 传设备路径（`/sdcard/...`）前加 `MSYS_NO_PATHCONV=1`，否则被改写成 Windows 路径。
- 签名与 keystore 细节见 README §5.2；`key.properties` 与 `*.keystore` 不入库。

真机测试统一用 instrumentation，类名 + `-e <flag> true` 触发（默认 `assumeTrue` 跳过）：

```bash
MSYS_NO_PATHCONV=1 adb shell am instrument -w \
  -e class com.example.assistant.invoice.InvoiceBundleDeviceTest \
  -e assistant.bundle true -e limit 100 \
  -e from 2026-06-01 -e to 2026-07-31 \
  com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
```

| 入口 | flag | 用途 |
|---|---|---|
| `InvoiceScannerDeviceTest` | `assistant.scan` | 主链路，打印每张裁决 |
| `InvoiceBundleDeviceTest` | `assistant.bundle` | 补全 + 列表 + ZIP 全流程 |
| `CateringPdfDeviceTest` | `assistant.catering` | 读 `files/catering/` 3 张餐饮票 |
| `RegressionSampleDeviceTest` | `assistant.regression` | 582.00 / 106.00 金额回归 |
| `PdfTextDumpTest` | `assistant.pdf` | 全文 dump 到 `files/pdftext/` |
| `PdfEmbeddedDeviceTest` | `assistant.pdf.embedded` | 合成带内嵌铁路 XML 的 PDF，验证读出 `/EmbeddedFiles` 并解析五字段 |
| `InboxStructureDumpTest` | `assistant.dump` | 只读邮件/附件结构诊断 |
| `TempLifecycleDeviceTest` | `assistant.lifecycle` | beginRun/endRun/90 秒删/冷启动 prune |
| `FetchBatchBenchmarkTest` | `assistant.bench` | 单个 UID vs 每 5 个一批 FETCH 往返基准 |
| `ReimbursementKeyDeviceTest` | `assistant.reimbursement` | 34 张 key 分布 + 导入去重/种类 |
| `ReimbursementRoomDeviceTest` | `assistant.room` | 34 张导入 Room / 关库重开 / 重复导入 / 编辑保留 |
| `ReimbursementRoomSmokeTest` | `assistant.room.smoke` | 无邮箱依赖的 Room 冒烟 |
| `ReimbursementListDeviceTest` | `assistant.list` | 列表/合计 + 本年/餐饮/项目筛选 + 恢复展开 |
| `ReimbursementEditDeviceTest` | `assistant.edit` | 改种类/备注 → Room 两列 / 列表刷新 / 重复导入保留 |
| `ReimbursementExportDeviceTest` | `assistant.export` | 全选导出 / 文件行数表头 / openpyxl 复核 |
| `ReimbursementBackupDeviceTest` | `assistant.backup` | 三对象/manifest/恢复一致（内存 OSS） |
| `SettingsDeviceTest` | `assistant.settings` | 设置页保存 IMAP（真实登录）+ OSS 探针状态 |
| `InvoiceScanSettingsDeviceTest` | `assistant.scan.settings` | 设置页默认范围/N 驱动扫描；显式参数覆盖 |
| `InvoicePackShareDeviceTest` | `assistant.pack.share` | 扫描 → 勾选 → 补全 null → 自动打包并拉起分享 |
| `InvoicePackCancelDeviceTest` | `assistant.pack.cancel` | 补全中取消打包 → 回 Idle、列表保留、无 .part |
| `InvoiceScanCancelDeviceTest` | `assistant.scan.cancel` | 扫描中取消 → 立即 Idle、无残留发票 |
| `OssHeaderDeviceTest` | `assistant.oss.headers` | 裸 socket 抓 PUT/GET/DELETE 头，校验签名（不访问公网） |
| `ReimbursementBackupRealDeviceTest` | `assistant.backup.real` | 真实 OSS 三对象 + 恢复（需先配置） |
| `WorkRecordsDeviceTest` | `assistant.records` | 录入 5 条 → 列表/合计/筛选/导出 + 关库重开 |
| `RecordsScreenUiTest` | `assistant.records.ui` | Compose 渲染：列表、合计、点行弹编辑窗 |
| `RecordsImportDeviceTest` | `assistant.records.import` | 导出 → 删本地 → 导入（替换）→ 逐字段比对 + 快照 + 乱序表头 |
| `ExportTemplatesDeviceTest` | `assistant.templates` | 新建/编辑/删除模板、模板导出、DataStore 重开 |
| `ImportedTemplateExportDeviceTest` | `assistant.templates.import` | SAF 导入保存后的模板导出 |
| `ExportTemplatesScreenUiTest` | `assistant.templates.ui` | 模板列表 → 新建 → 新增列弹窗 |

## 现场拍照（第三十七轮）
- 入口：底部第 4 个 tab。CameraX 取景/拍照，拍完后把水印烧进 JPEG；实时预览只是近似，不参与成片。
- 水印项：标题（默认「现场踏勘」，开启显示时必填）、日期（固定格式 `2026年11月30日`，默认今天，点日期框用日历选）、地点（开启显示时必填）、经纬度（`LocationManager` 自动定位，6 位小数 + 方向单位 `°E/°W`、`°N/°S`，负数换算成西经/南纬不写负号；经度在上、纬度在下，两行共用一个开关，取不到时一起隐藏，不写假坐标）。
- 布局：只有四角（左上 / 右上 / 左下 / 右下，2×2 排）、字号（按成品宽度 3.2% / 4.2% / 5.5%）、白/黑/黄、无/描边阴影/半透明底板。**不做字体族切换**（2026-11-29 确认只要字号/颜色/描边底板）。
- 排版（2026-11-30 定稿）：块宽取「最宽一行（名称 + 至少 1 字 + 内容）」与标题的较大者；标题水平居中、字号 1.2 倍、下方一条与块同宽的横线（关闭标题时横线一起消失）；其余每行名称左对齐、内容右对齐，行距 1.15 倍。几何在 `WatermarkLayout.block`，成片按它画，预览用同一套比例。
- 成品落 `files/photos/`，分享走 `ShareCoordinator`（`image/jpeg`）。**分享面板从当前 Activity 启动、不带 `FLAG_ACTIVITY_NEW_TASK`**（`share/CurrentActivity`），分享完按返回回到本 App，**自动清空成片预览、回到取景界面**；不再询问是否录入新的工作记录，**不删成品文件**（分享目标可能仍在读 URI；成品可在「拍照历史」查看）。
- 拍照历史：拍照页右上角「相册」入口（**成片预览/分享中隐藏**）打开 `CameraGalleryScreen`，页面标题「拍照历史」。只读 `files/photos/`，列 jpg/jpeg 成品，排除临时 `capture-*` 与 0 字节文件；按 `现场拍照-yyyyMMdd-HHmmss` 倒序，文件名解析失败回退 lastModified。支持缩略图、全屏查看、单张分享、单张/批量删除（二次确认后真删）；不新增权限、数据库或依赖。
- 权限：进入 tab 申请相机 + 定位；拒绝相机显示说明卡，拒绝定位只隐藏经纬度。定位权限有、但拍照时还没拿到坐标 → 提示「定位未完成，水印已省略经纬度」。

## 历史决策索引

细节、当时的真机输出与失败原因都在 `git log`；这里只留结论和仍然生效的入口。

| 轮次 | 日期 | 结论 |
|---|---|---|
| 一 | 2026-11-18 | 工程骨架 + IMAP 探针（993 隐式 TLS / 16 位授权码） |
| 二 | 2026-11-18 | 附件下载（会话选中/重连/退避/复用/净化）、分组、PDF 哈希去重 |
| 三 | 2026-11-19 | 附件名 RFC 2047 解码；漏掉的 3 封 4 张票恢复，31 → 35 张 |
| 四 | 2026-11-19 | OFD/XML 字段解析：铁路 `rai:*`、数电 `CustomData` + `ObjectRef` |
| 五 | 2026-11-19 | PDFBox 文本提取；提取层不归一化；票面文本是内容流顺序，取值靠形态匹配 |
| 六 | 2026-11-19 | `InvoiceSummaryParser` 金额三层裁决与开票日期定稿 |
| 七 | 2026-11-19 | CMap 读数（`PdfText.variants`，必须同字体自证）；回归样本入库 |
| 八 | 2026-11-19 | 类型 1 号码：文件名 20 位 → PDF 唯一 20 位 → null |
| 九 | 2026-11-19 | 五字段补全、`InvoiceBundler`、512MB/40MB/头尾探测 |
| 十 | 2026-11-19 | 分享层；当时微信 SDK + 25MB 判断（第三十一轮已删） |
| 十一 | 2026-11-20 | 下载改 5 UID 一批（QQ 约每 60 秒关 folder）；90 秒删 ZIP |
| 十二 | 2026-11-20 | 报销数据模型 + `reimbursementKey()` + 种类关键词 |
| 十三 | 2026-11-20 | 报销 Room：`upsertAll` 存在即跳过（不覆盖用户编辑） |
| 十四 | 2026-11-20 | 报销只读列表、筛选、`HomeScaffold` 三 tab |
| 十五 | 2026-11-20 | 报销编辑只 UPDATE 种类/备注两列 |
| 十六 | 2026-11-20 | `XlsxWriter`（首份 OOXML）+ 批量选择/导出/删除 |
| 十七 | 2026-11-21 | 报销 OSS 备份：三对象 + manifest 20 份轮转 |
| 十八 | 2026-11-21 | 设置页 + 真实 OSS；DELETE 空 Content-Type 修复（`OssHeaderDeviceTest`） |
| 十九 | 2026-11-21 | 工作记录模块（七内置字段、`workbench.db`、筛选/导出） |
| 二十 | 2026-11-21 | 工作记录 OSS 备份 + 批量选择 |
| 二十一 | 2026-11-21 | 导出模板编辑器（`ExportTemplate` / `record_export_templates`） |
| 二十二 | 2026-11-21 | 从 Excel 建模板草稿；导出改走系统分享 |
| 二十三 | 2026-11-21 | 工作记录 Excel 导入（替换快照 / 合并去重 / OLE 拒绝） |
| 二十四 | 2026-11-21 | 收尾验证：45 附件 / 35 张是区间基线；全收件箱 73 封 / 89 张 |
| 二十五 | 2026-11-22 | 扫描范围与 N 落 DataStore（`invoice_scan_range` / `invoice_scan_limit`） |
| 二十六 | 2026-11-22 | 发票首页三卡 + 状态机收敛为 Idle/Scanning/Editing/Packing/Failed |
| 二十七 | 2026-11-22 | 整页单层 `LazyColumn`；取消打包；列表结果常驻 |
| 二十八 | 2026-11-22 | UI 统一：`AppScaffold` / `RecordRow` / `AppEditDialog` / `Dimens` / `Shapes` |
| 二十九 | 2026-11-22 | 筛选卡收口、记录底栏、底栏图标 |
| 三十 | 2026-11-22 | 删 `material-icons-extended`；release 开 R8 + 资源压缩 |
| 三十一 | 2026-11-22 | 取消报销 Excel 导入 / 自定义字段 / 微信 SDK |
| 三十二 | 2026-11-23 | 打包成功自动导入报销统计（唯一入口） |
| 三十三 | 2026-11-24 | R8 keep Jakarta/Angus Mail（release IMAP 修复）、图标/启动页、`DataTable` 列式化、ZIP 平铺 |
| 三十四 | 2026-11-25 | 日期选择器重做（`AppDatePickerDialog` / `AppDateRangePickerDialog`）、记录第一行操作区、报销导出 |
| 三十五 | 2026-11-25 | `AppMonthCalendar`（M3 星期栏在多字标签下裁成「星」）、导出不再提示条数、`CloudBackupDialog` |
| 三十六 | 2026-11-27 | 餐饮票项目兜底（`CateringKeywords` 与报销种类共用词表）、未识别字段 CSV 日志 + 可选导出、地点列 100→112dp |
| 三十七 | 2026-11-29 | 现场拍照（CameraX + 水印四角/字号/颜色/底板；分享后询问录入工作记录，企业名取水印地点）；未识别字段日志自动保存 + 点「查看」打开 CSV；明细名跨空行续行（邮件1 项目补全） |
| 四十 | 2026-12-02 | 旧版发票 12+8 号码、空格日期、密码区项目过滤；记录备份切 IO；拍照分享后不再询问录入；模板合计行开关（默认关闭） |
| 四十一 | 2026-12-02 | 12306 新版仅 PDF：读取 `/EmbeddedFiles` 内嵌 `rai_issuer_*.xml`，补齐销售方/项目/出行日期/金额 |
| 四十二 | 2026-12-03 | 拍照历史：相册入口、缩略图、全屏查看、单张分享、单张/批量删除；只读 files/photos 成品 |
| 四十三 | 2026-12-03 | 分享结束后由 ON_PAUSE→ON_RESUME 清空成片预览、回到取景；成品文件保留 |
