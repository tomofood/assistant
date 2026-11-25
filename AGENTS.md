# Agent 约束 — 工作助手 Android 原生版

## 功能范围（已取消，不要实现）
- 报销统计的 Excel 导入：从未实现，也不再实现；不要新增导入入口、解析器或相关测试。
- 工作记录的「自定义字段」：功能已取消。`WorkRecord.extras` / `WorkRecordEntity.extras` / `RecordFieldDefinition.builtIn` 只为兼容旧备份与旧数据库保留，**不要**新增字段定义 UI、编辑入口或写入逻辑。
- 微信 OpenSDK / AppID：不再接入微信 SDK，不读取也不配置 `wechat.appId`；分享只走系统分享面板（`Intent.ACTION_SEND`），微信由用户在系统面板里自行选择。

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
- ZIP 命名：金额全有 → `发票-共N张-<合计>.zip`，任一为 null → `发票-共N张.zip`；N **只数 PDF**；合计按分累加后 /100、固定两位小数；**绝不写部分和**。打包约束：总大小 >512MB 拒绝、单条目 >40MB 跳过并提示、流式写入、取消/失败删 `.part`、写完探测头 `PK\x03\x04` 与尾 `PK\x05\x06`、条目名直接用 PDF 原始文件名（不建子目录），跨票同名第二个起加 ` (2)`、` (3)` 后缀。
- 遇到不确定的 Android API，先用 `android docs` 查询，不要猜。

## 项目导航
- 完整设计原因见 README.md（Android 原生版；历史 Flutter 取舍见 Git 历史）。
- 工作记录模块的字段与筛选逻辑见 README §4.10。
- 报销统计的身份键：发票号码优先，空则回退规范化文件名。

## 工程基线（2026-11-18 建立，2026-11-20 更新）
- 项目骨架已搭好，真机（HUAWEI ELE-AL00, Android 10）IMAP 探针验证通过。
- compileSdk/targetSdk = 36，minSdk = 24，desugaring 已开启。
- 构建工具链：Gradle wrapper 9.3.1 / AGP 9.0.1 / Kotlin 2.3.20 / JDK 17 toolchain；Compose BOM 2026.03.01；`android` CLI 已在 PATH 中（1.1.x）。
- 依赖已引入：Room、DataStore、Tink、serialization-json、Angus Mail 2.0.5、desugar。
- 测试骨架 5 个文件、15 个用例，全部 @Ignore，等业务实现后启用；凭据 4 个、发票/下载/取消/重试 31 个 JVM 单测已启用；`InvoiceScannerDeviceTest` 为手动真机全流程入口（默认跳过），`InboxStructureDumpTest` 为只读结构诊断（`-e assistant.dump true` 才跑，不下载、不落盘、不改已读）。
- 凭据存储已落 DataStore + Tink：IMAP 授权码密文存 Preferences DataStore，密钥集由 Android Keystore 包裹；扫描器只从加密存储读取。
- debug BuildConfig 已不再注入 IMAP 凭据，一次性迁移代码已删除；BuildConfig 不再含 IMAP 字段；local.properties 的 imap.user / imap.authCode 已删除。
- Angus Mail 已验证：Android 10 上 SSL 993 登录、BODY.PEEK 取头部正常，无 java.awt 崩溃。

## 常用命令

