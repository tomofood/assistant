# Agent 约束 — 工作助手 Android 原生版

> 本文 = 怎么继续干（硬规则、命令、架构、决策索引）；[README.md](README.md) = 为什么（取舍、证据、边界）。每轮实现细节在 `git log`，这里只留结论。

## 功能范围（已取消，不要实现）
- 报销统计的 Excel 导入：不实现，不加入口、解析器或测试。
- 工作记录的「自定义字段」：`WorkRecord.extras` / `WorkRecordEntity.extras` / `RecordFieldDefinition.builtIn` 只为兼容旧备份与旧库保留，**不要**加字段 UI、编辑入口或写入逻辑。
- 微信 OpenSDK / AppID：不接入、不读 `wechat.appId`；分享只走系统面板（`Intent.ACTION_SEND`）。

## 语言、工具与金额
- Kotlin only；UI 一律 Compose，禁止 XML 布局；依赖版本必须与 AGP/Kotlin 兼容，不确定先查官方文档。
- Android 相关优先用 `android` CLI，API 不确定先 `android docs`，不要猜。
- 金额一律 Int（分）；`(amount * 100).roundToInt()` 是唯一元转分方式；禁止 Double/Float 累加或裁决；显示时 /100 再格式化。

## 日期筛选
- 区间两端包含，比较前截到零点；不存在的日期（如 2026-02-30）拒绝入表，不许 java.time 顺延；「上月」在 1 月归一到上一年 12 月。

## Excel 导出（OOXML）
- 日期写序列号 + number format；金额写数字，`<v>` 保留全精度；文本 `t="inlineStr"`，转义 `& < > " '` 并剔除禁用控制字符；`cellXfs` 按本工作簿现算，禁止硬编码。

## OSS 备份签名（V1）
- 待签串 `VERB\nContent-MD5\nContent-Type\nDate\n/<bucket>/<key>`；`Content-MD5` 是 body MD5 的 **base64**。
- 无 body 的 GET/DELETE 必须**显式**写空 Content-Type 并参与签名。HttpURLConnection 对 DELETE 仍会补 `application/x-www-form-urlencoded` + `Content-Length: 0`，头与签名不一致 → 403；回归 `OssHeaderDeviceTest`。
- 任何请求不带查询串；列备份靠应用自己的 manifest。
- 报销键：`reimbursements.json`（恢复只读它）、`reimbursements-manifest.json`、`backups/reimbursements-<stamp>.json`；前缀来自 `record_settings`。恢复 = 下载 latest → 事务替换全部行，**无回退**。
- 设置保存：IMAP 先真实登录成功；OSS 先写 1 字节 `.oss-probe` 再删；Secret/授权码只进加密存储；日志只打 maskEmail / endpoint / bucket / keyId。

## 隐私与密钥
- 授权码/OSS Secret 只存 DataStore + Tink（AEAD，密钥集由 Android Keystore 包裹；EncryptedSharedPreferences 已废弃，不再新增）。
- 邮件只连 imap.qq.com:993 隐式 TLS，不用明文。

## 修改规则
- 改金额解析、日期筛选、Excel 导出、OSS 签名前，先让对应测试通过。
- 工作记录/报销的云端备份与恢复是阻塞 `HttpURLConnection`，ViewModel 必须 `withContext(ioDispatcher)`。
- 金额裁决（三层 + CMap）不要「优化」，先跑回归样本；改分组规则先改 `InvoiceGrouperTest`（14 例）并跑通。规则以本文为准，代码与文档不一致时先停下确认，不许自行扩类型。

