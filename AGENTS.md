# Agent 约束 — 工作助手 Android 原生版

> 本文 = 怎么继续干（硬规则、命令、架构、决策索引）；[README.md](README.md) = 为什么（取舍、证据、边界）；每轮实现细节在 `git log`，这里只留结论。

## 功能范围（已取消，不要实现）
- 报销统计的 Excel 导入：不加入口、解析器或测试。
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
- 无 body 的 GET/DELETE 必须**显式**写空 Content-Type 并参与签名；HttpURLConnection 会给 DELETE 补默认头导致 403；回归 `OssHeaderDeviceTest`。
- 任何请求不带查询串；列备份靠应用自己的 manifest。报销键：`reimbursements.json`（恢复只读它）、`reimbursements-manifest.json`、`backups/reimbursements-<stamp>.json`，前缀来自 `record_settings`；恢复 = 下载 latest → 事务替换全部行，**无回退**。
- 设置保存：IMAP 先真实登录成功；OSS 先写 1 字节 `.oss-probe` 再删；Secret/授权码只进加密存储；日志只打 maskEmail / endpoint / bucket / keyId。

## 隐私与密钥
- 授权码/OSS Secret 只存 DataStore + Tink（AEAD，密钥集由 Android Keystore 包裹；EncryptedSharedPreferences 已废弃，不再新增）。
- 邮件只连 imap.qq.com:993 隐式 TLS；本地发票自寄只连 smtp.qq.com:465 隐式 TLS，共用同一授权码，不用明文、不换端口、不新增第二套凭据。

## 修改规则
- 改金额解析、日期筛选、Excel 导出、OSS 签名、分组规则前，先跑对应测试；分组先改 `InvoiceGrouperTest`（14 例）并跑通；金额裁决（三层 + CMap）不要「优化」，先跑回归样本。
- 工作记录/报销的云端备份与恢复是阻塞 `HttpURLConnection`，ViewModel 必须 `withContext(ioDispatcher)`。
- 规则以本文为准，代码与文档不一致时先停下确认，不许自行扩类型。