```bash
# JVM 单测（全量，当前 49 套件 / 302 例，8 例 @Ignore，实际执行 294 例）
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

# 安装（华为真机必须亮屏解锁，否则 InstallStaging 挂起；APK 约 25MB、多 dex）
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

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
| `InboxStructureDumpTest` | `assistant.dump` | 只读邮件/附件结构诊断 |
| `TempLifecycleDeviceTest` | `assistant.lifecycle` | beginRun/endRun/90 秒删/冷启动 prune |
| `FetchBatchBenchmarkTest` | `assistant.bench` | 单个 UID vs 每 5 个一批 FETCH 往返基准 |
| `ReimbursementKeyDeviceTest` | `assistant.reimbursement` | 34 张 key 分布 + 导入去重/种类 |
| `ReimbursementRoomDeviceTest` | `assistant.room` | 34 张导入 Room / 关库重开 / 重复导入 / 编辑保留 |
| `ReimbursementRoomSmokeTest` | `assistant.room.smoke` | 无邮箱依赖的 Room 冒烟（需设备/模拟器） |
| `ReimbursementListDeviceTest` | `assistant.list` | 34 条列表/合计 + 本年/餐饮/项目筛选 + 恢复展开 |
| `ReimbursementEditDeviceTest` | `assistant.edit` | 改种类/备注 → Room 两列 / 列表刷新 / 重复导入保留 |
| `ReimbursementExportDeviceTest` | `assistant.export` | 34 条全选导出 / 文件行数表头 / openpyxl 复核 |
| `ReimbursementBackupDeviceTest` | `assistant.backup` | 34 条三对象/manifest/恢复一致（内存 OSS） |
| `SettingsDeviceTest` | `assistant.settings` | 设置页保存 IMAP（真实登录）+ OSS 探针状态 |
| `InvoiceScanSettingsDeviceTest` | `assistant.scan.settings` | 设置页默认范围/N 驱动扫描；显式参数覆盖；近 7 天、起止日期、最近 50 封 |
| `InvoicePackShareDeviceTest` | `assistant.pack.share` | 扫描 35 张 → 勾选 2 张 → 补全 null → 自动打包并拉起分享 → 提示 |
| `InvoicePackCancelDeviceTest` | `assistant.pack.cancel` | 补全中取消打包 → 回 Idle、列表保留、无 .part |
| `InvoiceScanCancelDeviceTest` | `assistant.scan.cancel` | 扫描中取消 → 立即 Idle、无残留发票 |
| `OssHeaderDeviceTest` | `assistant.oss.headers` | 裸 socket 抓 PUT/GET/DELETE 头，校验签名 = 线上收到的头（不访问公网） |
| `ReimbursementBackupRealDeviceTest` | `assistant.backup.real` | 真实 OSS 三对象 + 34 条恢复（需先配置） |
| `WorkRecordsDeviceTest` | `assistant.records` | 录入 5 条 → 列表/合计/筛选/导出 + 关库重开 |
| `RecordsScreenUiTest` | `assistant.records.ui` | Compose 渲染：列表、合计、点行弹编辑窗 |
| `ExportTemplatesDeviceTest` | `assistant.templates` | 新建/编辑/删除模板、模板导出、DataStore 重开 |
| `ImportedTemplateExportDeviceTest` | `assistant.templates.import` | SAF 导入保存后的模板导出 5 条 |
| `ExportTemplatesScreenUiTest` | `assistant.templates.ui` | 模板列表 → 新建 → 新增列弹窗 |
| `RecordsImportDeviceTest` | `assistant.records.import` | 导出 5 条 → 删本地 → 导入（替换）→ 逐字段比对 + 快照 + 乱序表头 + 非工作记录报错 |

- Git Bash 传设备路径（`/sdcard/...`）前加 `MSYS_NO_PATHCONV=1`，否则被改写成 Windows 路径。
- `local.properties` 只存 `sdk.dir`，不入库。
- `android` CLI 已在 PATH 中（1.1.x），SDK/模拟器/部署类操作优先用它。

## 架构总览

### 分层（`app/src/main/kotlin/com/example/assistant/`）

| 包 | 职责 |
|---|---|
| `MainActivity` / `Navigation.kt` | 入口；Navigation3，`NavKey` 为 `@Serializable data object`（`Main`、`InvoiceReview`） |
| `ui/main`, `ui/invoice`, `ui/reimbursement`, `ui/records` | Compose 页面 + ViewModel；**无 DI 框架**，ViewModel 用 `from(context)` 手工装配 |
| `ui/components` | 共享列表组件：`FilterCard` / `BatchToolbar` / `ListHeader` / `TotalBar` |
| `mail/` | `InvoiceScanner` 编排层 —— IMAP 连接、取邮件、下载、调用各解析器 |
| `invoice/` | 纯 Kotlin 领域层（无 Android 依赖，可 JVM 单测）：分组、元数据、PDF 文本、金额/号码裁决、补全、打包 |
| `reimbursement/` | 报销统计领域层（纯 Kotlin）：记录模型、种类关键词、按 key 去重导入 |
| `records/` | 工作记录领域层（纯 Kotlin）：记录模型、筛选/合计、下拉候选、Excel 导出 |
| `security/` | DataStore + Tink 凭据存储、`LogMask` 脱敏 |
| `data/` | `DataRepository` 仅占位；`data/reimbursement/` 是报销 Room（assistant.db）；`data/records/` 是工作记录 Room（workbench.db）；`data/settings/` 是共享 OSS 配置（record_settings） |

### 发票主链路（`InvoiceReviewViewModel.start()`）

`fetchRecentMessages`（取 UID）→ `uidFetchMessages`（头部/附件 → `InvoicePreview`，`stableId` = PDF SHA-256 前 16）→ `downloadAttachments`（落 `files/invoices/<stableId>/` + `index.json`）→ `groupAttachments`（`InvoiceGrouper`，三类型）→ `parseMetadata`（`InvoiceMetadataReader`，OFD/XML）→ `parsePdf`（`PdfTextExtractor` → `InvoiceSummaryParser` 金额/日期/项目 + `InvoiceNumberParser` 类型 1 号码）→ `InvoiceEditSession`（五字段逐张补全）→ `InvoiceBundler`（`BundlePlan` 命名 + 流式 ZIP 到 `files/archives/`）。

关键契约：`InvoicePreview` 定义字段与 `reimbursementKey()`（`no:` → `hash:` → `fn:`）；`InvoiceFieldPriority` 写明各字段的 OFD/XML 与 PDF 优先级。**字段只经 `InvoiceMetadataReader`（OFD/XML）与 `PdfTextExtractor`/`InvoiceSummaryParser`（PDF）读写，不要在别处另开解析。**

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

## 报销统计导入规则（第十二轮定稿）

- 身份键只取 `InvoicePreview.reimbursementKey()`（`no:` → `hash:` → `fn:`）；同 key **只保留第一条**，不合并字段。
- 号码为空或「未识别」时 `invoiceNumber` 存 null；key 仍按上面的顺序兜底。
- `category` 只在导入时由 `ReimbursementCategory.guess(project)` 产出；内置三项（交通运输/餐饮/其他）不可删，自定义项原文保留。
- 关键词：交通优先于餐饮；`配送` 归餐饮；`服务费` 这类通用词不猜，落「其他」。
- 导入只做内存转换，不写 Room、不改 PDF/OFD/XML；日期/项目/金额读不出保持 null，不填今天、不当 0。
- Room 的 `upsertAll` **不是 REPLACE**：先查 key 是否存在，存在就跳过。种类/备注允许用户编辑，再次分享同一张票不能把用户值覆盖回解析结果。
- **唯一入口**：发票打包成功后由 `InvoiceReviewViewModel` 自动导入 `BundleResult.plan.rows`（即进入 ZIP 的行，含被跳过的大文件/缺原件条目）。不提供报销页手动导入按钮，也不导入「已扫描但没打包」的票。
- 导入失败只记日志，不影响打包与分享结果；提示文案追加「已加入报销统计 X 张」，X=0 时写「报销统计已是最新」。
- 报销页刷新：`HomeScaffold` 切到「报销统计」tab 时调 `ReimbursementViewModel.refresh()`（重读 Room + recompute，**不置 loading**）；首次加载与云端恢复仍走 `reload()`。

## 工作记录 Excel 导入规则（第二十三轮定稿）

- 只认第一行表头的内置七字段 label，精确匹配；不改列顺序也能导，缺列按 null/默认值，多余列忽略。
- 不猜关键词、不扫前 12 行、不读模板列标题；表头一个内置 label 都没有就拒绝，不尝试“修正”。
- 替换前必须写 `records.before-import.json` 快照；替换用 `@Transaction` 清空 + 插入，失败回滚；可导入行为空时禁止清空本地。
- 合并去重：日期 + 企业 + 地点 + 类别 + 事由 + 费用 + 备注七字段完全相同视为重复并跳过，任一项不同保留；文件无 id 列，不要为了“按 id 去重”去改导出格式。
- `.xls` 与加密工作簿按 OLE 头（`D0 CF 11 E0`）拒绝，不能当普通 zip 解析。

## 历史进度（UI 第一轮：发票 tab + 共享组件；最新布局见第二十六轮）

- 发票 tab 重做：`MainScreen` 改为「扫描状态卡 + 发票简表 + 扫描新发票」，删掉 `Hello Android !`、`Greeting`、`TODO`、`MainScreenViewModel`、`DataRepository`。
  - 状态：未扫描 / 扫描中（阶段）/ 已扫描 N 张（补全中、待打包）/ 最近打包完成（文件名·张数·大小）/ 扫描未完成。
  - 简表：日期（88dp）/ 项目 / 金额（88dp），复用 `ListHeader` + `TotalBar`，空态「还没有扫描记录，点击扫描」。
- 状态共享：`InvoiceReviewViewModel` 提到 `MainNavigation`，`HomeScaffold → MainScreen` 与 `InvoiceReview` 路由共用同一个实例；新增只读 `scanned: StateFlow<List<InvoicePreview>>`（扫描完成、进入 Preview、reset 时更新），不改扫描/补全/打包规则。
- 共享组件（`ui/components/`）：`FilterCard`（头部 + AnimatedVisibility，内容由调用方传入）、`BatchToolbar`、`ListHeader`（中间列/金额列可参数化）、`TotalBar`（右侧状态文本+颜色可参数化）。报销与工作记录已改用；筛选字段本身仍是各页私有（`ReimbursementFilterFields` / `RecordFilterFields`）。
- 验证：JVM **47 套件 / 289 例**（8 @Ignore，281 执行，0 失败；删掉了 2 个模板占位用例）；真机 `MainScreenTest` 2 例、`RecordsScreenUiTest` 1 例通过；报销页实拍 34 行/合计 ¥2554.80 与重构前一致。
- 已知问题（未改）：`ReimbursementListDeviceTest` 的 `state.first { !it.loading }` 会读到 `loading=false` 但 `visible` 尚未计算的中间态（`ReimbursementViewModel.reload` 先置 loading=false，再 `recompute()`），测试偶发/稳定报 0 行；与本次 UI 重构无关，待后续把 loading=false 与 visible 合并到同一次 update。
- 本轮不做：AppBar 统一、设计 token、列表行/弹窗/按钮样式统一、图标替换。

### 第三十五轮：月历星期栏、报销导出提示、云备份弹窗（2026-11-25）

- **星期栏全部显示「星」**：M3 1.4.0 的 `DatePicker` 星期标签取 `CalendarModel.getWeekdayNames()` 的 `NARROW_STANDALONE`，Android 中文环境给出「星期日」这类多字标签，窄屏/大字号下被裁成同一个「星」；组件没有公开参数可替换文案。
  - 新增 `ui/components/MonthCalendar.kt`：`AppMonthCalendar` 自绘月历（`« ‹ 2026年11月 › »` 切换年/月、固定单字 `日 一 二 三 四 五 六`、6×7 网格、选中实心圆、今天描边），`monthCellDates(YearMonth, firstDayOfWeek)` 为纯函数（42 格、前后补 null，默认周日为首）。
  - `DatePickers.kt` 的 `AppDatePickerDialog` / `AppDateRangePickerDialog` 都改用 `AppMonthCalendar`，删除 `rememberDatePickerState` 与 UTC 毫秒/日期互转；两个弹窗的头部、端点选择、取消/确定逻辑不变。
- **报销导出不再提示条数**：`ReimbursementViewModel.export()` 成功后只清空 `actionMessage` 并拉起分享（与工作记录一致），只有分享失败才写「分享失败：原因（文件：x.xlsx）」；删除只为此服务的 `formatSize`。
- **云备份弹窗**：新增 `ui/components/CloudBackupDialog.kt`，报销统计与工作记录共用；删除「备份写 …json / 快照 / manifest」说明，底部一行三按钮 `从云端恢复 / 关闭 / 立即备份`（未配置 OSS 时只留「关闭」），正文只保留本地条数与处理中/结果提示。
- 测试：JVM **50 套件 / 306 例**（8 @Ignore，298 执行，0 失败）；新增 `MonthCalendarTest` 4 例；`ReimbursementViewModelTest` 两处导出断言改为 `assertNull(actionMessage)`；`ReimbursementExportDeviceTest` 改为等 `!exporting` 再校验文件。顺手补 4 个 androidTest（RecordsBatch/RecordsImport/RecordsScreenUi/WorkRecords）缺失的 `shareCoordinator` 参数——第三十三轮加参后未同步，`:app:assembleDebugAndroidTest` 一直编译失败。
- 产物：`app/build/outputs/apk/debug/app-debug.apk`、`app/build/outputs/apk/release/app-release.apk`（8,395,851 字节）。

### 第三十四轮：日期选择器重做、第一行操作区、报销导出（2026-11-25）

- **日期选择器重做**：删除 `ui/components/DateRangePickerDialog.kt` 与记录/报销两页各自的 `RangePickerDialog`——三份都是 `DateRangePicker` + 写死 `height(520.dp)` 塞进 `DatePickerDialog`，手机宽度下右侧月份被裁切。
  - 新增 `ui/components/DatePickers.kt`：`AppDatePickerDialog`（大圆角卡 + 单月 `DatePicker`，隐藏 M3 自带 title/headline、关闭模式切换，头部显示标题与已选日期）与 `AppDateRangePickerDialog`（全屏 `Surface` + `safeDrawing` 内边距，单月日历 + 「开始 / 结束」两个端点，选中端点高亮；点日期写入当前端点并自动保证开始 ≤ 结束；底部摘要 + 取消 / 确定）。
  - 替换点：设置页扫描范围、工作记录筛选、报销筛选、工作记录编辑弹窗、发票补全弹窗。日期仍按 UTC 零点与 `LocalDate` 互转，筛选「两端包含 + 截到零点」规则未变。
- **工作记录第一行**：`AppScaffold` 新增 `leadingTitle`（`TopAppBar` 左对齐标题）；第一行左侧标题，右侧依次 `云备份`、`导入`、`导出`。
  - 「从 Excel 导入」改名「导入」，从「⋯」菜单提到第一行直接打开文件选择器；忙碌文案「导入中…」。
  - `导出` 从底部合计栏移到第一行（下拉仍是「导出当前筛选 / 导出模板…」）；底部只留合计与 `新增`。
- **报销统计导出**：`ReimbursementViewModel.exportVisible()` 导出当前筛选结果（表格顺序），`exportSelected()` 复用同一私有 `export()`；写盘后直接 `ShareCoordinator.share(file, XLSX_MIME, "分享报销统计")`，失败才把原因写进 `actionMessage`。
  - `shareCoordinator` 是可空构造参数（单测不注入则只导出不分享），`from()` 用 `shareCoordinator(appContext)` 装配。
  - `报销统计` 第一行改为左标题 + `云备份`、`导出`；非批量模式在筛选卡上方展示 `actionMessage`，批量模式仍由 `BatchToolbar` 展示。
- 测试：JVM **49 套件 / 302 例**（8 @Ignore，294 执行，0 失败；新增报销导出 2 例：当前筛选导出并分享、结果为空不导出不分享）。
- 产物：`app/build/outputs/apk/release/app-release.apk`，8,532,751 字节；release keystore 签名（`apksigner verify` 通过，CN=Assistant）。

### 第三十三轮：release 连接修复、图标/启动页、列表列式化（2026-11-24）

- **release 包 IMAP 连接失败（阻断）**：R8 把 `org.eclipse.angus.mail.imap.IMAPSSLStore` 改名为 `lb.c`，而 `jakarta.mail` 的 Provider 表按原始类名做 `Class.forName`，release 包在 `Session.getStore("imaps")` 就抛异常（错误文案只剩混淆后的 `h`）。`proguard-rules.pro` keep `jakarta.mail.**`、`jakarta.activation.**`、`org.eclipse.angus.mail.**` 并 `-dontwarn` 掉桌面 JDK / SASL / GraalVM 引用。`ImapCredentialValidator` 改为按异常类型给中文原因（DNS / 993 被屏蔽 / 超时 / TLS / 授权码），兜底用不参与混淆的 `message`。
- **图标**：三张错位叠放的白色票卡（最上层带折角与两条镂空金额线）落在 `#00506E` 深蓝底，全部矢量；新增 `mipmap-anydpi/` 兼容 Android 11 及以下，删除 10 个 webp。
- **启动页**：`androidx.core:core-splashscreen:1.0.1` + `Theme.App.Starting`，底色 `#F7F9FD` / 夜间 `#101416`（与 Compose background 同色），`installSplashScreen()` 在 `super.onCreate` 之前调用。
- **列表列宽**：单元格右侧留 12dp 列间距，所以列宽 = 文本宽度 + 12；日期列 100dp（可用 88dp，正好放 `2026-11-23`），企业名称 156dp（10 字）、地点 100dp（6 字）、事由 88dp（5 字）、种类 100dp（6 字）。
- **列表列式化**：新增 `ui/components/DataTable.kt`（`TableColumn` / `TableHeader` / `TableDataRow`），表头与所有行共用同一个 `ScrollState`，整行一起横滑；列宽写成 `Dimens` token（日期/金额复用 88dp）。工作记录 7 列 `日期｜企业名称｜地点｜类别｜事由｜费用｜备注`，报销统计 5 列 `日期｜项目｜种类｜金额｜备注`，**备注固定放最后**。
- **筛选卡文案**：左侧状态由「全部」改为「筛选」（有筛选仍是「筛选中」）。
- **工作记录导出接系统分享**：导出成功后直接 `ACTION_SEND`（chooser「分享工作记录」、mime = xlsx），不再显示「已导出 N 条…」，只有分享失败才提示；`ShareCoordinator.share(file, mime, chooserTitle)` 参数化，`SystemShareLauncher` 改成 `fun interface`；FileProvider 新增 `exports/` 路径。
- **工作记录编辑框**：日期 / 企业名称 / 地点 / 报告类别 / 事由 统一为 `OutlinedTextField` + 浮动标签 + 尾部箭头，高度 `heightIn(min = 56dp)` 随字号自适应（写死 56dp 会把中文下半截裁掉），只读字段走 `menuAnchor(PrimaryNotEditable)`。
- **报销编辑框**：去掉「发票文件名」；日期/项目/金额与两个输入框统一 `bodyMedium`、12dp 行距；种类改成只读下拉 `OutlinedTextField`，与备注同 56dp、同圆角。
- **设置**：删除「保存前会先登录 imap.qq.com:993 验证」「保存前会在 Bucket 写 1 字节探针并删除」两处辅文，成功文案改为「连接成功，配置已保存」。
- **ZIP 结构变更**：条目不再套 `<stableId>/` 子目录，直接平铺 PDF 文件名；跨票同名第二个起写 `名字 (2).pdf`，不会互相覆盖（`InvoiceBundler.uniqueEntryName`）。
- 测试：`ShareCoordinatorTest` 增加 chooser 标题用例；`RecordsViewModelTest` 导出用例改为断言分享被调用且无「已导出」提示；`InvoiceBundlerTest` 断言平铺与序号后缀；`SettingsViewModelTest` 文案断言同步。