## 字段来源与优先级
- 字段只经 `InvoiceMetadataReader`（OFD/XML）与 `PdfTextExtractor`/`InvoiceSummaryParser`（PDF）读写，别处不另开解析；PDF 提取层不归一化（NUL/全角/`¥` 原样），归一化与裁决只在 `InvoiceSummaryParser`。
- **OFD/XML 优先、PDF 只补 null**：号码（文件名 → PDF 唯一 20 位）、金额（大写为主 + 数字印证）、日期（开票日期）、销售方（PDF 名称）。类型 1 与纯视觉 OFD 的五字段全走 PDF，取不到留 null，不猜。
- 12306 仅 PDF：`/EmbeddedFiles` 里的 `rai_issuer_*.xml` 交同一 `InvoiceMetadataReader.readEmbeddedXml`；优先级 OFD/XML → 内嵌 XML → PDF 文本，内嵌 XML 只补 null；只认 `rai_issuer_*.xml`，多个候选不猜，XML 不可读回落 PDF 文本。
- 数电票只看 `InvoiceFallback.isDigitalInvoice`：`parsedFrom != null`、销售方非 12306、OFD/XML 真的给出号码或价税合计。**纯视觉 OFD**（只有 `OFD.xml` + `Content.xml` + 图片）读出全 null，必须按类型 1 走 PDF，否则五字段全空且项目误套餐饮兜底（2026-11-29 滴滴样本）。
- `project` 三层：PDF 明细栏 `*分类*品名` 优先（可跨**一个**空行续行，连续两空行结束；分类段须含汉字，密码区密文不算）→ 数电票固定 `*生产生活服务*餐饮费` → 非数电票命中 `CateringKeywords`（餐饮/餐费/食品/外卖/配送）同值，否则 null。`CateringKeywords` 是唯一词表，`ReimbursementCategory.DINING_KEYWORDS` 直接引用；同名不算重复。
- `invoiceNumber`：OFD/XML 有就用；否则 `InvoiceNumberParser`：文件名 20 位 → 文件名 12+8 → PDF 唯一 20 位 → PDF 旧版 12+8 → null。多个不同 20 位不猜；数电票只认**连续** 20 位（空格/NUL 不拼）；旧版 12 与 8 之间只允许 `_`/`-`/空白，唯一才采信。
- 金额裁决：判据「一个大写 + 该金额能在全文数字里找到」，数字池 `\d+\.\d{2}` ∪ 带 `¥` 的数字。
  - ① 恰好一个字体「大写 + 该字体自己的数字」自证且与合并文本首个大写不同 → `CMAP_UPPER`；两个字体各自自证不改判，写 warning 请人工确认。印证必须用同一字体的数字（合并文本里 542.00 与 582.00 都能各配一个）。
  - 单个大写一律 `UPPER`，与数字冲突只写「大写 X 与票面数字不一致，按大写取」，不降 `FALLBACK`；`FALLBACK` 只在多个大写无法唯一定位时取第一个。
  - 无大写且多个不同数字 → null，不取众数；CMap 数字不参与此兜底。PDF 分支只取开票日期，「出行日期优先」只在 OFD/XML 分支。
- CMap 读数只来自 `PdfTextExtractor` 的 `PdfText.variants`（按字体分组）。
- 回归样本 `app/src/androidTest/assets/regression/`（`cmap-conflict.pdf` → 582.00、`nul-between-glyphs.pdf` → 106.00），由 `tools/PdfRegressionSamples.java` 生成；改金额先跑 `RegressionSampleDeviceTest`。
- 打包前强制补全：五字段任一 null/空白逐张弹框；仍缺**不能退出**，提示「还有字段为 null，请填写完整或选择放弃」；放弃的票不进列表也不进 ZIP。编辑只改内存，**不写回原件**、不改 `parsedFrom`；改金额标 `AmountSource.MANUAL` 并记日志。
- ZIP 命名：金额全有 → `发票-共N张-<合计>.zip`，否则 → `发票-共N张.zip`；N **只数 PDF**；合计按分累加后 /100、两位小数，**绝不写部分和**。总大小 >512MB 拒绝、单条目 >40MB 跳过、流式写、取消/失败删 `.part`、写完探测 `PK\x03\x04` 与 `PK\x05\x06`；条目用 PDF 原名平铺，跨票同名加 ` (2)`。

## 发票附件分组（已定，不要扩展）
实现 `invoice/InvoiceGrouper.kt`；`warnings` 记需人看一眼的异常，`infos` 记正常忽略的冗余，都不产票。
- 类型 1 `PDF_ONLY`：一个或多个 PDF、无 OFD/XML、无 ZIP → 每个 PDF 一张，`parsedFrom` null。
- 类型 2 `PDF_WITH_OFD`：一个 PDF + 一个或多个 OFD/XML → 合并一张，`parsedFrom` OFD 优先、XML 兜底、多个取第一个，多余记 info。
- 类型 3 `ZIP_WITH_PDF`：每个 ZIP 内分别判：恰好一 PDF + 元数据 → 一张；只有 XML → 丢 ZIP 记 warning；只有 PDF → 按类型 1；多 PDF → 每个 PDF 一张，有元数据记 info 未采用。
- 顶层 PDF/ZIP 混排：各按各的规则处理，混排记 warning；顶层 XML 无 PDF → 忽略记 info。
- 无「其他组合」分支；ZIP 内无 `.pdf/.ofd/.xml`、损坏/加密 → 记 warning 原样保留，不产票、不猜；条目同名取第一份记 warning。
- `stableId` / `contentHash` = 分享原件 PDF 的 SHA-256 前 16；同批哈希重复留一份并记 warning。