## 字段来源与优先级
- 字段只经 `InvoiceMetadataReader`（OFD/XML）与 `PdfTextExtractor`/`InvoiceSummaryParser`（PDF）读写，别处不另开解析；PDF 提取层不归一化（NUL/全角/`¥` 原样），归一化与裁决只在 `InvoiceSummaryParser`。
- **OFD/XML 优先、PDF 只补 null**：号码（文件名 → PDF 唯一 20 位）、金额（大写为主 + 数字印证）、日期（开票日期）、销售方（PDF 名称）。类型 1 与纯视觉 OFD 的五字段全走 PDF，取不到留 null，不猜。
- 12306 仅 PDF：`/EmbeddedFiles` 里的 `rai_issuer_*.xml` 交同一 `InvoiceMetadataReader.readEmbeddedXml`；优先级 OFD/XML → 内嵌 XML → PDF 文本，内嵌 XML 只补 null；只认 `rai_issuer_*.xml`，多个候选不猜，XML 不可读回落 PDF 文本。
- 数电票只看 `InvoiceFallback.isDigitalInvoice`：`parsedFrom != null`、销售方非 12306、OFD/XML 真的给出号码或价税合计。**纯视觉 OFD**（只有 `OFD.xml` + `Content.xml` + 图片）读出全 null，必须按类型 1 走 PDF，否则五字段全空且项目误套餐饮兜底（2026-11-29 滴滴样本）。
- **非发票 PDF 拦截**：完全依赖 PDF 文本的票（类型 1、纯视觉 OFD）先过 `InvoiceDocumentText.shouldKeep`——文本非空且不含「发票 / 行程单 / 客票 / 报销单」即判为非发票，不进列表、不打包、不导统计，只写 warning；文本为空（纯图片 PDF）一律保留，判不了不猜。2026-12-09 工行「个人账户历史明细」样本靠这条拦住（它还会从文件名抠出 20 位申请单号冒充发票号码）。
- **无附件发票邮件**：第二阶段一枚目标附件都没有时，只有诺诺网白名单（发件人 `msg.nuonuo.com`、标题含「发票 / 客票 / 行程单 / 报销」、正文 ≤200KB 含「发票号码 / 数电号码 / 价税合计 / 开票日期」、href 唯一且在 `nnfp.jss.com.cn`）自动下载：302 到 `printQrcode` 取 `paramList` → 表单 POST `/scan2/getIvcDetailShow.do`（必须 `x-www-form-urlencoded`，JSON 返回 9999）→ 只取 `invoiceSimpleVo.url`（PDF）与 `ofdDownloadUrl`（OFD），不收 XML/APK/EXE/HTML；下载须 HTTPS + 域名白名单（`inv.jss.com.cn` / `storage.nuonuo.com`），落盘再按魔数校验（PDF `%PDF-`、OFD 为含 `OFD.xml` 的 ZIP），不合格丢弃记 warning。成功走现有分组/解析/打包/报销链路；多链接或任一步失败回落提示条（uid / 标题 / 日期），不产票。**其余平台仍不抓链接、不登录第三方平台**。诺诺网样本 2026-12-11（悦享动车 49 元）与 2026-12-16 实测无需登录。
- **51发票**：发件人 `51fapiao.cloud`（样本 `dzfp@51fapiao.cloud`）；有 PDF 附件走既有附件链路（PDF 产票，ZIP 仅 XML 记 warning 丢弃，不改分组规则）。无附件时正文唯一 href 在 `dlj.51fapiao.cn` / `a.51fapiao.cn` 才 GET 直链（跟随最多 5 跳，重定向仍限白名单 HTTPS），落盘只认 PDF 魔数 `%PDF-`；HTML/APK/EXE 等一律丢弃并记 warning，多链接或失败回落缺附件提示。下载必须用非浏览器 UA（浏览器 UA 返回 HTML 引导页，Dalvik/curl 才直接给 PDF）。2026-12-17 两枚样本均免登录直下 PDF。
- `project` 三层：PDF 明细栏 `*分类*品名` 优先（可跨**一个**空行续行，连续两空行结束；分类段须含汉字，密码区密文不算）→ 数电票固定 `*生产生活服务*餐饮费` → 非数电票命中 `CateringKeywords`（餐饮/餐费/食品/外卖/配送）同值，否则 null。`CateringKeywords` 是唯一词表，`ReimbursementCategory.DINING_KEYWORDS` 直接引用；同名不算重复。
- `invoiceNumber`：OFD/XML 有就用；否则 `InvoiceNumberParser`：文件名 20 位 → 文件名 12+8 → PDF 唯一 20 位 → PDF 旧版 12+8 → null。多个不同 20 位不猜；数电票只认**连续** 20 位（空格/NUL 不拼）；旧版 12 与 8 之间只允许 `_`/`-`/空白，唯一才采信。
- 金额裁决：判据「一个大写 + 该金额能在全文数字里找到」，数字池 `\d+\.\d{2}` ∪ 带 `¥` 的数字。
- ① 恰好一个字体「大写 + 该字体自己的数字」自证且与合并文本首个大写不同 → `CMAP_UPPER`；两个字体各自自证不改判，写 warning 请人工确认；印证必须用同一字体的数字（合并文本里 542.00 与 582.00 都能各配一个）。
- ② 单个大写一律 `UPPER`，与数字冲突只写「大写 X 与票面数字不一致，按大写取」，不降 `FALLBACK`；`FALLBACK` 只在多个大写无法唯一定位时取第一个。③ 无大写且多个不同数字 → null，不取众数，CMap 数字不参与；PDF 分支只取开票日期，「出行日期优先」只在 OFD/XML 分支。CMap 读数只来自 `PdfTextExtractor` 的 `PdfText.variants`（按字体分组）。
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