### 第三十二轮：发票打包后自动导入报销统计（2026-11-23）

- 唯一入口：`InvoiceReviewViewModel` 在 `BundleOutcome.Success` 后调用 `ReimbursementRepository.importSharedInvoices(result.plan.rows)`，再走 `shareAfterPack`；**不导入**未打包的扫描结果，也不加报销页手动导入按钮。
- 依赖注入：`InvoiceReviewViewModel` 构造参数新增 `reimbursementRepository: ReimbursementRepository`，`from(context)` 用 `ReimbursementRepository.from(appContext)` 装配。
- 失败与取消：`importIntoReimbursement()` 里先看 `ReadCancellation`，已取消返回 0；导入异常只 `Log.w`，不影响打包、分享与 ZIP 保留策略；`CancellationException` 原样抛出。
- 提示：分享受理 `已打包 N 张，已加入报销统计 X 张`；X=0 → `已打包 N 张（报销统计已是最新）`；分享失败时在末尾追加原因。
- 刷新：`ReimbursementViewModel.refresh()` 重读 Room + `recompute()`，不置 `loading`；`HomeScaffold` 底栏在 `tab != item && item == REIMBURSEMENT` 时调用，切过去就能看到新行。
- 测试：`ReimbursementViewModelTest` 新增 1 例（init 2 条 → DAO 插 1 条 → `refresh()` → 3 条 / 合计 1800 / 缺失 1 / `loading` 全程 false）；`InvoicePackShareDeviceTest` 追加断言「本次 2 张的 `reimbursementKey()` 都在 Room 里」。
- 验证：JVM **49 套件 / 299 例**（8 @Ignore，291 执行，0 失败）；`:app:assembleDebug` + `:app:assembleDebugAndroidTest` 成功。

### 第三十一轮：取消三个未实现/不需要的功能（2026-11-22）

- 取消项（写进文件头「功能范围（已取消，不要实现）」）：
  - 报销统计 Excel 导入：从未实现，本轮只做范围确认，不再实现。
  - 工作记录自定义字段：删除功能承诺；`WorkRecord.extras` / `WorkRecordEntity.extras` / `RecordFieldDefinition.builtIn` 仅保留以兼容旧备份与旧库，不再提供 UI/写入。
  - 微信 OpenSDK / AppID：整条通道删除，只走系统分享面板。
- 微信清理：删除 `share/WeChatSdkGateway.kt`、`wxapi/WXEntryActivity.kt`（`wxapi/` 目录一并删除）；`ShareCoordinator` 改为 `ShareCoordinator(system: SystemShareLauncher)`，`ShareOutcome` 只留 `accepted / reason / message`；删除 `ShareChannel` 枚举、`MIN_WECHAT_SUPPORT_API`、25MB 上限判断；`shareCoordinator(context)` 只装配 `AndroidSystemShareLauncher`。
- 构建：`gradle/libs.versions.toml` 删除 `wechatSdk` 与 `wechat-sdk-android`；`app/build.gradle.kts` 删除 `localProperties/localString/wechatAppId`、`buildConfigField WECHAT_APP_ID` 与 OpenSDK 依赖；`local.properties` 清空到只剩 `sdk.dir`。
- 清单：删除 `<queries><package com.tencent.mm/></queries>` 与 `WXEntryActivity` 声明；保留 `ACTION_SEND` intent 查询与 FileProvider（`files/archives/`）。
- 设置页：`SettingsUiState.wechatAppId`、构造参数、`load()`、`from()` 与「微信」区全部删除；`BuildConfig` 引用清除。
- 测试：`ShareCoordinatorTest` 重写为系统面板 3 例（受理成功 / 拉不起 / 自定义 mime）；`ShareDeviceTest` 断言 `accepted=true`、`reason=null`；`TempLifecycleDeviceTest` 日志去掉 `channel`；`SettingsViewModelTest` / `SettingsScanSectionTest` / `SettingsDeviceTest` 去掉 AppID 相关。
- 验证：JVM **49 套件 / 298 例**（8 @Ignore，290 执行，0 失败）；`:app:assembleDebug` + `:app:assembleDebugAndroidTest` 均成功；`grep -ri wechat app/src` 0 命中。debug APK **26,027,995 字节**（第 30 轮 26,126,411，少约 96KB）。

### 第三十轮：图标瘦身、core 图标映射与 R8（2026-11-22）

- 全量排查实际引用：`CloudUpload/Checklist/AccountBalanceWallet/WorkOutline/FileDownload/Tune/Cancel/Search/Share/ReceiptLong/Add/Delete/MoreVert/ArrowBack`。
- 删除 `material-icons-extended`，只保留 `material-icons-core`。core 不支持的图标改用近似图标：ReceiptLong→AutoMirrored.List、AccountBalanceWallet→AccountBox、Work/WorkOutline→Create、CloudUpload→Refresh、FileDownload→KeyboardArrowDown、Tune→Settings、Cancel→Clear、Checklist→AutoMirrored.List；Search/Share/Add/Delete/MoreVert/ArrowBack 本来就在 core。
- release 开启 `isMinifyEnabled=true`、`isShrinkResources=true`，仍用 `proguard-android-optimize.txt`；`proguard-rules.pro` 加 `-dontwarn com.gemalto.jp2.**`（PDFBox 可选 JPX 解码器），否则 R8 报 Missing class 失败。
- 体积：debug **26,126,411 字节**（图标前 26,247,804，基本回到原值）；release `app-release-unsigned.apk` **8,456,189 字节**，用 debug keystore 签名后 **8,483,812 字节**。
- 测试：JVM **49 套件 / 303 例**（8 @Ignore，295 执行，0 失败）。release 构建成功，apksigner verify 通过；用 debug keystore 签名后覆盖安装（同签名，保留数据），真机启动正常：发票/报销/工作记录/设置四个页面均渲染，无 crash log，Room 与 Tink 读取未因 R8 崩溃。

### 第二十九轮：筛选框收口、记录底栏与第四轮图标（2026-11-22）

- 筛选卡：`清除筛选` 从展开内容移到首行，与`展开/收起`同一行；展开内容加 `heightIn(max=360.dp) + verticalScroll`，工作记录的事由选项可滚动查看。
- 工作记录：`新增` 移到列表底部，与合计同一行；`导出` 改为一个按钮 + 下拉菜单（`导出当前筛选` / `导出模板…`），放在底栏；AppBar 只留`云备份` + `⋮`（`从 Excel 导入`）。空态文案「点右上角」改为「点下方」。
- 引入 `androidx.compose.material:material-icons-extended`（BOM 定版本）。
- 底栏导航：发票 `ReceiptLong`、报销 `AccountBalanceWallet`、记录 `Work`/`WorkOutline`，选中 Filled、未选中 Outlined。
- 关键按钮图标（18dp，颜色继承 LocalContentColor）：调整 Tune、扫描邮箱 Search、取消扫描 Cancel、打包并分享 Share；云备份 CloudUpload、导出 FileDownload、新增 Add、批量选择 Checklist、删除 Delete（error tint）。
- 空态：发票 ReceiptLong、报销 AccountBalanceWallet、记录 WorkOutline，均 64dp、`onSurfaceVariant` tint；`AppScaffold` 返回改为 AutoMirrored ArrowBack。
- APK：debug 从 26,247,804 增至 32,811,299 字节（+6,563,495 字节，约 +6.26 MiB）；release 的 `isMinifyEnabled=false`，本轮未完成 release 构建，未取得体积。
- 测试：JVM **49 套件 / 303 例**（8 @Ignore，295 执行，0 失败）；解锁后真机 Compose **9 例**全部通过（MainScreen 5、InvoiceEditDialog 1、SettingsScanSection 1、RecordsScreenUi 1、ExportTemplatesScreenUi 1）。

### 第二十八轮：第三轮 UI 统一（AppBar / 列表行 / 弹窗 / token）（2026-11-22）