## 附件名解码
- 取名前必须先过 `AttachmentFileName.decode`：折行归一（CRLF + 缩进 → 单空格）→ `MimeUtility.decodeText` → trim；否则 RFC 2047 名会变 `pdf?=` 或空串，整封附件被静默丢弃（曾漏 3 封 4 张）。
- 扩展名统一 `AttachmentFileName.extension`，不手写 `substringAfterLast('.')`；回归 `AttachmentFileNameTest`。

## 临时文件与清理
- 运行期临时目录：`files/invoices/`（下载附件 + `.downloads` 索引）、`files/extracted/`（ZIP 解压）、`files/archives/`（打包 ZIP 与 `.part`）。
- **永远不清理**：`files/exports/`（用户导出）、`files/photos/`（拍照成品）、`files/logs/`（未识别日志）、Room 数据库与备份快照。
- 清理入口只在发票页：列表标题右侧垃圾桶图标；列表为空时在空态卡片显示「清理临时文件」。扫描/补全/打包中禁用。
- 确认后删除三处目录并重建空目录，清空列表、勾选、编辑会话，状态回 `Idle`，Snackbar 报释放体积。调用链：`DownloadWorkspace.clearTemporaryFiles()` → `InvoiceScanner.clearTemporaryFiles()` → `InvoiceReviewViewModel.clearTemporaryFiles()`。
- 扫描列表与勾选放 `InvoiceSessionStore`（进程级单例）：Activity 重建/后台返回仍保留，只有进程被杀或主动清理才清空。

## 报销统计导入
- key 只取 `reimbursementKey()`（`no:` → `hash:` → `fn:`）；同 key **只留第一条**，不合并；号码为空/「未识别」存 null。
- `category` 导入时由 `ReimbursementCategory.guess(project)` 产出；内置交通运输/餐饮/其他不可删，自定义原文保留；交通优先于餐饮，配送归餐饮，服务费这类通用词落其他。
- 导入只做内存转换：不写 Room、不改原件；日期/项目/金额读不出保持 null，不填今天、不当 0。
- `upsertAll` **不是 REPLACE**：先查 key，存在跳过；用户改的种类/备注不被再次导入覆盖。
- 唯一入口：打包成功后自动导入 `BundleResult.plan.rows`（含被跳过大文件/缺原件条目）；无手动导入按钮，不导入未打包的票。失败只记日志；提示追加「已加入报销统计 X 张」，X=0 写「报销统计已是最新」。
- 切到报销 tab 调 `refresh()`（重读 Room + recompute，**不置 loading**）；首次加载/云恢复用 `reload()`。

## 工作记录 Excel 导入
- 只认第一行表头的内置七字段 label，精确匹配；列序任意、缺列 null/默认、多余忽略；不猜关键词、不扫前 12 行、不读模板列标题；一个内置 label 都没有就拒绝。
- 替换前写 `records.before-import.json` 快照；`@Transaction` 清空 + 插入，失败回滚；可导入行为空时禁止清空。
- 合并去重：七字段全等才算重复；文件无 id 列，不要为「按 id 去重」改导出格式。
- `.xls` 与加密工作簿按 OLE 头 `D0 CF 11 E0` 拒绝；模板 `showTotals` 控制末行合计、默认关闭，导入端仍跳过「合计 / 共 N 条」行。

## 工程基线
- 真机 HUAWEI E-AL00 / Android 10，IMAP 探针与全链路验证通过。
- compileSdk/targetSdk 36、minSdk 24、desugaring；Gradle 9.3.1 / AGP 9.0.1 / Kotlin 2.3.20 / KSP 2.3.14 / JDK 17；Compose BOM 2026.03.01；`android` CLI 1.1.x 在 PATH。
- Room 2.8.5、DataStore 1.3.0、Tink 1.24.0、kotlinx-serialization-json、Angus Mail 2.0.5、PDFBox-Android 2.0.27.0、Navigation3 1.0.1、core-splashscreen；图标只用 `material-icons-core`。
- 凭据 DataStore + Tink；BuildConfig 无 IMAP/微信字段；`local.properties` 只有 `sdk.dir`。
- 版本号读根目录 `version.properties`（`versionCode` / `versionName`）；对外发版必须递增并提交。
- release 开 R8 + 资源压缩；`proguard-rules.pro` 必须 keep `jakarta.mail.**` / `jakarta.activation.**` / `org.eclipse.angus.mail.**` —— Provider 按类名反射加载，改名后 **release 的 `Session.getStore("imaps")` 直接失败，debug 看不出**。

## 常用命令