## 本地发票导入（微信/手机 → 自寄 QQ 邮箱）
- 入口只有两种：应用内 SAF 多选（`ACTION_OPEN_DOCUMENT`）与系统分享（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`）。**不直接读微信私有目录**、不申请存储权限、不接微信 SDK；不支持图片/OCR，也不保留本地发票列表。
- 只接 PDF/OFD/XML/ZIP；PDF 必须 `%PDF-`、OFD/ZIP 必须 `PK\x03\x04`；单文件 ≤40MB、本次总量 ≤512MB；文件名先过 `AttachmentFileName.decode` + `FileNameSanitizer.sanitize`。格式不符/超限/空文件记 warning 并跳过，原文件不改。
- 流式复制到 `cache/local_invoice_import/session-*`，**不复用 `files/invoices`**；预检在独立暂存目录复用 `InvoiceGrouper` + `InvoiceFieldResolver`（含非发票拦截），不写列表、Room 或报销统计。成功、取消、结果页放弃后删 session；部分失败保留供重试；冷启动清整个 `cache/local_invoice_import`。
- **一张发票一封邮件**：按现有分组结果拆成该张的 PDF + 配对 OFD/XML，作为附件发到凭据邮箱本人；不把多张发票塞进一封邮件（避免邮箱分组跨票错配）；只有 OFD/XML 没有 PDF 的不发送。
- 复用加密存储里的 QQ 邮箱与授权码；收件人固定为凭据 `user`，不开放任意收件人。`smtp.qq.com:465` 隐式 TLS + `ssl.checkserveridentity=true`；授权码只在加密存储与内存，日志只打 `maskEmail`。QQ 邮箱未开 SMTP 时认证失败给明确提示，不改 IMAP 设置。
- 发送前确认页必须展示收件邮箱、发票、附件与大小；发送中不可关闭。SMTP `Sent` 只表示服务器已接收，**不直接写本地发票列表**，结果页提示重新扫描 QQ 邮箱，由现有 IMAP 链路统一产票。
- 结果分三类：连接/构造失败可重试、认证失败不可重试、连上后中断为「结果未知」（提示先扫描邮箱，禁止自动重发）。重试只补发可重试失败项，已成功项与结果未知项不重发。
- 同名配对：本地文件按去扩展名同名（忽略大小写）把 PDF 与 OFD/XML 归到同一 `uid`，由现有 `InvoiceGrouper` 合成一张票、一封邮件带 PDF 与配对元数据；不同名不猜，ZIP 不参与配对，仅 OFD/XML 无 PDF 仍忽略并记提示。

## 附件名解码
- 取名前必须先过 `AttachmentFileName.decode`：折行归一（CRLF + 缩进 → 单空格）→ `MimeUtility.decodeText` → trim；否则 RFC 2047 名会变 `pdf?=` 或空串，整封附件被静默丢弃（曾漏 3 封 4 张）。
- 扩展名统一 `AttachmentFileName.extension`，不手写 `substringAfterLast('.')`；回归 `AttachmentFileNameTest`。

## 临时文件与清理
- 运行期目录：`files/invoices/`（附件 + `.downloads` 索引）、`files/extracted/`（ZIP 解压）、`files/archives/`（ZIP 与 `.part`）；清理入口只在发票页（空闲态、二次确认），删三目录并重建，清空列表/勾选/编辑会话，回 `Idle`，提示释放体积；调用链 `DownloadWorkspace` → `InvoiceScanner` → `InvoiceReviewViewModel`（均 `clearTemporaryFiles()`），UI 位置见 README §4.7。
- **永远不清理**：`files/exports/`（用户导出）、`files/photos/`（拍照成品）、`files/logs/`（未识别日志）、Room 与备份快照。
- 扫描列表与勾选放 `InvoiceSessionStore`（进程级单例）：Activity 重建/后台返回仍保留，只有进程被杀或主动清理才清空。
- 本地导入暂存 `cache/local_invoice_import/` 是独立缓存：不归用户手动「清理临时文件」三目录管，按上节在成功/取消/放弃或冷启动清掉。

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
- compileSdk/targetSdk 36、minSdk 24、desugaring、JDK 17；Gradle/AGP/Kotlin/KSP 与依赖版本以 `gradle/libs.versions.toml` 为准（须与 AGP/Kotlin 兼容）；`android` CLI 在 PATH；图标只用 `material-icons-core`。
- 凭据 DataStore + Tink；BuildConfig 无 IMAP/微信字段；`local.properties` 只有 `sdk.dir`；版本号读根目录 `version.properties`（`versionCode` / `versionName`），对外发版必须递增并提交。
- release 默认只打 arm64-v8a（`defaultConfig.ndk.abiFilters`），可用 `-PtargetAbi=<abi>` 覆盖；
- release 开 R8 + 资源压缩；`proguard-rules.pro` 必须 keep `jakarta.mail.**` / `jakarta.activation.**` / `org.eclipse.angus.mail.**` —— Provider 按类名反射加载，改名后 **release 的 `Session.getStore("imaps")` 直接失败，debug 看不出**。
- AGP 9.1.1（R8 9.1.x）对齐 Kotlin 2.3.20，不再降回 9.0.1（旧 R8 会反复报 Kotlin metadata 重写异常并拖慢 release）。本地 `assembleRelease` 已在 `lint { checkReleaseBuilds = false }` 跳过 lintVital；lint 按需单独跑 `lintDebug`。

## 常用命令

```bash
./gradlew testDebugUnitTest              # 全量：62 个测试类 / 405 @Test
./gradlew testDebugUnitTest --tests "com.example.assistant.invoice.InvoiceGrouperTest"
./gradlew lintDebug
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:assembleRelease           # 读 key.properties，缺失回退 debug 签名
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