- 发票列表：空态去掉圆形「票」，改为两行文案（第一行「还没有扫描到发票。」）；列表头去掉右上「N 张」；批量行去掉「已选 N」，全选/全不选与开关同一行。
- 新增 `ui/components/AppScaffold`：CenterAlignedTopAppBar + surface 背景 + 可选 snackbar；标题 `maxLines=1`。发票 / 报销 / 记录 / 模板 / 设置 / 主框架 6 处全部换用，发票 tab 不再用 primaryContainer。
- 工作记录 action 收口：云备份 / 导出 / 新增 留在 AppBar，「导出模板」「从 Excel 导入」进 ⋮ 溢出菜单；标题实测单行（bounds 高 90px，不再换行）。
- 报销、工作记录、模板页从裸 Column + AppBar 改为 AppScaffold（Scaffold）容器；三 tab 顶部条与页面背景实测均为 `#F7F9FD`（247,249,253）。
- 新增共享 `ui/components/RecordRow`：勾选 + 日期 88dp + 内容 + 金额 88dp，行内边距 12/8；发票、报销、工作记录三处列表统一，工作记录备注列保持可变高度。
- 新增 `AppEditDialog`（大圆角/tonalElevation 6/16dp 内边距/12dp 字段间距）、`AppConfirmDialog`（destructive 统一）、`LoadingButton`；发票补全、报销编辑、记录编辑、模板列编辑与删除/恢复确认已换用；设置页保存按钮换 LoadingButton。
- 新增 `ui/theme/Dimens.kt`（8/12/16/24、行内边距、88dp 列宽、勾选槽）与 `ui/theme/Shapes.kt`（小 8/中 12/大 16），Theme 接入 `AppShapes`；Color.kt 补齐 background/surface/onSurface/outline 并接入明暗配色。替换 dp 字面量约 50 处。
- 修复 `ReimbursementViewModel.reload()`：records/loading 与 visible/totals 合并到同一次 `_state.update`，不再先 `loading=false` 再 `recompute()`，消除加载时闪空列表。
- 测试：JVM **49 套件 / 303 例**（8 @Ignore，295 执行，0 失败）；真机 Compose **9 例**通过（MainScreen 5、InvoiceEditDialog 1、SettingsScanSection 1、RecordsScreenUi 1、ExportTemplatesScreenUi 1）。
- 真机截图/像素：三个 tab 的 AppBar 与页面背景均为 surface `#F7F9FD`；设置页、模板页同色；工作记录标题单行；records UI 测试改为先开 ⋮ 再断言「从 Excel 导入」。
- 真机 `ReimbursementListDeviceTest` 重试通过（254 秒）：34 条、合计 255480、`list all rows=34`；首次失败是 QQ folder 60 秒关闭导致 UID 读取失败（扫描 0 张），与本次 UI 改动无关。

### 第二十七轮：列表滚动、取消打包与文案收口（2026-11-22）

- 发票首页改为整页单层 `LazyColumn`（方案 A）：筛选卡、收取卡、列表头/批量栏、每行发票、合计与打包按钮都是列表 item；列表卡用同色 `Surface` + 顶部/底部圆角保持三卡外观。
- 修复依据：旧布局真机实测列表卡 268dp，固定 chrome（标题/批量栏/表头/合计/按钮）占掉后 `LazyColumn` 视口只有 40px；整页滚动后滚动容器为 `[0,294][1080,2100]`，实机滑动可看到全部 7 行、合计与按钮。
- 文案：筛选卡删除「附件类型 .pdf .zip」；空态改为「还没有扫描到发票。点击上面的 扫描邮箱 按钮开始扫描，或在设置里放宽筛选条件」；收取卡删除「扫描邮箱里的发票，附件会自动解压和解析。」。
- 取消打包：新增 `cancelPack()`；补全弹窗加「取消打包」并把返回键接到同一动作，`Packing` 时收取卡/列表底部都有「取消打包」，首页 `BackHandler` 拦截返回。取消后状态回 Idle、提示「已取消打包」。
- 列表保留：`start()` 不再在扫描前清空 `scanned`/`selectedIds`，只有扫描成功后才替换；扫描取消/失败、补全中取消都保留已扫描结果。补全中取消会把已保存的编辑合并回列表，已放弃的行也保留（整轮取消，不丢数据）。
- 半成品：打包传入 `ReadCancellation`，`cancelPack()` 同时取消协程；`InvoiceBundler` 原有的 `.part` 删除逻辑不变，新增 `InvoicePackCancelDeviceTest` 断言取消后 archives 无 `.part`。
- 测试：JVM **49 套件 / 303 例**（8 @Ignore，295 执行，0 失败）；Compose 真机 7 例（MainScreen 5 + EditDialog 1 + SettingsScanSection 1）通过，其中 40 行长列表 `performScrollToNode("项目 39")` 通过。
- 真机：`InvoicePackCancelDeviceTest -e assistant.pack.cancel true` 扫描 35 张 → 选中 1 张缺字段 → 进入补全 → 取消 → `Idle / 已取消打包 / scanned=35`，2 秒后仍 35，archives 无 `.part`；`InvoicePackShareDeviceTest` 重跑仍为 2/35、¥63.90、SYSTEM accepted、提示「已打包 2 张」、列表 35；`InvoiceScanCancelDeviceTest` 9 秒通过。

### 第二十六轮：发票首页三卡重构与打包分享闭环（2026-11-22）

- 首页（`MainScreen`）改为三张 Card：当前筛选条件（日期 / 最新 N 封 / 附件类型 .pdf .zip，右上「调整」进设置）、收取发票（扫描入口 / 进度 / 取消）、发票列表（批量开关、勾选、统计、打包）。
- 状态机精简为 `Idle / Scanning / Editing / Packing / Failed`：删除 `Preview`、`Done`、`BundlePreview`、`BundleDone`、`InvoiceReviewScreen.kt`、`NavKey InvoiceReview`、`openScanSetup()`、`reset()`、独立分享按钮。
- 扫描结束不再强制弹补全框；列表先展示全部结果。点「打包并分享」时只对所选发票逐张补全（放弃的行从列表移除），补全完自动打包并直接调用 `ShareCoordinator`。
- 分享受理后 Snackbar「已打包 N 张」；未勾选的行仍保留在列表，可继续分批打包。ZIP 仍按 90 秒保留策略删除。
- 取消扫描：`scanCancellation.cancel()` + `scanJob.cancel()`，立即回 Idle；扫描阶段更新前检查取消标记，避免取消后闪回 Scanning。
- 下载进度：`downloadAttachments(..., onProgress)` 仅新增可选回调（默认空实现），不参与筛选/落盘决策；UI 显示「正在下载第 x/y 个附件」。
- 勾选口径统一到 `InvoiceSelection`：空集合=全部，列表统计与实际打包共用；金额仍由 `BundlePlan` 整分累加，任一 null 不写部分和。
- 测试：JVM **49 套件 / 303 例**（8 @Ignore，295 执行，0 失败；新增 `InvoiceSelectionTest` 5）；Compose 真机 `MainScreenTest` 4 例 + `SettingsScanSectionTest` 1 例通过。
- 真机 `InvoicePackShareDeviceTest -e assistant.pack.share true`（174 秒）：扫描 35 张 → 勾选 2 张（含 1 张 null）→ 统计「已选 2 / 共 35 张 · ¥63.90」→ 补全弹窗 → `share channel=SYSTEM accepted=true` → 提示「已打包 2 张」，列表仍 35 张。
- 真机 `InvoiceScanCancelDeviceTest -e assistant.scan.cancel true`（9 秒）：取消后 `state=Idle`、`已取消扫描`、`scanned=0`，5 秒后未回弹。
- 回归 `InvoiceScanSettingsDeviceTest`（326 秒）：近 7 天/200 → 7 张；起止 6-01~7-31/100 → 35 张；不限/50 → `start=24 limit=50 fetched=50` → 38 张。

### 第二十五轮：发票扫描范围与数量上限（2026-11-22）

- 设置页新增「发票扫描」区：默认范围 Chip（不限 / 近 5 天 / 近 7 天 / 起止日期）与「扫描最近 N 封」，说明行「扫描收件箱最近 N 封邮件」；改动立即落 DataStore。
- 存储：`invoice_scan_settings`（Preferences）→ `invoice_scan_range`（`all` / `last5` / `last7` / `between:yyyy-MM-dd:yyyy-MM-dd`）与 `invoice_scan_limit`（Int）；未知/损坏范围回退「不限」，N 读写都收敛到 50–1000，默认 200。
- 扫描页 Idle：范围 Chip + N 输入，初值取设置页；「开始扫描」把临时值传给 `start(limit, range)`，不写回 DataStore。`start(limit = null, range = null)` 在协程里读设置页，显式参数优先；`lastScan` 记录本次实际参数。
- 首页「扫描新发票」改为 `openScanSetup()` 后进入扫描页：非扫描/打包中先回到 Idle，不再跳过配置直接开扫。
- 测试：JVM **48 套件 / 298 例**（8 @Ignore，290 执行，0 失败）；新增 `InvoiceScanSettingsTest` 4、`SettingsViewModelTest` 扫描设置 5；真机 `InvoiceScanIdleTest` 2 例、`SettingsScanSectionTest` 1 例通过。
- 真机 `InvoiceScanSettingsDeviceTest -e assistant.scan.settings true`（HUAWEI ELE-AL00，635 秒）：
  - 设置页「近 7 天 + 200」→ 扫描页默认参数正确，`phase1 total=73 start=1 limit=200 range=Last7Days candidates=2` → **7 张**。近 7 天窗口只有 2 封候选，与 35 张基线（2026-06-01~07-31）不是同一区间；任务预期的「近 7 天扫 35 张」在当前邮箱不成立。
  - 扫描页临时「2026-06-01 至 2026-07-31 + 100」→ `overrides=true`、`candidates=19` → **35 张**。
  - 设置页「不限 + 50」→ 扫描页默认 50，`phase1 total=73 start=24 limit=50 fetched=50` → **38 张**，确认只取最近 50 封。
- 验证后已删除设备上的 `invoice_scan_settings.preferences_pb`，恢复为首次安装的默认值（不限 / 200）。

### 第二十四轮：收尾验证

- 设置页（真机，用设备已存凭据走同一条保存路径）：IMAP `验证通过，凭据已加密保存`（4***@qq.com）；OSS 探针 `连接成功（写入探针并删除），配置已保存`（endpoint / bucket / prefix=workload）。
- 发票扫描：`-e limit 100 -e from 2026-06-01 -e to 2026-07-31` → 两遍均 **19 UID / 45 附件 / 35 张**，第二遍 45/45 复用，0 失败。全量收件箱（不带 from/to）当前是 **73 UID / 109 附件 / 89 张**——45/35 是区间基线，不是收件箱总量，扫描类测试必须带日期区间。
- 临时文件生命周期：89 张 / 71 个解压 ZIP → `发票-共89张.zip` 3,474,928 字节 → 分享 SYSTEM accepted（AppID 未配置）→ endRun 后 invoices=0、extracted=0、archives=1、exports=1 → 95 秒后 ZIP 已删 → 冷启动 prune deleted=1，exports 哨兵仍在。
- 真实 OSS：34 张 → 三键 `workload/reimbursements.json`、`backups/reimbursements-20261122-074249.json`、`reimbursements-manifest.json`；latest 7,762 字节；清库后恢复 34 条，逐字段校验通过（keys=34）。
- 回归：`RegressionSampleDeviceTest` 2 例通过（CMap 冲突取 582.00、NUL 分隔取 106.00）；`InvoiceScannerDeviceTest` 通过（见上条）。
- AGENTS 一致性：grep `fluwx` / `enough_mail` / `provider` / `工作量统计` —— 前两个 0 命中；`provider` 仅第 394 行 `FileProvider`（Android 原生）；`工作量统计` 仅第 257 行历史改名记录。无过时引用，无需改。
- 本轮只验证，未改业务代码；未发现功能缺陷。