```bash
./gradlew testDebugUnitTest              # 全量：55 个测试类 / 361 @Test
./gradlew testDebugUnitTest --tests "com.example.assistant.invoice.InvoiceGrouperTest"
./gradlew lintDebug
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:assembleRelease           # 读 key.properties，缺失回退 debug 签名
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

- Git Bash 传设备路径（`/sdcard/...`）前加 `MSYS_NO_PATHCONV=1`；华为真机必须亮屏解锁，否则 InstallStaging 挂起。
- 签名与 keystore 见 README §5.2；`key.properties`、`*.keystore` 不入库。

真机测试统一 instrumentation，`-e <flag> true` 触发（默认 `assumeTrue` 跳过）：
```bash
MSYS_NO_PATHCONV=1 adb shell am instrument -w \
  -e class com.example.assistant.invoice.InvoiceBundleDeviceTest \
  -e assistant.bundle true -e limit 100 -e from 2026-06-01 -e to 2026-07-31 \
  com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
```

| flag | 入口（用途） |
|---|---|
| `assistant.scan` / `assistant.bundle` | InvoiceScanner（主链路）/ InvoiceBundle（补全+列表+ZIP） |
| `assistant.scan.cancel` / `assistant.pack.cancel` / `assistant.pack.share` | 扫描取消 / 打包取消 / 补全→打包→分享 |
| `assistant.scan.settings` / `assistant.settings` | 扫描范围与 N / 设置页保存（真实登录 + OSS 探针） |
| `assistant.pdf` / `assistant.pdf.embedded` / `assistant.regression` | 全文 dump / 内嵌铁路 XML / 582.00 与 106.00 回归 |
| `assistant.catering` / `assistant.dump` | 3 张餐饮票 / 邮件附件结构诊断 |
| `assistant.lifecycle` / `assistant.bench` | beginRun/90 秒删/prune / FETCH 批量基准 |
| `assistant.reimbursement` / `assistant.room` / `assistant.room.smoke` | key 分布 / Room 全流程 / Room 冒烟 |
| `assistant.list` / `assistant.edit` / `assistant.export` | 列表筛选 / 编辑保留 / 导出 |
| `assistant.backup` / `assistant.backup.real` | 内存 OSS 三对象 / 真实 OSS |
| `assistant.records` / `assistant.records.ui` / `assistant.records.import` / `assistant.records.batch` | 记录 CRUD+导出 / Compose 渲染 / Excel 导入 / 批量 |
| `assistant.records.backup` / `assistant.records.backup.real` | 记录备份（内存 / 真实） |
| `assistant.templates` / `assistant.templates.ui` / `assistant.templates.import` | 模板 CRUD / 列表 UI / SAF 导入后导出 |
| `assistant.oss.headers` | 裸 socket 校验 PUT/GET/DELETE 签名（不访问公网） |
| `assistant.clear` | 删除 invoices/extracted/archives，exports 哨兵保留 |
| `assistant.share` / `assistant.camera` | 分享 / 水印合成与设置读回 |

## 当前架构
`app/src/main/kotlin/com/example/assistant/`

| 包 | 职责 |
|---|---|
| `MainActivity` / `Navigation*` | 入口；Navigation3，`NavKey` 为 `@Serializable data object`（Main / Settings / ExportTemplates） |
| `ui/*` | Compose 页面 + ViewModel；**无 DI**，`from(context)` 手工装配 |
| `ui/components` | `AppScaffold` / `FilterCard` / `BatchToolbar` / `ListHeader` / `RecordRow` / `DataTable` / `TotalBar` / `AppDialogs` / `DatePickers` / `MonthCalendar` / `CloudBackupDialog` / `ButtonIcon` |
| `mail/` | `InvoiceScanner` 编排：IMAP、取邮件、下载、临时文件生命周期 |
| `invoice/` | 纯 Kotlin：分组、字段解析（InvoiceFieldResolver）、元数据、PDF 文本、金额/号码裁决、补全、打包、餐饮词表、未识别日志 |
| `reimbursement/` `records/` | 报销/工作记录领域层（纯 Kotlin） |
| `camera/` | 拍照：`WatermarkSettings`（DataStore `camera_settings`）、`WatermarkLayout`（四角 + 块内几何）、`WatermarkPainter`、`CameraPhotoStore`、`LocationProvider` |
| `export/` `backup/` `security/` `share/` | OOXML 写入；OSS 签名/客户端/两套备份；Tink 凭据；系统分享 |
| `data/` | 报销 `assistant.db`、记录 `workbench.db`、共享 `record_settings` |

发票主链路 `InvoiceReviewViewModel.start()`：
`fetchRecentMessages`（UID）→ `uidFetchMessages`（头/附件 → `InvoicePreview`，`stableId` = PDF SHA-256 前 16）→ `downloadAttachments`（每 5 UID 一批 `BODY.PEEK[]`，批内失败逐 UID 重试；落 `files/invoices/<stableId>/` + `index.json`）→ `groupAttachments` → `parseMetadata` → `parsePdf` → `InvoiceEditSession`（五字段补全）→ `InvoiceBundler`（`BundlePlan` 命名 + 流式 ZIP 到 `files/archives/`）。

关键契约：`InvoicePreview` 定义字段与 `reimbursementKey()`；`InvoiceFieldPriority` 写明各字段 OFD/XML 与 PDF 优先级。

## 现场拍照
- 底部第 4 个 tab；CameraX 取景/拍照，水印烧进 JPEG；实时预览只是近似，不参与成片。
- 水印项：标题（默认「现场踏勘」，显示时必填）、日期（固定 `2026年11月30日`，默认今天，日历可选；**自定义日期只在本次进程内有效，不写 DataStore**，Activity 重建/切 tab/旋转仍保留，仅进程被杀/冷启动后回到今天；进程级状态在 `CameraSession`）、地点（显示时必填）、经纬度（`LocationManager`，6 位小数 + `°E/°W`、`°N/°S`；东经在上、北纬在下，两行一个开关，取不到一起隐藏，不写假坐标）。
- 布局只有四角（2×2）、字号按成品宽度 3.2% / 4.2% / 5.5%、白/黑/黄、无/描边阴影/半透明底板；**不做字体族切换**。
- 排版：块宽 = max(最宽一行「名称 + 至少 1 字 + 内容」, 标题)；标题居中、1.2 倍字号、下方与块同宽横线（关标题则横线消失）；其余名称左对齐、内容右对齐，行距 1.15。几何在 `WatermarkLayout.block`，预览用同一比例。
- 成品落 `files/photos/现场拍照-yyyyMMdd-HHmmss.jpg`；分享走 `ShareCoordinator`（`image/jpeg`），**面板从当前 Activity 启动、不带 `FLAG_ACTIVITY_NEW_TASK`**；分享返回后自动清空预览回取景，**不再询问录入记录、不删成品**。
- 拍照历史：右上「相册」（预览/分享中隐藏）打开 `CameraGalleryScreen`；只读 `files/photos` 的 jpg/jpeg，排除 `capture-*` 与 0 字节，按文件名倒序（失败回退 lastModified）；缩略图、全屏、单张分享、单张/批量删除（二次确认）。
- 权限：进 tab 申请相机 + 定位；拒绝相机显示说明卡，拒绝定位只隐藏经纬度；权限有但暂无坐标 → 提示「定位未完成，水印已省略经纬度」。

## 历史决策索引
细节与当时的真机输出在 `git log`。

| 轮次 | 结论 |
|---|---|
| 一–十一（11-18～11-20） | 骨架 + IMAP；下载/重试/分组 + RFC 2047 附件名；OFD/XML 与 PDF 解析；金额三层裁决 + CMap + 回归样本；五字段补全 + ZIP；系统分享；5 UID 一批 |
| 十二–十八（11-20～11-21） | 报销模型 + key + 种类；Room 幂等；列表/筛选/编辑；XlsxWriter；OSS 三对象 + manifest；设置页 + DELETE 空 Content-Type 修复 |
| 十九–二十三（11-21） | 工作记录七字段 / workbench.db / 筛选导出；OSS 备份 + 批量；导出模板；Excel 建模板；Excel 导入（替换快照/合并/OLE 拒绝） |
| 二十四–三十（11-21～11-22） | 全量基线 73 封 89 张；扫描范围/N 落库；状态机收敛；单层 LazyColumn + 取消；UI 统一组件；删 icons-extended + R8 |
| 三十一–三十六（11-22～11-27） | 取消报销导入/自定义字段/微信 SDK；自动导入报销；R8 keep Jakarta、DataTable、ZIP 平铺；日期选择器重做；AppMonthCalendar；餐饮兜底 + 未识别日志 |
| 三十七–四十三（11-29～12-03） | 现场拍照 + 水印；日志自动保存/查看；明细跨空行续行；12+8 号码、空格日期、密码区过滤；12306 内嵌 XML；拍照历史；分享返回清预览 |
| 四十四（12-04） | 发票临时文件主动清理（三目录，不动 exports/photos/logs）；拍照自定义日期改为仅进程内有效，Activity 重建不丢 |