- 只执行当前需要的具体任务：先用单测/debug 验证，定稿后只跑 `:app:assembleRelease`；不要 `clean`，不要一次构建全部变体/测试类型；lint 单独按需跑。
- Git Bash 传设备路径（`/sdcard/...`）前加 `MSYS_NO_PATHCONV=1`；华为真机必须亮屏解锁，否则 InstallStaging 挂起。
- 签名与 keystore 见 README §5.2；`key.properties`、`*.keystore` 不入库。

真机测试统一 instrumentation，`-e <flag> true` 触发（默认 `assumeTrue` 跳过）：
```bash
MSYS_NO_PATHCONV=1 adb shell am instrument -w -e class <测试类> -e <flag> true com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
```

- 发票：`assistant.scan`（主链路）/ `assistant.bundle`（补全+列表+ZIP）/ `assistant.scan.cancel` / `assistant.pack.cancel` / `assistant.pack.share`
- 设置与运维：`assistant.scan.settings` / `assistant.settings`（真实登录 + OSS 探针）/ `assistant.lifecycle`（beginRun/90 秒删/prune）/ `assistant.bench` / `assistant.clear`（删三目录，exports 哨兵保留）
- 解析：`assistant.pdf` / `assistant.pdf.embedded` / `assistant.regression` / `assistant.catering` / `assistant.dump`
- 本地导入：`assistant.local`（暂存/预检/分享 Intent）/ `assistant.local.smtp`（真实 SMTP 自寄后走 IMAP 扫描解析）
- 报销/Room：`assistant.reimbursement` / `assistant.room` / `assistant.room.smoke` / `assistant.list` / `assistant.edit` / `assistant.export`
- 备份：`assistant.backup` / `assistant.backup.real` / `assistant.records.backup` / `assistant.records.backup.real` / `assistant.oss.headers`
- 记录/模板：`assistant.records` / `assistant.records.ui` / `assistant.records.import` / `assistant.records.batch` / `assistant.templates` / `assistant.templates.ui` / `assistant.templates.import`
- 其他：`assistant.share` / `assistant.camera`