### 第二十三轮：工作记录 Excel 导入

- 入口：工作记录页「批量选择」行左侧「从 Excel 导入」，SAF `OpenDocument` 选 `.xlsx`；读到的 bytes 交给纯 Kotlin 的 `RecordWorkbookImporter`，解析成功才弹「替换全部 / 合并」。
- 格式：只认第一行表头里内置七字段的 label（日期 / 企业名称 / 地点 / 报告类别 / 事由 / 费用 / 备注），**精确匹配**；列顺序任意、缺列允许（缺的按 null 或默认值）、多余列忽略；不猜关键词、不扫前 12 行。一个内置 label 都没有 → 「不是工作记录的导出文件」。
- 行规则：日期接受 Excel 序列号与 `yyyy-MM-dd` / `yyyy/M/d`，空白按 null，非空解析不出 → 跳过并报行号；企业名称与地点都空 → 跳过；费用空白按 0，非数字按 0 并提示；任一单元格为「合计」或 `共 N 条` 的行静默跳过；提示最多显示 20 条。
- 替换：先把当前全部记录写成 `filesDir/records.before-import.json`（与 OSS `records.json` 同一 payload），再 `WorkRecordDao.replaceAll`（`@Transaction` 清空 + 插入，失败回滚）。没有任何可导入行时不动本地数据，避免清空。
- 合并去重口径：**日期 + 企业 + 地点 + 类别 + 事由 + 费用 + 备注七字段内容完全相同视为重复并跳过，任一项不同就保留**；导出文件没有 id 列，行 id 由 Room 生成。合并只与 Room 现有记录比对，批内重复也跳过。
- 拒绝：`.xls` 与加密工作簿都是 OLE 复合文档（`D0 CF 11 E0`）→「不支持 .xls 或加密工作簿，请另存为未加密的 .xlsx」；表头不匹配 →「不是工作记录的导出文件」。
- 测试：JVM **48 套件 / 291 例**（8 @Ignore，283 执行，0 失败）；新增 `RecordWorkbookImporterTest` 11、`RecordsViewModelTest` 5（含合并去重）；真机 `RecordsImportDeviceTest -e assistant.records.import true` 通过（HUAWEI ELE-AL00）：导出 5 条 `工作记录.xlsx` 2,897 字节 → 清库 → 替换导入 5 条，七字段与原始数据一致，`records.before-import.json` 665 字节（当时 0 条）→ 乱序表头（费用/日期/企业名称/备注/地点/报告类别/事由）正确匹配 → 非工作记录文件报「不是工作记录的导出文件」。`RecordsScreenUiTest -e assistant.records.ui true` 通过（含「从 Excel 导入」入口）。
- 本轮不做：模板导入、报销、发票模块。

### 第二十二轮：Excel 导入模板 + 系统分享面板

- Excel 导入：`ExportTemplateImporter` 只读第一张表第一行表头；支持 inlineStr 与 sharedStrings，工作表按 workbook.xml + rels 定位；`序号` → AUTO_NUMBER，内置七字段的 label/id → FIELD，其余非空表头 → DEFAULT（默认值为空、保留表头）；模板名取文件名去掉扩展名；只生成编辑器草稿，不写 DataStore。
- UI：模板列表标题栏新增「从 Excel 导入」，SAF `OpenDocument` 选 `.xlsx`；导入后进入「新建模板」编辑页，保存才落库。未知表头会提示「N 个未知表头按空默认值列导入」。
- 真机 SAF：选择 `/sdcard/Download/测试模板.xlsx` → 草稿名「测试模板」，三列来源 `AUTO_NUMBER / FIELD(company) / DEFAULT`，保存后 DataStore 出现该模板；`ImportedTemplateExportDeviceTest` 导出 5 条，`测试模板.xlsx` 7 行×3 列，序号 1–5、企业名称正确；DEFAULT 列按规格为空（原 21 轮模板的「无」无法从表头恢复）。
- 系统分享：用 34 条 PDF 重建 `发票-共34张-2554.80.zip`（1,650,535 字节），`ShareDeviceTest -e assistant.share true -e assistant.share.source files/share-source.zip` 走真实 `ShareCoordinator` → SYSTEM accepted，系统面板应用列表含：**微信**、WPS Office、LocalSend、文件管理、保存至云空间、QQ邮箱、阿里云盘、蓝牙、百度网盘（华为分享置顶，第 1/2 页）。
- 微信在系统面板可见；点微信后出现「发送给朋友 / 添加到微信收藏」，选「发送给朋友」进入微信会话/收件人列表，未出现文件类型拒绝提示。系统分享不依赖 AppID；为避免向真实联系人误发测试 ZIP，没有点最终发送。
- 测试：JVM **47 套件 / 275 例**（8 @Ignore，267 执行，0 失败）；新增 `ExportTemplateImporterTest` 4、`ExportTemplatesViewModelTest` 导入 1；真机 `ImportedTemplateExportDeviceTest` 1。
- 本轮不做：微信 SDK AppID、记录导入、报销/发票模块改动。

### 第二十一轮：工作记录导出模板编辑器

- 模板模型：`ExportTemplate(name, columns)` + `TemplateColumn(source, fieldId, defaultValue, title, datePattern, moneyFormat)`；source 三选一 AUTO_NUMBER / FIELD / DEFAULT；`MoneyFormat` 四档 `1200 / 1,200 / 1200.00 / ¥1,200.00`，对应 Excel `0 / #,##0 / 0.00 / ¥#,##0.00`；日期格式为字符串，默认 `yyyy-mm-dd`，下拉含 `yyyy/yy`、`mm/m`、`dd/d` 及 `m月d日`。
- DataStore：key `record_export_templates`，JSON `{"version":1,"templates":[...]}`；无数据时创建默认「工作记录」七列；默认模板为列表第一项，不可删除。模板名校验非空、不重名、不含文件非法字符；列校验标题、字段、日期/费用格式适用范围。
- 导出：模板名 + `.xlsx` 同名覆盖；`RecordExporter.export(records, template)` 按列生成，AUTO_NUMBER 1…N，FIELD 日期写序列号 + 自定义 number format、费用数字 + 四档格式、文本 inlineStr，DEFAULT 每行固定文本；末行第一个 AUTO 写「合计」、其余 AUTO 留空，第一个非费用非自动编号列写「共 N 条」，每个费用列求和。
- `XlsxWriter` 支持每个 DateCell/Money 自带 formatCode，`StyleBook` 按本工作簿动态分配 numFmtId/cellXfs；默认两档格式仍保留。
- UI：工作记录标题栏「导出模板」→ `ExportTemplatesScreen`（列表/默认标记/编辑/删除/新建）；编辑页名称、列上移下移删除、新增/编辑列弹窗；保存留页提示，完成先保存再返回，取消不写；工作记录「导出/导出所选」先选模板，默认第一项。
- 真机 `ExportTemplatesDeviceTest -e assistant.templates true`：新建「测试模板」3 列 → 5 条导出 `测试模板.xlsx` 2,591 字节（7 行×3：表头+5 行+合计，序号 1–5，默认值「无」）→ 编辑默认日期格式 `m月d日` → `工作记录.xlsx` 2,833 字节（A2 仍是序列号 46347，openpyxl number_format=`m月d日`）→ 删除测试模板 `store=[工作记录]` → 重新创建 DataStore 读取 `[工作记录]`、datePattern=`m月d日`。验证后已还原测试前模板列表。
- DataStore 原文复核：`...{"version":1,"templates":[{"name":"工作记录",...}]}`，无 `测试模板` 残留。`ExportTemplatesScreenUiTest -e assistant.templates.ui true` 通过（列表→新建→列弹窗）。
- 测试：JVM **46 套件 / 270 例**（8 @Ignore，262 执行，0 失败）；新增 `ExportTemplateTest` 6、`RecordExporterTemplateTest` 4、`ExportTemplatesViewModelTest` 6，`RecordsViewModelTest` 增加模板导出 2 例。真机 `ExportTemplatesDeviceTest` 1、`ExportTemplatesScreenUiTest` 1。
- 第二十轮已完成工作记录 OSS 备份（A）与批量选择（B）；见下。

### 第二十轮：工作记录 OSS 备份 + 批量选择

- A：`RecordsBackupService` + `RecordsBackupPayload`（version/updatedAt/settings/records），settings.fields 固定七项；对象键 `records.json`、`records-manifest.json`、`backups/records-<stamp>.json`，与 `reimbursements-*` 隔离；恢复只读 latest，`@Transaction replaceAll` 清空+插入，失败回滚。
- A 真机（内存 OSS + 真实 Room）：3 条 → 三键 → 恢复 3 条一致；真实 OSS：2 条 → `workload/records.json`、`workload/backups/records-20261121-200632.json`、`workload/records-manifest.json` → 恢复 2 条一致。`RecordsBackupServiceTest` 预置 `workload/reimbursements.json` 哨兵并断言不被改写。
- B：工作记录批量选择 UI（Switch + 工具栏 + CheckBox），`selectedVisible` 只含当前筛选；全选只加 visible、全不选清整个集合；导出所选复用 `RecordExporter`；删除所选一次 `deleteByIds`（`DELETE ... IN`），删除后 reload 与 selectedIds 取交集；批量模式下禁用普通「新增/导出」。
- B 真机 `RecordsBatchDeviceTest -e assistant.records.batch true`：5 条全选 → 本年筛选 3 条 → 导出 `工作记录-20261121-203534.xlsx` 2,712 字节（4 行×7 列：表头 + 3 条，日期 datetime、费用 50/1200/300）→ 删除 3 条，剩余 2 条，合计/选中状态正确；切换批量关闭清空选择。
- 测试：JVM **43 套件 / 252 例**（8 @Ignore，244 执行，0 失败）；`RecordsBackupServiceTest` 6、`RecordsViewModelTest` 12（新增批量/备份用例）；真机 `RecordsBackupDeviceTest` 2、`RecordsBackupRealDeviceTest` 1、`RecordsBatchDeviceTest` 1。
- 第十九轮范围：工作记录模块落地（七个内置字段 + extras），当时未做 OSS 备份/批量选择。
- 第十九轮测试：JVM 42 套件 / 240 例（8 @Ignore，232 执行，0 失败）；新增 `RecordFilterTest` 9、`RecordSuggestionsTest` 4、`RecordExporterTest` 3、`RecordsViewModelTest` 6、`WorkRecordEntityTest` 3。
- records/ 纯 Kotlin 领域层：WorkRecord（date / company / location / category / reason / feeCents(Int 分) / note / extras）；RecordCategory（报告书 / 报告表，默认报告表）；RecordReason（拍照 / 送审 / 评审会 / 审核 / 审核通过 + 自定义原文）；RecordFilter（全部 / 本月 / 上月 / 本年 / 上年 / 区间，上月在 1 月归一到上年 12 月，null 日期只在全部出现，区间两端包含）；RecordSuggestions（企业按最近使用去重、忽略大小写与空格；地点按当前企业置顶 + 该企业徽章，其余去重后置；事由 = 内置 + 历史自定义）；RecordTotals（count + feeCents）。
- data/records/：records 表 = id 自增 + 七列 + extras（JSON，按字段 id 存自定义值）；独立 workbench.db（不动 assistant.db，无需迁移）；DAO 排序 (date IS NULL), date DESC, id DESC，@Update 整行写回；WorkRecordRepository 只做映射。
- ui/records/：列表页（日期 / 企业 / 地点·类别·事由 / 费用，备注第三行）+ 底部「合计 · 共 N 条 · ¥X」（筛选时加「已筛选」）+ 可折叠筛选栏（日期六档、企业/地点子串、类别/事由多选）；HomeScaffold 提 ViewModel 到外层，切 tab 不丢状态。
- 编辑弹窗：新增/编辑共用 RecordDraft；企业名称与地点用同一个 ExposedDropdownMenuBox Autocomplete（输入即时过滤、点选回填）；事由下拉含历史自定义 + 自定义…；费用 ¥ 前缀 + 小数键盘（留空 0，非法拒绝保存并留在弹窗）；日期走 DatePickerDialog；保存后重读 Room 重算列表/合计。
- 导出：records/RecordExporter 复用 XlsxWriter，固定七列（日期写序列号、费用写数字），文件名 工作记录-YYYYMMDD-HHmmss.xlsx 到 files/exports/，同名追加 -1；导出行 = 当前筛选结果。
- 真机 WorkRecordsDeviceTest -e assistant.records true：经 ViewModel（openCreate/updateDraft/saveDraft）录入 5 条 → 日期倒序、费用 [120000, 80050, 30000, 0, 240000]、合计 470050 分（¥4700.50）；本月 2 条 200050、本年 3 条 230050、上年 2 条 240000、企业「甲」2 条、地点「厂区」2 条、类别「报告书」2 条 80050、事由「评审会+审核通过」2 条 320050；导出 工作记录-20261121-171329.xlsx 2,863 字节；关库重开仍 5 条。
- openpyxl 复核导出：sheet 工作记录、6 行 × 7 列、表头七列一致、日期读成 datetime、费用为数值、合计 4700.5。
- 界面已实拍（解锁后）：工作记录页 5 行按日期倒序、费用 ¥1200.00/800.50/300.00/0.00/2400.00、底部「合计 · 共 5 条 · ¥4700.50」、顶部「导出 / 新增」与折叠筛选栏；新增弹窗默认日期当天、类别报告表、事由拍照；企业候选甲/乙/丙，选甲公司后地点候选一号楼/二号楼置顶并带「该企业」徽章。`RecordsScreenUiTest -e assistant.records.ui true` 通过（列表渲染、合计文本、点行弹编辑窗、取消关闭）。
- 第十九轮未做：OSS 备份、批量选择、导出模板、自定义字段 UI。

## 历史进度

### 第十八轮（设置页 + 真实 OSS 验证）

- 模块改名：`工作量统计` → `工作记录`。grep 确认该字符串只出现在 UI 文案/注释/文档，无业务代码引用；`HomeTab.WORKLOAD` → `RECORDS`、`WorkloadPlaceholder` → `RecordsPlaceholder`。
- 新增 `ui/settings`：
  - IMAP：QQ 邮箱 + 授权码（密码框）；保存前用 `ImapCredentialValidator` 真实登录 imap.qq.com:993，成功才写 DataStore + Tink；日志只打 maskEmail。
  - OSS：endpoint/bucket/prefix/keyId/secret；保存前 `OssConnectionProbe` 写 1 字节 `.oss-probe` 再删，成功才保存；Secret 留空沿用已保存值，成功后清空输入框。
  - 微信：只读显示 `BuildConfig.WECHAT_APP_ID`；空白显示「未配置（分享走系统面板）」。
  - 入口：主页标题栏「设置」；`Settings` NavKey 压栈，设置页复用第十七轮的 `record_settings`。
- 测试：JVM **37 套件 / 215 例**（8 @Ignore，207 执行，0 失败）；新增 `SettingsViewModelTest` 7 例、`OssConnectionProbeTest` 2 例。
- 真机 `SettingsDeviceTest -e assistant.settings true`：用设备已存 IMAP 凭据走设置页保存路径 → `验证通过，凭据已加密保存`（user=4***@qq.com）；OSS 未配置，真实探针跳过。
- 真机 IMAP 扫描（设置页保存后）：`first/second` 均 `previews=45 downloaded=45 invoices=35`，35 张复现。
- 页面实拍：首页底部 `发票管理 / 报销统计 / 工作记录`，标题栏 `设置`；设置页回填 QQ 邮箱、授权码密码框、OSS 五字段与「测试连接并保存」、微信区显示「AppID：未配置（分享直接走系统面板）」。
- **真实 OSS 备份/恢复已跑通（2026-11-21）**：用户填真实配置后 `ReimbursementBackupRealDeviceTest -e assistant.backup.real true`（317 秒，含完整 IMAP 扫描）→ 三对象 `workload/reimbursements.json`、`workload/backups/reimbursements-20261121-164557.json`、`workload/reimbursements-manifest.json`；下载 latest 7,762 字节；`dao.clear()` 后恢复 34 条，逐字段与备份前一致（`real restore content verified keys=34`）。
- **真实 OSS 探针 403 已定位并修复（2026-11-21）**：用户在设置页填真实配置点保存，报「连接失败」。logcat 拿到 OSS 的回包：`DELETE workload/.oss-probe` → 403 `SignatureDoesNotMatch`，`StringToSign` 第三行是 `application/x-www-form-urlencoded`，而客户端按空串签名（PUT 成功，说明密钥、bucket、prefix、Date 都对）。根因：Android 的 HttpURLConnection 连无 body 的 DELETE 也会走 `getOutputStream()`，并补默认 Content-Type 与 `Content-Length: 0`。
- 修复：`HttpOssClient.request` 改成**所有方法**都 `setRequestProperty("Content-Type", signedContentType)`（无 body 时是空串），显式压住平台默认值；`Content-MD5` 与 `doOutput` 仍只在有 body 时设置。`HttpOssClientTest` 补「GET/DELETE 的 Content-Type 必须为空」断言。
- 新增 `OssHeaderDeviceTest`（`-e assistant.oss.headers true`）：真机裸 `ServerSocket` 抓 PUT/GET/DELETE 原始字节，断言 `Authorization` 等于「按服务端收到的头重算」的结果，不访问公网。实测线上头为 `content-type=`（空），三个请求签名全部自洽；JVM 侧 `testDebugUnitTest` 37 套件 / 215 例 / 0 失败不变。
- 为让该测试用回环明文跑通，新增 `app/src/debug/AndroidManifest.xml` + `app/src/debug/res/xml/network_security_config.xml`：**仅 debug** 放开 `127.0.0.1` / `localhost` 明文，其余仍走平台默认（release 不含此配置）。
- 修复装机后用户在设置页重试：`OSS probe start …` → `OSS settings saved …`，探针 PUT + DELETE 均通过，配置已落 `record_settings`；随后真实 OSS 备份/恢复跑通（见上条）。
- 本轮不做：工作记录模块、微信分享真机验证。

### 第十七轮（报销 OSS 备份与恢复）

- 先确认：工作记录未实现，`record_settings` 原本不存在；本轮先落共享数据层 `data/settings/RecordSettings` + `RecordSettingsStore`（DataStore 存 endpoint/bucket/prefix/keyId，Secret 走 Tink/Keystore 加密；**无设置页**），后续统计模块直接复用。
- `backup/OssV1Signer`：待签串 `VERB\nContent-MD5\nContent-Type\nDate\n/<bucket>/<key>`；MD5 转 base64；GET/DELETE 的空 Content-Type 也参与；HMAC-SHA1 + 自写 Base64（minSdk 24 安全）；Date 英文 RFC1123 GMT；无查询串。
- `backup/HttpOssClient`：HttpURLConnection；PUT 带 Content-Type/Content-MD5，GET/DELETE 显式带空 Content-Type（第十八轮修，原为不带）；404 → GET null / DELETE 0；对象键按 UTF-8 百分号编码；默认虚拟主机 `https://<bucket>.<endpoint>/<key>`。
- `backup/ReimbursementBackupService`：`reimbursements.json`（最新，恢复只读它）、`backups/reimbursements-<stamp>.json`（快照）、`reimbursements-manifest.json`（最多 20 份，多出的删最旧，清理失败不影响成功）；前缀来自 settings。
- DAO `replaceAll`（事务 clear + insert）；Repository `replaceAll`。
- UI：标题栏「云备份」面板；未配置提示去工作记录填；立即备份 / 从云端恢复 / 关闭；恢复前确认「替换本地全部 N 条、无回退」；恢复后重读 Room、清空勾选、刷新列表/合计。
- 测试：JVM **35 套件 / 206 例**（8 @Ignore，198 执行，0 失败）；启用 `OssV1SignatureTest` 6 例、新增 `HttpOssClientTest` 2 例（本地 HttpServer 校验头/签名/MD5）、`ReimbursementBackupServiceTest` 4 例（三对象/20 轮转/恢复替换/未配置）、`RecordSettingsStoreTest` 4 例（不落明文）、ViewModel 未配置提示 1 例。
- 真机 `ReimbursementBackupDeviceTest -e assistant.backup true`（内存 OSS + 真实加密设置存储）：34 条 → 三键 + manifest → 清空本地 → 恢复 34 条且逐字段一致；manifest 原文：`{"version":1,"backups":[{"key":"test/backups/reimbursements-20261121-050000.json","stamp":"20261121-050000","records":34,"updatedAt":"2026-11-21T05:00:00Z"}]}`。
- **真实 Bucket 未验**：没有 OSS 凭据，且本轮不做设置页；数据层与 HTTP 客户端已就绪，后续在统计设置页填入配置后可复跑。
- 遗留：自定义种类列表（未被任何行使用的 DataStore 项）不随 `reimbursements.json` 备份；行里用到的 category 会随记录走。
- 本轮不做：设置页、工作记录备份、模板编辑器。