## 当前架构
`app/src/main/kotlin/com/example/assistant/`，包职责见 README §2。
- 入口 `MainActivity` / `Navigation*`：Navigation3，`NavKey` 为 `@Serializable data object`（Main / Settings / ExportTemplates）。
- `ui/*` 无 DI，`from(context)` 手工装配；`mail/invoice/reimbursement/records/export` 是纯 Kotlin，可 JVM 直测。
- 发票主链路 `InvoiceReviewViewModel.start()` → `InvoiceScanner`：`fetchRecentMessages` → `uidFetchMessages`（`InvoicePreview`，`stableId` = PDF SHA-256 前 16）→ `downloadAttachments`（每 5 UID 一批 `BODY.PEEK[]`，批内失败逐 UID 重试）→ `groupAttachments` → `parseMetadata` → `parsePdf` → `InvoiceEditSession` → `InvoiceBundler`（`BundlePlan` 命名 + 流式 ZIP）。
- 本地导入链路 `LocalInvoiceImportViewModel.start(uris)` → `LocalInvoiceStager`（cache 暂存）→ `LocalInvoiceProcessor`（独立目录复用分组/解析）→ 确认 → `QqSmtpMailer`（smtp.qq.com:465，一票一封）→ 提示重扫 QQ 邮箱；`LocalImportRequests` 承接冷/热启动分享 Intent，`LocalInvoiceImportDialog` 负责确认/进度/结果。
- 契约：`InvoicePreview` 定义字段与 `reimbursementKey()`；`InvoiceFieldPriority` 写明各字段 OFD/XML 与 PDF 优先级。

## 现场拍照
- 底部第 4 个 tab；CameraX 取景/拍照，水印烧进 JPEG；实时预览只是近似，不参与成片。
- 日期固定 `2026年11月30日`，默认今天，日历可选；**自定义日期只在本次进程内有效**（`CameraSession`），Activity 重建/切 tab/旋转仍保留，进程被杀/冷启动回到今天。
- 布局只有四角（2×2）、字号按成品宽度 3.2% / 4.2% / 5.5%、白/黑/黄、无/描边阴影/半透明底板；**不做字体族切换**；标题默认「现场踏勘」，标题/地点显示时必填。
- 经纬度 6 位小数 + `°E/°W`、`°N/°S`（东经在上、北纬在下，两行一个开关），取不到一起隐藏，不写假坐标。
- 成品落 `files/photos/现场拍照-yyyyMMdd-HHmmss.jpg`；分享走 `ShareCoordinator`（`image/jpeg`），**面板从当前 Activity 启动、不带 `FLAG_ACTIVITY_NEW_TASK`**；返回后清预览回取景，**不再询问录入记录、不删成品**。
- 相册（预览/分享中隐藏）只读 `files/photos` 的 jpg/jpeg，排除 `capture-*` 与 0 字节，按文件名倒序，支持单张/批量删除；排版几何、权限文案见 README §4.11。

## 历史决策索引
细节与真机输出在 `git log`，只留结论：
- 一–三十：IMAP/下载重试/分组、OFD/XML 与 PDF 解析、金额三层裁决 + CMap、补全 + ZIP、报销与记录、Room、导出导入、UI 收敛（基线 73 封 89 张）。
- 三十一–三十六：取消报销导入/自定义字段/微信 SDK；自动导入报销；R8 keep Jakarta；餐饮兜底 + 未识别日志。
- 三十七–四十三：现场拍照 + 水印；12306 内嵌 XML；12+8 号码与密码区过滤；拍照历史；分享返回清预览。
- 四十四（12-04）：发票临时文件主动清理（三目录，不动 exports/photos/logs）；拍照自定义日期仅进程内有效。
- 四十五（12-18）：本地发票导入（微信分享/手机文件选择 → 独立暂存与预检 → 一票一封 QQ SMTP 自寄 → 重扫邮箱统一产票）。