### 第十六轮（批量选择与 Excel 导出）

- 先确认：统计模块**没有** XlsxWriter（只有 `@Ignore` 的 `ExcelOoxmlTest` 骨架），本轮是工程第一份 OOXML 实现，后续统计模块直接复用。
- 新增 `export/XlsxWriter.kt`：
  - 单元格 `Text / Number / Money / DateCell / Blank`；日期写 1900 序列号 + number format，金额写数字保留完整精度，文本 `inlineStr` 转义 `& < > " '` 并剔除非法控制字符。
  - `StyleBook` 按本工作簿现算 cellXfs（0 默认、表头、日期 164、金额 165），fills 3 项；表头加粗填充、冻结首行、列宽按内容（汉字 2 宽，夹 [8,55]）。
- 新增 `reimbursement/ReimbursementExporter.kt`：固定七列（发票文件名/发票号码/日期/项目/金额/种类/备注）；日期/金额/项目/号码为 null 写空单元格（不写「未识别」，保持数值列可排序/可求和）；文件名 `报销统计-YYYYMMDD-HHmmss.xlsx` 写到 `files/exports/`，同名追加 `-1`，不覆盖。
- 批量选择：`ReimbursementViewModel` 增加 batchMode / selectedKeys / exporting / deleting / actionMessage；全选只加当前筛选行，**全不选清整个集合**；导出/删除只作用于当前筛选结果；删除走 DAO `deleteByKeys` 一条 DELETE，再重读 Room 刷新列表/合计。
- UI：列表顶部「批量选择」Switch；工具栏 已选 N 条 / 全选 / 全不选 / 导出所选 / 删除所选；每行前 CheckBox；删除前确认弹窗；导出结果显示在工具栏下方。
- 测试：JVM **32 套件 / 192 例**（11 @Ignore，181 执行，0 失败）；启用 `ExcelOoxmlTest` 5 例，新增 `ReimbursementExporterTest` 3 例、ViewModel 批量 3 例、DAO 批量删除 1 例。
- 真机 `ReimbursementExportDeviceTest -e assistant.export true`：34 条全选导出 → `报销统计-20261121-130235.xlsx`、4,361 字节；ZIP 内 35 行（1 表头 + 34）、7 列。拉回后 openpyxl：sheet `报销统计`、35×7、表头完全一致、金额合计 **2554.8**、日期读成 `datetime`、0 个空金额。
- 未验：批量工具栏未做截屏级 UI 验证（验证时设备锁屏且需要 PIN）；选择/导出/删除逻辑由 JVM 测试覆盖。
- 本轮不做：OSS 备份、设置页、模板编辑器。

### 第十五轮（报销编辑弹窗）

- 点列表行弹窗：文件名/日期/项目/金额只读（date/amount 为 null 显示「未识别」）；种类下拉 + 「自定义…」入口；备注单行输入。种类控件与备注框都是 56dp 高，中间固定 16dp。
- 种类：内置三项（交通运输/餐饮/其他）不可删；自定义项存 DataStore（`reimbursement_categories`），新增后自动选中，无删除入口；下拉选项 = 内置 + 自定义 + 现有行用过的种类。
- 保存只调 `ReimbursementDao.updateCategoryAndNote(key, category, note)`（`@Query` UPDATE，只动两列），**不用 upsertAll**；ViewModel 更新后重新读 Room 并按当前筛选重算列表/合计；取消不改。
- 测试：JVM **31 套件 / 184 例**（15 @Ignore，169 执行，0 失败）；新增 DAO `updateCategoryAndNote` 1 例、ViewModel 2 例（编辑刷新、自定义选项）。
- 真机（`ReimbursementEditDeviceTest -e assistant.edit true`）：
  - 目标 `no:26349120093000419696`（153.00、交通运输）；在「餐饮」筛选下 5 行 / ¥158.80 → 改成餐饮 + 备注后 **6 行 / ¥311.80**。
  - Room：`category=餐饮`、`note=真机编辑备注`；`invoiceNumber/date(2026-07-23)/amount(15300)` 等字段未变。
  - 重复导入：`inserted=0`，编辑值保留，总数仍 34。
  - 自定义「会议」：进入下拉选项并写入存储。
  - uiautomator：弹窗显示四个只读字段、「种类：餐饮」、备注、保存/取消；下拉含交通运输/餐饮/其他/自定义…；点自定义弹「自定义种类 / 种类名称 / 确定 / 取消」。
- 本轮不做：批量选择、Excel 导出、OSS 备份、设置页。

### 第十四轮（报销只读列表与筛选）

- 新增 `ui/reimbursement/`：
  - `ReimbursementScreen`：一行一张票（日期 / 项目 / 金额 / 种类 / 备注），`invoiceNumber` / `fileName` 不显示；日期 null → 「未识别」，金额 null → 「未识别」。
  - 底部合计 `合计 · 共 N 张 · ¥X`；金额为 null 的票不计入金额，单独显示 `N 张金额未识别`。
  - 筛选：可折叠 Card（自绘 header + `AnimatedVisibility`，行为同 ExpansionTile），默认收起；日期（全部/本年/上年/起止日期）、项目子串、种类多选；头部显示「筛选中」与摘要，无筛选显示「全部」。
  - `ReimbursementViewModel`：Room 全量 → 内存筛选；筛选条件持久化到 DataStore（`reimbursement_filters`），启动读到非默认条件时自动展开。
- 新增 `ui/main/HomeScaffold`：底部导航三项（发票管理 / 报销统计 / 工作记录），默认发票管理；工作记录为占位页，发票打包仍是压在返回栈上的整页。
- 领域层 `reimbursement/ReimbursementFilter`：日期区间两端包含、null 日期不参与本年/上年/起止；项目子串忽略大小写；种类空集合=全部；`ReimbursementTotals` 跳过 null 金额。
- 测试：JVM **31 套件 / 181 例**（15 @Ignore，166 执行，0 失败）；新增 `ReimbursementFilterTest` 8 例、`ReimbursementFormatTest` 3 例、`ReimbursementViewModelTest` 4 例。
- 真机（`ReimbursementListDeviceTest -e assistant.list true`）：
  - 全部：34 行 / `total=255480`（¥2554.80）/ missing=0 / summary=全部 / expanded=false。
  - 本年：34 行 / ¥2554.80；餐饮：5 行 / ¥158.80；项目「车票」：26 行 / ¥2340.50；上年：0 行 / ¥0.00。
  - 恢复「本年」筛选：34 行、summary=本年、`filterExpanded=true`。
  - 页面实拍 + uiautomator：底部显示「合计 · 共 34 张 · ¥2554.80」，列表行含日期/项目/金额/种类 · 备注，底部三项导航正常；扫描 35→补全 34，phase2 45、download 45/45。
- 本轮不做：编辑弹窗、批量选择、Excel 导出、OSS 备份、设置页。

### 第十三轮（报销 Room 持久化）

- 新增 `data/reimbursement/`：
  - `ReimbursementEntity`（表 `reimbursements`）：`key` 主键 + 七个字段，`date` 存 ISO 字符串；双向 mapper，坏日期读成 null。
  - `ReimbursementDao`：`upsertAll`（先查 key，存在则跳过，返回实际插入数）、`getAll`（日期倒序、null 最后、同 key 稳定）、`deleteByKey`、`clear`。
  - `ReimbursementDatabase`：`assistant.db`、version 1、`exportSchema=false`；`get()` 进程单例，`create()` 供测试关库重开。
  - `ReimbursementRepository`：`importSharedInvoices` → 领域层批内去重 → DAO 跳过已存在；`getAll`；`backupTo` / `restoreFrom` 留空（下一轮）。
- **写入语义按最终确认执行**：`upsertAll` 不是 `OnConflictStrategy.REPLACE`，而是「存在就跳过」。原因：种类/备注允许用户编辑，重复分享不能覆盖（README §4.11）。
- phase2 修复：`uidFetchMessages` 改为逐 UID + 每 UID 前 `ensureInboxSelected()`，`FolderClosedException` 换新 session 重试一次，仍失败记 warning。真机 6 次 folder 关闭全部重试成功，45 个附件一个没丢（修复前会整段 `attachments=0`）。
- 测试：JVM **28 套件 / 166 例**（15 @Ignore，151 执行，0 失败）；新增 `ReimbursementEntityTest` 3 例、`ReimbursementDaoTest` 3 例（假 DAO 验证跳过语义 / 34 条导入 / 编辑保留）。
- 真机（HUAWEI ELE-AL00 / Android 10，`ReimbursementRoomDeviceTest -e assistant.room true`）：
  - 扫描 35 张 → 补全 34 张（行程报销单放弃）。
  - `import1 input=34 inserted=34 stored=34`；34 条逐字段与领域层转换结果一致（sample `no:26117000001106043347`、餐饮、2026-07-24）。
  - 关库重开 `stored=34`；重复导入 `inserted=0 skippedExisting=34 stored=34`。
  - 用户改 `category=自定义种类 / note=用户备注` 后再次导入：`inserted=0`，两个值原样保留。
  - `deleteByKey` 后 33 条、`clear` 后 0 条。
  - phase2 `requested=19 attachments=45`；6 次 folder 关闭（uid=1085/1089/1092/1093/1947/1956）全部重试成功；download 45/45（一次批内缺失 1949–1953 也补回）。
- 本轮不做：UI、Excel 导出、OSS 备份、设置页。

### 第十二轮（报销统计数据模型与导入）

- 新增 `reimbursement/`（纯 Kotlin，无 Android 依赖）：
  - `ReimbursementRecord`：key / invoiceNumber / fileName / date / project / amountCents / category（默认「其他」）/ note（默认空）；`fromInvoice` 只读 `InvoicePreview`，不重新解析。
  - `ReimbursementCategory`：内置 `交通运输 / 餐饮 / 其他`；`guess(project)` 交通优先。交通关键词：`车票/铁路/火车/高铁/动车/客运/交通/出租/网约车/打车/滴滴/航空/机票/航班/地铁/公交/过路/通行费/停车`；餐饮：`餐饮/餐费/食品/外卖/配送`。
  - `importSharedInvoices(List<InvoicePreview>)`：纯内存转换，按 key 去重（同 key 保留第一条），不写 Room/文件。
- `reimbursementKey()` 保持 `no: → hash: → fn:` 不变（本轮 34 张全 `no:`，未触达兜底）。
- 真机（`ReimbursementKeyDeviceTest`，`-e assistant.reimbursement true`）：
  - 34 张保留票：`no=34 fn=0 hash=0`，34 个 key 全唯一；打包 `发票-共34张-2554.80.zip`（34 条目、1,236,128 字节）。
  - 导入：`before=34 after=34 dropped=0 conflicts=0`，`categories={交通运输=28, 餐饮=5, 其他=1}`，与关键词预期一致。
- 测试：JVM **26 套件 / 160 例**（15 @Ignore，145 执行，0 失败）；新增 `ReimbursementCategoryTest` 7 例、`ReimbursementImportTest` 7 例。
- 已知问题（第十三轮已修）：`uidFetchMessages` 当时仍是一次性 FETCH 全部邮件；QQ IMAP 约每 60 秒关 folder 时整段 `attachments=0`。第十三轮改为逐 UID + 重连重试。
- 本轮不做：Room、UI、Excel 导出、OSS 备份、设置页。

### 第十一轮（下载抖动修复 + 临时文件生命周期）

- 下载抖动（第十轮定位的 `download total=40`）已修：
  - `downloadAttachments` 按 **5 个 UID 一批** FETCH：每批先 `ImapSession.ensureInboxSelected()`（folder 被关就地重连 + 重新 SELECT），再一次性 `getMessagesByUID` + `BODY.PEEK[]`，然后逐个 UID 落盘；消息对象不跨重连复用。批大小 `DOWNLOAD_BATCH_SIZE = 5`。
  - 性能基准 `FetchBatchBenchmarkTest`（只取 FLAGS+UID，隔离字节传输）：19 个 UID 逐个 FETCH **1.5–2.4s**，每 5 个一批 **0.3s**。逐个只多 1–2 秒、不是 14→30 秒；但往返多 18 次，所以选批量。**不能全部一批**：folder 一关，后面所有消息一起失效。
  - 批内 `FolderClosedException` / `AttachmentStructureEmptyException` / 批内有 UID 取不到（`BatchIncompleteException`）→ 关 session，本批已完成的保留，剩余 UID 逐个 `downloadOneWithRetry`（失败换新 session 再试一次），仍失败记 warning，不再整批降级。
  - `collectAttachmentParts` 不再用 `runCatching` 吞 `FolderClosedException`（`part.content`、`getBodyPart` 两处都原样上抛）；`downloadPart` 读流遇到也上抛；`retryOnce` 对 `FolderClosedException` 不重试。
- 临时文件生命周期（README §4.5.5）：
  - `DownloadWorkspace.endRun()` 删 `invoices/` + `extracted/`（运行期暂存）；`pruneSharedArtifacts()` 只清 `archives/`。
  - 新增 `mail/ArchiveRetention`：进程级 scope；分享受理成功 → 90 秒后删 ZIP（微信/面板返回后才读）；失败 `keep` 留文件供「再次分享」；取消 `deleteNow` 立即删；重复分享以最后一次倒计时为准。
  - `InvoiceReviewViewModel`：`start()` 先收掉上一轮定时器再 `beginRun()`；`pack` 成功记 `currentArchive`；`share()` 的 `finally` 调 `scanner.endRun()`，受理成功排 90 秒、失败保留；`reset()` / `onCleared()` 对没分享过的 ZIP 立即删，已分享的交给定时器；`onCleared()` 也 `endRun()`。
  - 新增 `AssistantApplication`（manifest `android:name`）：进程启动调 `pruneSharedArtifacts()`，兜底上一进程残留。
  - `exports/` 是统计模块用户数据，`beginRun`/`endRun`/`prune` 都不碰；单测用哨兵文件钉死。
- 测试：JVM **24 套件 / 146 例**（15 @Ignore，131 执行，0 失败）；新增 `ArchiveRetentionTest` 4 例（到点删、失败保留、取消立即删、重复分享重排）、`DownloadWorkspaceTest` +2 例（endRun 只清暂存、prune 只清 archives）。
- 新增真机入口 `TempLifecycleDeviceTest`（`-e assistant.lifecycle true`）：beginRun 前后目录状态 → 扫描（断言 `downloaded.size == previews.size`）→ 打包 → 分享 → endRun 后 invoices/extracted 为空、ZIP 仍在 → 95 秒后断言 ZIP 已删 → `pruneSharedArtifacts` 清残留且 `exports/` 哨兵还在。
- 真机（HUAWEI ELE-AL00 / Android 10）：
  - `InvoiceScannerDeviceTest` 连跑两遍（最终批量版）：两遍的 first/second 都是 `previews=45 downloaded=45 invoices=35`；批内缺失 `本批缺少 uid=[...]` 与一次 `MailConnectException` 都靠逐 UID 重试补齐，第二段 45/45 全复用。`download total` 带 `elapsedMs`（首轮约 50s、次轮 127s，主要是 QQ 每 60 秒关 folder 的等待，不是往返开销）。
  - **QQ IMAP 在长时间扫描中约每 60 秒关一次 folder**；没有这层重试就会退回 `download total=40`。
  - `TempLifecycleDeviceTest` 在**批量版**上复跑通过：beginRun 前 112/54/0/1 → beginRun 后 0/0/0/1 → 扫描 45/45、35 张、28 个解压目录 → ZIP `发票-共35张-2578.70.zip`（35 条目、1,324,158 字节）→ 分享 `SYSTEM accepted=true`（AppID 未配置）→ endRun 后 0/0/1/1 → 90 秒 `ttl elapsed deleted=true` → 冷启动 prune 删 1、`exports/` 哨兵仍在。
- 本轮不做：分享通道本身（微信路径仍等 AppID）、报销模块、完整设置页。

### 第十轮（分享）

- 新增 `share/` 层：
  - `ShareCoordinator`（纯 Kotlin，可 JVM 单测）：优先微信会话；`AppID 未配置 / ZIP > 25MB / 微信未安装 / 版本过低 / registerApp=false / sendReq=false` 任一成立 → 系统 `Intent.ACTION_SEND` 回退。
  - `ShareOutcome(channel, accepted, reason, message)`：通道、是否受理、回退原因与可见文案；回退从不静默。
  - `WeChatSdkGateway`：`com.tencent.mm.opensdk:wechat-sdk-android:6.8.40`；`WXFileObject.filePath` 用 **FileProvider 的 `content://`**，不用 `fileData`（SDK 经 Bundle 传 fileData，Bundle 约 1MB；34 张 ZIP 已 1.18MB）。
  - `AndroidSystemShareLauncher`：FileProvider authority `${applicationId}.fileprovider`；`res/xml/file_paths.xml` 只映射 `files-path archives/`。
- manifest：
  - `<queries><package android:name="com.tencent.mm"/></queries>`；
  - `.wxapi.WXEntryActivity`（`exported=true`、`singleTask`、`taskAffinity=${applicationId}`、透明主题）；
  - `androidx.core.content.FileProvider`。
  - 微信开放平台需登记 **应用包名 + 签名 MD5**（debug/release 签名不同，调试需登记 debug keystore）；AppID 从 `local.properties` 的 `wechat.appId` 经 `BuildConfig.WECHAT_APP_ID` 注入，留空直接走系统面板。
- UI：`InvoiceReviewScreen` 结果页新增「分享 ZIP」；`InvoiceReviewViewModel.share()` 写 `shareOutcome` 并在日志记通道/受理/原因。
- 附带项一：`InvoiceSummaryParser.extractSeller`，只对类型 1（`parsedFrom == null`）从 PDF 的 **两个 18 位统一社会信用代码 + 公司名形态** 取销售方；取不到 null，不猜。`InvoicePreview.sellerSource` 记 `SellerSource.PDF`。
  - 离线用 4 份类型 1 真实 dump 验证：行程报销单 → null；宴归 → `红谷滩区宴归珍瓦罐汤店`；两张滴滴 → `江西滴滴出行科技有限公司`。
  - 滴滴票的 `名称：江西…` 与标签同 token，取名前先剥 `名称：` 前缀。
- 附带项二：只加诊断日志，不改下载逻辑。新增 `phase1 fetched`、`phase2 attachments=0`、`download start`、`reuse miss`（no-index / index-size / placeholder-mismatch）、`download size expected`，以及结构为空时的 `附件结构为空` / `part content 读取失败`。真机三次复验：第一遍 `download total=40`，`uid=1955/1956` 全部 `FolderClosedException`，只出 30 张；第二遍 `download total=45` 出 35 张。根因是长时间首次下载中 IMAP folder 被关闭，`collectAttachmentParts` 的 `runCatching` 把 `FolderClosedException` 吞掉；**不是 `findCompleteFile` 复用失效**。本轮未修。
- 测试：JVM **23 套件 / 140 例**（15 @Ignore，125 执行，0 失败）；新增 `ShareCoordinatorTest` 8 例、seller 5 例。
- 真机（HUAWEI ELE-AL00 / Android 10）：
  - `InvoiceBundleDeviceTest`（35 张）通过：待编辑 **1 张**（仅行程报销单，缺号码/项目/销售方；3 张类型 1 的 seller 已由 PDF 补上），主 ZIP `发票-共34张-2554.80.zip`（34 条目、1,236,128 字节、头尾通过、0 跳过），行程单不在包内。
  - 类型 1 seller：宴归 → `红谷滩区宴归珍瓦罐汤店`；两张滴滴 → `江西滴滴出行科技有限公司`；行程单 → null；`withSellerPdf=3`。
  - `.餐饮发票` 3 张：seller 全部 `PDF`（含 `武汉武铁旅服传媒有限责任公司乘务分公司`），pending=0，ZIP `发票-共3张-154.00.zip`。注意：因为不再有待编辑项，脚本“第一张改金额 48.00→48.50”的 MANUAL 分支不再触发（第九轮已验证过）。
  - `ShareDeviceTest`：分享 `main34.zip`（1,236,128 字节）→ `channel=SYSTEM, accepted=true, reason=AppID 未配置, message=微信通道不可用（AppID 未配置），已打开系统分享`。微信路径因 AppID 为空只做代码确认。
  - 下载抖动：见上条，已复现并定位。
- 本轮不做：朋友圈（TIMELINE 不支持）、临时文件生命周期（README §4.5.5）、报销模块、完整设置页。

### 第九轮（补全、列表与 ZIP 打包）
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