# 工作助手 · Android 原生版

个人自用的 Android 应用，三个模块共用一个底部导航（默认落在「发票管理」）：

| 模块 | 干什么 |
| --- | --- |
| **发票管理** | QQ 邮箱 IMAP → 筛出带发票附件的邮件 → 下载 PDF/ZIP/OFD → 逐张补全 → 打包 ZIP → 系统分享面板 |
| **报销统计** | 打包成功后自动把发票写入台账（日期/项目/金额/种类/备注），可筛选、编辑、导出 Excel、OSS 备份 |
| **工作记录** | 登记日期/企业/地点/类别/事由/费用，筛选排序、合计、Excel 导入导出、导出模板、OSS 备份 |

底线：金额只用整数「分」、凭据只进加密存储、异常必须可恢复、文件只落应用私有目录。

> **分工**：本文 = 为什么这么做（取舍、证据、边界）；[AGENTS.md](AGENTS.md) = 怎么继续干（硬性规则、常用命令、当前架构、历史决策索引）。接手或重开对话先读 AGENTS 顶部。

**导航**：只想跑起来看 §5；改代码前看 §2 + §4 对应模块；构建/签名问题看 §5.2、§9。

## 1. 前置结论

### 1.1 QQ 邮箱 IMAP

`imap.qq.com:993` 隐式 TLS + IMAP `LOGIN`（用户名是完整邮箱）。密码是 **16 位授权码**，不是 QQ 密码（错则 `NO [AUTHENTICATIONFAILED]`）；OAuth2 走不通（Mail scope 只对审核合作方开放）。网页版必须先开 IMAP，并把「收取选项」改成「**收取全部的邮件**」——默认只给最近 30 天，更早的邮件在协议里根本看不到。

连接层用 Angus Mail 2.0.5（Jakarta Mail 的 Android 可用实现），已验证 Android 10 真机 SSL 993 登录、`BODY.PEEK` 取头部与正文正常，不依赖 `java.awt`。

### 1.2 平台边界

- **只走系统分享面板**（`Intent.ACTION_SEND` + FileProvider）：不接微信 OpenSDK、不配 AppID、不判断 25MB 上限。微信仍在系统面板里，由用户自己选；这样不依赖签名登记，也不受微信文件消息版本差异影响。
- Android only：Web 端没有原始 TCP socket，IMAP 无从谈起；加后端代理代持授权码是另一套安全模型，不做。
- 只申请 `INTERNET`，没有存储、联系人、包可见性权限；分享用 `content://` URI，不读写外部存储。

## 2. 工程结构

单模块 `:app`；根目录另有 `gradle/libs.versions.toml`（版本目录）、`key.properties` + 外部 keystore（签名，不入库）、`local.properties`（只有 `sdk.dir`）、`tools/PdfRegressionSamples.java`（生成金额回归样本）。

```
app/src/main/kotlin/com/example/assistant/
  MainActivity / AssistantApplication / Navigation*   # 入口、冷启动清 archives/、NavKey（Main / Settings / ExportTemplates）
  mail/          InvoiceScanner 编排：IMAP 会话、两阶段扫描、下载、重试、临时文件保留
  invoice/       分组、元数据、PDF 文本、金额/号码裁决、补全、打包（纯 Kotlin）
  reimbursement/ 报销模型、种类关键词、按 key 去重导入、导出
  records/       工作记录模型、筛选/合计、候选、导入导出与模板
  camera/        现场拍照水印：配置模型、九宫格布局、Bitmap 合成、定位、DataStore
  export/        XlsxWriter（通用 OOXML）
  backup/        OSS V1 签名、Http 客户端、探针、两套备份服务
  security/      Tink/Keystore 凭据、日志脱敏
  share/         系统分享面板封装（FileProvider）
  data/          assistant.db / workbench.db / record_settings（DataStore）
  ui/            Compose：main / invoice / reimbursement / records / camera / settings / components / theme
app/src/test/          # JVM 单测（纯 JVM，不引 Robolectric，假实现注入）
app/src/androidTest/   # 真机 instrumentation（默认 assumeTrue 跳过）
app/src/debug/         # 仅 debug：回环地址明文（OSS 头回归）
```

分层原则：`mail/invoice/reimbursement/records/export` 是纯 Kotlin 领域层（可 JVM 直测）；`data/` 管 Room 与 DataStore；`ui/` 只做状态编排与渲染；`backup/ security/ share/` 是外部边界。没有 DI 框架，ViewModel 用 `from(context)` 手工装配。

## 3. 依赖选型

| 依赖 | 版本 | 为什么是它 |
| --- | --- | --- |
| AGP / Gradle / Kotlin / KSP | 9.0.1 / 9.3.1 / 2.3.20 / 2.3.14 | 当前工具链；JDK 17 toolchain；compileSdk/targetSdk 36 |
| Compose BOM + Material3 | 2026.03.01 | 全 Compose，禁止 XML 布局；只用 material-icons-core |
| Navigation3 | 1.0.1 | 三个目的地一个返回栈，`NavDisplay` 足够；不引 Hilt/Nav2 |
| Room | 2.8.5 | 两个库各一套；金额列存分，排序在 SQL |
| DataStore Preferences | 1.3.0 | 扫描参数、OSS 配置、导出模板；键值稳定、可回退默认值 |
| Tink + Android Keystore | 1.24.0 | 授权码 / OSS Secret 的 AEAD 密文（EncryptedSharedPreferences 已弃用） |
| Angus Mail | 2.0.5 | 附件名解码、multipart、`BODY.PEEK` 都靠它；不手写协议 |
| PDFBox-Android | 2.0.27.0 | PDF 文本与字体（CMap）读数 |
| CameraX | 1.7.0 | 现场拍照：实时预览 + 拍照 + 旋转控制；不手写 Camera2 |
| ExifInterface | 1.4.2 | 拍照 JPEG 的 EXIF 方向修正（合成水印前摆正） |
| kotlinx-serialization-json | 1.13.0 | 备份 JSON、导出模板、清单 |
| desugar_jdk_libs | 2.1.5 | minSdk 24 用 `java.time` |

不引 Retrofit/OkHttp：OSS 只有 PUT/GET/DELETE，`HttpURLConnection` 够用且签名头完全可控。不引图片库。定位不用 FusedLocation（本机无 GMS），只用系统 `LocationManager`。

## 4. 关键设计

### 4.1 扫描、筛选与时间范围

两阶段：`fetchRecentMessages` 用 `READ_ONLY` 打开 INBOX，只取**最新 N 封**的 `FLAGS + UID + HEADERS`，按邮件日期（缺失退回接收日期）过滤候选；`uidFetchMessages` 再对候选取全文、枚举附件。

- **`BODY.PEEK` 而非 `BODY`**：裸 `BODY[]` 会置 `\Seen`，「只是扫描」不能把邮件标已读。
- **范围只在已取到的 N 封里筛**：设置页为「不限 / 近 5 天 / 近 7 天 / 起止日期」，N 收敛 50–1000、默认 200；「不限」= 最新 N 封全收，不逐年回看归档。
- **fail-open**：标题/日期解析失败只记日志、保留候选；筛选 bug 最多多看几封，不会静默漏票。
- 附件类型固定 `.pdf/.zip/.ofd/.xml`（OFD/XML 只做元数据、不入包）；同一封里 PDF 与 ZIP 混排按 §4.4 分组，不重复计数。
- 第二阶段按 **5 个 UID 一批** `BODY.PEEK[]`：QQ IMAP 约每 60 秒关一次 folder，整段一次 FETCH 会静默返回 0 个附件，全部一批则一处失效整批作废。

### 4.2 取附件与重试

`FETCH` 必须在**已选中邮箱**的会话上执行（登录 ≠ SELECT）：每个 UID 前都走 `ensureInboxSelected()`；批内任一 UID 取不到（`FolderClosedException` / `BatchIncompleteException` / 结构为空）就关会话，本批已完成的保留，剩余 UID 逐个重试（换新 session 再试一次），仍失败记 warning 继续。

取附件按「部件地址 → 显式 `BODY.PEEK[fetchId]` → 解析树按解码文件名匹配」逐个尝试，每次用服务端声明长度校验字节数。**故意不做**「只有一个二进制部件就当附件」的兜底：那会在服务端没报大小时掩盖寻址错误，交付截断的 PDF。

- **网络**：`RetryPolicy` 800ms → 15s 指数退避 + ±25% 抖动，等待可取消；无抖动会一起打向 QQ 被限流。认证失败、TLS 失败 fail-closed，不重试。
- **连接**：死 socket 重连重登；「第 7 封断了」变成「多一次登录」。
- **文件**：`findCompleteFile()` 同名且字节数吻合才复用，半截文件不当完整。
- **批次**：逐项 settle；中途失败，已完成部分仍可打包/分享。

### 4.3 重名与文件名

「发票.pdf」重复十几次是常态。磁盘上的身份是 **`stableId` 隔离子目录 + 每批清空 + 写原始文件名**；ZIP 内平铺原始文件名，只有跨票重名才加 ` (2)`、` (3)`。`stableId` / `contentHash` 统一取分享原件 PDF 的 SHA-256 前 16 位；同批哈希重复只保留一份并记 warning，不静默丢。`FileNameSanitizer` 剥目录成分、替换非法/控制字符、折叠空白、截 96 字符（CJK 一字 3 字节）、避开 Windows 保留名。

附件名必须先过 `AttachmentFileName.decode`：折行归一（CRLF + 缩进 → 单空格）→ `MimeUtility.decodeText` → trim；扩展名统一走 `AttachmentFileName.extension`。不解码时 RFC 2047 编码名会变成 `pdf?=` 或空串，整封附件被静默丢弃（第三轮曾漏 3 封 4 张票）。

### 4.4 打包：分组与命名

12306 把 PDF + OFD 装在 ZIP 里，所以按「一个 PDF = 一张发票」分组：同目录配对的 OFD/XML 只作元数据来源（`parsedFrom`），OFD 不入包。顶层 PDF 与 ZIP 混排、ZIP 内多个 PDF 都各自产票，不再整体跳过；ZIP 内无 `.pdf/.ofd/.xml`、ZIP 损坏或加密 → 记 warning 并**原样保留该 ZIP**，不产票、不猜内容；ZIP 内条目同名只取第一份并记 warning，条目名做路径穿越防护。**漏发票比多带文件严重**，降级一律「保留原件 + warning」。规则回归 `InvoiceGrouperTest`（14 例）。

打包约束：总大小 > **512MB** 拒绝；`ZipOutputStream` 流式写；单条目 > **40MB** 跳过并提示；取消/失败删 `.part`；写完探测头 `PK\x03\x04` 与尾 `PK\x05\x06` 才交出。

```
所有进入 ZIP 的票金额都能读出 → 发票-共4张-123.00.zip
任一金额为 null              → 发票-共4张.zip      （不写金额，也不写「未知」）
```

「共几张」**只数 PDF**（一个 12306 ZIP 解出 PDF+OFD，按容器数会把 3 报成 4）。**绝不写部分和**：文件名会被当权威数字，少读两张也要等报销被退回才发现。金额按分累加后 /100、固定两位小数。

### 4.5 金额解析

**OFD/XML 优先、PDF 兜底**：`parseMetadata` 读到的字段不再被 PDF 覆盖；`parsePdf` 只补仍为 null 的字段（号码走文件名 → PDF 唯一 20 位数字；金额走下面的三层裁决；日期取开票日期；销售方取 PDF 名称）。类型 1 与「纯视觉 OFD」五字段全部走 PDF。

判据是「一个大写金额 + 该金额能在全文数字里找到」。数字池 = `\d+\.\d{2}` ∪ 带 `¥` 的数字。先归一化（控制字符/全角/`￥` 统一；NUL 换**空格**而非删除，删了会把 `145.28` 粘成假数），再只对 `¥` 后允许拼回被分隔的数字，最后三层裁决：

1. **CMap 读数**：恰好一个字体「大写 + 该字体自己的数字」自证，且与合并文本首个大写不同 → 取它（`CMAP_UPPER`）；两个字体各自自证时不改判，但写 warning 请人工确认。
2. **合并文本**：≥2 个不同大写且恰好一个被全文数字印证 → 取它（`UPPER`）。
3. **兜底**：多个大写无法唯一定位时取第一个（`FALLBACK`）；无大写且多个不同数字 → `null`，不取众数、不猜。

印证必须用**同一字体自己的数字**：合并文本里 542.00 与 582.00 都能各配一个，反而分不开。单个大写一律按大写取，与数字冲突只写日志，不降 `FALLBACK`。

回归样本在 `app/src/androidTest/assets/regression/`：`cmap-conflict.pdf` → **582.00**、`nul-between-glyphs.pdf` → **106.00**。改金额裁决先跑 `RegressionSampleDeviceTest`。

### 4.5.1 项目字段兜底

三层，越靠前越优先；「数电票」由 `InvoiceFallback.isDigitalInvoice` 判定，**不是「有 `parsedFrom` 就算」**：

0. OFD/XML 已给出的项目直接使用，不被 PDF 覆盖；
1. PDF 明细栏能取到 `*分类*品名` → 直接用；明细名允许跨**一个**空行续行（分栏版式会在中间插空行；连续两个空行视为结束，避免粘到下一栏）；
2. 数电票（OFD/XML 真的给出号码或价税合计，且非铁路票）取不到 → `*生产生活服务*餐饮费`；
3. **非数电票**若销售方或文件名命中 `CateringKeywords`（餐饮/餐费/食品/外卖/配送）→ 同样用该固定值，否则保持 `null`。

第 3 层是给类型 1 餐饮票准备的：这类票没有 OFD/XML，原规则下项目恒为 null，列表只能显示「未识别」。判定只看销售方与文件名，不看金额/日期，避免乱猜；PDF 读不出时也会走这一层。

**纯视觉 OFD**（只有 `OFD.xml` + `Content.xml` + 图片，没有 `CustomData` / `CustomTag.xml` / `Attachs`）读出来全是 null；2026-11-29 的滴滴样本就是这种。若仍按数电票处理，PDF 摘要会被整段跳过，五字段全空，项目还会被误标成餐饮费。现在这类票按类型 1 走 PDF：号码/日期/金额/销售方全部从票面取，项目回到 `*运输服务*客运服务费`（报销种类「交通运输」）。

`CateringKeywords` 是唯一词表，报销统计的 `ReimbursementCategory.DINING_KEYWORDS` 直接引用它，所以兜底写进 `project` 后，报销种类必然判成「餐饮」。同名不视为重复，报销模块可手动改备注区分。

### 4.5.2 未识别字段日志

扫描结束后不写任何中间文件；**打包流程结束时**才生成 `files/logs/未识别字段-YYYYMMDD-HHmmss.csv`，只保留最近 10 份。列固定为：

```
文件名,邮件标题,邮件日期,未识别字段,处理方法
```

- 「未识别字段」取**扫描结束时**的缺失快照（打包后字段已被补全，不能再算）。
- 「处理方法」四选一：`手动补全` / `已放弃` / `仍缺失` / `未打包`。
- 编码 UTF-8 + BOM、CRLF、RFC 4180 转义，Excel 双击可直接打开。
- 日志**自动保存**，不需要用户先点导出；写盘成功后首页弹 Snackbar「发现 N 张发票共 M 个字段未识别，日志已保存」，点「查看」用 FileProvider + `ACTION_VIEW`（`text/csv`）直接打开；设备没有 CSV 查看器时自动退化为系统分享面板。
- 首页卡片下方同时保留「查看未识别字段日志 / 导出」两个按钮；文件一直留在私有目录，导出只是可选动作。
- 邮件标题/日期来自 `InvoicePreview.mailSubject` / `mailDate`，在 `downloadAttachments` 阶段回填（reuse 分支也要补），只给日志用，不参与解析。

### 4.6 列表、补全与取消

状态机：`Idle / Scanning / Editing / Packing / Failed`。列表与勾选常驻：扫描成功后才替换列表；扫描取消/失败、补全中取消都保留已扫描结果。

**打包前强制补全**：五字段（号码/日期/项目/金额/销售方）任一为 null 或空白就逐张弹框；保存时仍缺字段不能退出，提示「还有字段为 null，请填写完整或选择放弃」；放弃的票不进列表也不进 ZIP。编辑只改内存，**不写回 PDF/OFD/XML**，也不改 `parsedFrom`；手动改金额标 `AmountSource.MANUAL`。补全后自动打包并直接拉起分享。

**勾选语义**：空集合 = 全部；统计与打包共用 `InvoiceSelection`，合计由 `BundlePlan` 整分累加。**取消**：扫描走 `ReadCancellation` + 关 socket；打包取消先删 `.part` 再回 Idle；解析任务每张票前检查取消标记。

### 4.7 临时文件生命周期

`beginRun()` 每次扫描前清 `invoices/`、`extracted/`、`archives/`；分享受理成功 **90 秒后**删 ZIP（系统面板/微信返回后才读文件），失败保留供「再次分享」，用户取消立即删，冷启动由 `AssistantApplication` 调 `pruneSharedArtifacts()` 兜底。`exports/` 是用户数据，**永远不碰**。

### 4.8 存储、权限与分享

全部在应用私有目录（`filesDir` 及其子目录），不写公共存储。`file_paths.xml` 只映射 `files/archives/`、`exports/`、`logs/` 与 `photos/`，**不写 `<root-path>`**。

`allowBackup="false"`：默认备份会把 Tink 密文还原到没有对应 Keystore 主密钥的设备，读取直接 `InvalidKeyException`。明文只在 `src/debug` 对回环地址放开，供 OSS 头回归测试。

`ShareCoordinator` 只依赖 `SystemShareLauncher`：FileProvider 生成 `content://`，`ACTION_SEND` + `application/zip` 拉起 chooser。返回 `accepted` 只表示面板已受理，不代表对方收到（Android 不回传投递结果）；失败原因从不静默。

### 4.9 错误处理与凭据

- 打包层 `BundleOutcome.Success / Rejected / Failed`：`Rejected` 是参数或体积问题，`Failed` 带原因；两者都落到 `Failed` 状态并给中文文案。
- 分享/备份失败只影响当前动作：不丢列表、不删已有文件，提示里带原因。
- 授权码 / OSS Secret 只存 **DataStore + Tink AES-256-GCM**，密钥集由 Keystore 主密钥包裹（`assistant_credentials_keyset`）；Endpoint/Bucket/Prefix/KeyId 是明文配置，与密文分开。
- **先验证再保存**：IMAP 先真实登录成功才写库；OSS 先写 1 字节 `.oss-probe` 再删，成功才保存 —— 打错不会覆盖可用凭据。
- 日志只打类名、数量、endpoint/bucket/keyId、`maskEmail`/`maskSecret`，不打授权码、Secret、`Authorization`。

### 4.10 工作记录

| 字段 | 类型 | 显示 | 默认 | 筛选 |
| --- | --- | --- | --- | --- |
| 日期 | 日期 | `2026-10-25` | 今天 | 全部/本月/上月/本年/上年/区间 |
| 企业名称 | 文本 | 原样 | 空 | 子串，忽略大小写 |
| 地点 | 文本 | 原样 | 空 | 子串；按当前企业置顶 |
| 报告类别 | 选项 | 原样 | 报告表 | 报告书/报告表（多选） |
| 事由 | 选项（可自定义） | 原样 | 拍照 | 内置 + 历史自定义（多选） |
| 费用 | 货币（分） | `¥1200.00` | 0 | — |
| 备注 | 文本 | 多行 | 空 | — |

内置七字段不可增删改；自定义字段已取消，`extras` 只为兼容旧备份/旧库保留。独立库 `workbench.db`（不动 `assistant.db`），排序 `(date IS NULL), date DESC, id DESC`，编辑 `@Update` 整行写回。编辑用 `AppEditDialog` 弹窗（不做就地编辑），企业/地点共用一个 Autocomplete，地点把当前企业的历史置顶并加「该企业」徽章。

列表是列式横滑表，列宽在 `Dimens` 统一定义。地点列 `columnLocation = 112.dp`（去掉 12dp 列间距后可用 100dp），按 `bodyMedium` 14sp + 0.25sp letterSpacing 计算，6 个汉字约 85.5dp，留约 14dp 余量；100dp 时只剩 2.5dp，字体放大或不同 ROM 就会截断。

- **日期陷阱**：「上月」在 1 月归一到上一年 12 月；区间两端包含、比较前截到零点；不存在的日期（如 `2026-02-30`）必须拒绝入表，不能被 `java.time` 顺延；无日期的行只在「全部」出现。
- **导出**：`.xlsx` 就是装固定 XML 的 ZIP，`XlsxWriter` 直接拼。日期写序列号 + number format，金额写数值保留完整精度，文本用 `inlineStr` 并转义；`cellXfs` 按本工作簿现算；`fills` 至少两项、索引 0 必须存在，否则 Excel 判损坏；列宽自适应（汉字 2 宽，夹 [8,55]），否则中文日期显示成 `###`。
- **模板**：列来源三选一（自动编号 / 字段 / 固定默认值），日期与费用各有格式档；默认模板「工作记录」七列不可删；末行写「合计 / 共 N 条 / 各费用列求和」。存 DataStore，导出文件名 = 模板名（同名覆盖）。从 Excel 建模板只读第一行表头，只生成草稿。
- **导入**：只认第一行表头里的内置七字段 label、精确匹配，列顺序任意、缺列允许、多余列忽略；不猜关键词、不扫前 12 行。行校验：日期不可解析跳过并报行号，企业与地点都空跳过，费用空白按 0，合计行静默跳过 —— 所以「导出 → 导入」是干净往返。**替换全部**先写 `records.before-import.json` 快照，再事务清空 + 插入，可导入行为空时禁止清空；**合并**按七字段全等判重。`.xls` 与加密工作簿按 OLE 头（`D0 CF 11 E0`）拒绝。
- **OSS 备份**：只写 PUT/GET/DELETE，任何请求都不带查询串；一次备份三份 —— `records.json`（最新）、`backups/records-<时间戳>.json`（不可变历史）、`records-manifest.json`（超 20 份删最旧，清理失败不影响成功）。签名细节与空 Content-Type 陷阱见 [AGENTS.md](AGENTS.md)「OSS 备份签名（V1）」。
- **恢复安全网**：恢复是**唯一**能破坏未导出数据的操作，而需要它时往往正是「本地这份是错的」。覆盖前先写 `records.before-restore.json`，面板里的「回退上次恢复」读它；恢复 = 下载 latest → 事务清空 + 插入，无自动合并。
- **批量**：只作用于当前筛选结果，全选只加可见行、全不选清整个集合；合计只描述屏幕上的行（`合计 · 共 N 条 · ¥X`，筛选时加「已筛选」）。备份是**明文 JSON**，只上传用户自己的私有 Bucket —— 这条写在设置页原文。

### 4.11 报销统计

| 字段 | 类型 | 显示 | 编辑 | 筛选 |
| --- | --- | --- | --- | --- |
| 发票号码 | 文本 | 不显示 | ✗ | — |
| 发票文件名 | 文本 | 不显示 | ✗ | — |
| 日期 | 日期 | `2026-09-02` | ✗ | 全部/本年/上年/起止 |
| 项目 | 文本 | 原样 | ✗ | 子串 |
| 金额 | 货币（分） | `¥46.80` | ✗ | — |
| 种类 | 下拉（可自定义） | 原样 | ✔ | 多选 |
| 备注 | 文本 | 原样 | ✔ | — |

- **身份键**：`reimbursementKey()` = `no:号码` → `hash:内容哈希` → `fn:规范化文件名`。同 key **只保留第一条**，不合并字段；号码/文件名不显示，但导出保留（否则导出→导入会丢去重键）。
- **唯一入口**：打包成功后自动导入进入 ZIP 的行（含被跳过的大文件/缺原件条目）；没有手动导入按钮，也不导入「已扫描但没打包」的票。导入只做内存转换，**不写 PDF/OFD/XML**；读不出的字段保持 null，不填今天、不当 0。
- **幂等**：`upsertAll` **不是 REPLACE**——先查 key 是否存在，存在就跳过；再次分享同一张票不会把用户改过的种类/备注覆盖回解析结果。
- **种类**：`guess(项目)` 关键词匹配，交通优先于餐饮，「配送」归餐饮，通用词（如「服务费」）落「其他」；内置三项不可删，自定义无删除入口。
- **刷新与提示**：切到该 tab 时 `refresh()` 重读 Room + recompute，不置 loading；提示「已打包 N 张，已加入报销统计 X 张」，X=0 写「报销统计已是最新」，导入失败只记日志。
- **导出**：固定七列，日期序列号、金额真数字；文件名 `报销统计-<时间戳>.xlsx`。
- **云备份**：`reimbursements.json` + manifest + `backups/reimbursements-<stamp>.json`，与 `records-*` 完全隔离；恢复替换本地全部行，**无回退**。

### 4.12 现场拍照

底部第 4 个 tab，与发票/报销/记录并列。CameraX 取景 + 实时水印预览，拍照后按原图合成水印，再预览确认、分享。

| 水印项 | 规则 |
| --- | --- |
| 标题 | 文本；开启显示时**不能为空**，否则快门被拦下并提示 |
| 日期 | 默认当天，可切「指定日期」；格式 `yyyy-MM-dd` / `yyyy年M月d日` / `yyyy/MM/dd` / `M月d日` |
| 地点 | 文本；开启显示时**不能为空** |
| 经纬度 | `LocationManager`（GPS → NETWORK）自动定位，保留 6 位小数；取不到时**隐藏该行**，不显示假坐标 |
| 布局 | 九宫格位置、小/中/大三档字号（按图片宽度比例）、白/黑/黄、无/描边阴影/半透明黑底 |

- 设置存 DataStore `camera_settings`；字号按**成品宽度**的比例算（3.2% / 4.2% / 5.5%），换分辨率不用重调。
- 成品落 `files/photos/现场拍照-yyyyMMdd-HHmmss.jpg`；长边超过 4096 先按 2 的幂降采样，避免 OOM；按 EXIF 摆正方向后重新编码 JPEG(95)。
- 分享走 `ShareCoordinator`（`image/jpeg`）。系统 chooser 返回后弹「是否录入新的工作记录？」；选「是」切到工作记录 tab，新增弹框的**企业名称 = 水印地点**，日期默认今天。回答完（是或否）清空预览回到取景，**成品文件不删**：接收方可能还在异步读取 URI。
- 预览字号按预览宽度等比缩放，与成片「图片宽度 × fraction」同一比例；拍完才发现没定位到（权限有但还没回调）时提示「定位未完成，水印已省略经纬度」。
- 权限：`CAMERA` + `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`，进入 tab 时一次申请；拒绝相机显示说明卡（可去系统设置），拒绝定位只隐藏经纬度。
- 真机回归 `CameraWatermarkDeviceTest`（`-e assistant.camera true`）：合成图与无水印底图必须有成片像素差异；水印设置写入 DataStore 后原样读回。

## 5. 构建、签名与安装

### 5.1 环境

JDK 17（Gradle toolchain）；SDK 路径写在 `local.properties` 的 `sdk.dir`；首次构建需联网拉依赖，之后可离线。

### 5.2 Release 签名

正式密钥库在仓库**外面**：`C:/Users/Administrator/keys/assistant-release.keystore`（PKCS12，RSA 2048，SHA256withRSA，有效期至 2054-04-09）。`key.properties` 在项目根目录，已被 `.gitignore` 忽略：

```properties
storeFile=C:/Users/Administrator/keys/assistant-release.keystore
storePassword=<口令>
keyAlias=assistant-release
keyPassword=<口令>
```

`app/build.gradle.kts` 读这四项：齐全则建 `release` signingConfig；缺失或为空则**回退 debug 签名并打 warning**（能装，但不能覆盖安装正式包）。换机器时把 keystore 与 `key.properties` 一起拷走，**不要提交进 Git**。密钥丢失重生成后老用户必须卸载重装。

```bash
keytool -genkeypair -v \
  -keystore C:/Users/Administrator/keys/assistant-release.keystore \
  -storetype PKCS12 -alias assistant-release \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Assistant, OU=Mobile, O=Assistant, L=Nanchang, ST=Jiangxi, C=CN"

apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

### 5.3 构建与产物

```bash
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

测试、Lint、真机 instrumentation 的命令与全部入口表见 [AGENTS.md](AGENTS.md)「常用命令」。

release 开 `isMinifyEnabled` / `isShrinkResources`，包是**通用 APK**（未按 ABI 拆分），约 8.4MB；R8 首次约半小时，之后有缓存。版本号在 `app/build.gradle.kts`：对外发版**必须递增 versionCode**，否则同签名覆盖安装会被拒。

### 5.4 安装与转交

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

发给家人/同事：直接传 `app-release.apk`，或仓库里已打好的 `dist/工作助手-1.0.apk`；对方允许「安装未知来源应用」后点开即可。要求 Android 7.0（API 24）及以上，不需要 Google 服务。

> 华为/荣耀若被「纯净模式」拦截，需在设置里关闭或选「仍要安装」。`INTERNET` 是安装期普通权限，应用没有运行时权限弹窗。

### 5.5 应用内首次使用

「发票管理」→ 设置 → 填 QQ 邮箱 + 16 位授权码（会先真实登录）→ 可选填 OSS（写探针验证）→ 回首页选范围与 N → 扫描 → 勾选 → 打包并分享 → 缺字段逐张补全 → 系统面板选微信/QQ/网盘。打包成功自动进「报销统计」；工作记录页可直接新增或导入。

## 6. Android 配置

- 清单只申 `INTERNET`；`<queries>` 只声明 `ACTION_SEND`（不查微信包）；`allowBackup="false"`；`windowSoftInputMode="adjustResize"`。
- FileProvider `${applicationId}.fileprovider`；缺 `file_paths` 映射会报 `Failed to find configured root…`。
- 主题由 Compose 接管，`enableEdgeToEdge()`，页面自行处理 insets；图标 `mipmap-*` 五密度 + adaptive icon。

## 7. 已知限制

- 扫描窗口 = 收件箱最新 N 封（50–1000，默认 200），不翻页回溯；日期范围只在这 N 封里再筛，不扩大窗口。
- QQ IMAP 约每 60 秒关一次 folder；长扫描靠逐段重连兜底，仍可能单封失败（记 warning 继续）。
- 发票解析是启发式：无大写金额、号码不唯一时按规则留 null，宁可让用户补全，不猜。
- 分享只表示面板受理，不确认对方收到；微信文件大小上限由微信自己决定。
- 报销统计不提供 Excel 导入（已取消），恢复无回退；工作记录自定义字段已取消。
- 单机使用：无登录、无云同步；换机靠 OSS 备份或 Excel 导出。
- R8 下 PDFBox 的 JPEG2000 解码器不打包（`-dontwarn com.gemalto.jp2.**`），含 JPX 图像的 PDF 文本提取会退化。

## 8. 安全与隐私

- **密钥**：仓库无任何口令/授权码/Secret；`key.properties` 与 `*.keystore` 被忽略；凭据运行时输入，Tink AEAD 加密后存 DataStore，密钥集由 Keystore 包裹。
- **传输**：IMAP 只连 `imap.qq.com:993` 隐式 TLS；OSS 走 HTTPS；release 不允许明文。
- **数据**：全部私有目录；`allowBackup="false"`；卸载即清；分享用临时 `content://` 授权；`archives/` 的 ZIP 90 秒后删除。
- **第三方**：不接微信 SDK、不接统计/广告 SDK；除用户自己的 OSS 外不发任何请求。

## 9. 故障排查

- **登录失败** `NO [AUTHENTICATIONFAILED]`：授权码错/失效，或网页版没开 IMAP；不是 QQ 密码。
- **扫描结果远少于网页版**：QQ「收取选项」不是「收取全部的邮件」；或 N 太小、日期范围太窄。看日志 `phase1 total=… candidates=…`。
- **某封邮件附件为 0**：多为 folder 被服务端关闭；看 `FolderClosedException` warning，重扫一次通常恢复。
- **金额/项目显示「未识别」**：该票没有可读的大写金额或字段格式特殊；餐饮票会按销售方/文件名兜底项目，仍为「未识别」时打包前补全即可，不要改解析规则硬猜。打包结束后看 `files/logs/未识别字段-*.csv` 可定位具体是哪张、缺什么。
- **打包按钮没反应/列表为空**：勾选集为空表示「全部」；扫描结果为 0 先查筛选条件与 N。
- **安装被拒**：`INSTALL_FAILED_UPDATE_INCOMPATIBLE` = 签名不同，先卸载；`versionCode` 没递增也会拒。
- **装完闪退**：确认 Android ≥ 7.0；看 `adb logcat -s AndroidRuntime`，R8 相关问题优先查 `proguard-rules.pro`。
- **OSS `SignatureDoesNotMatch`**：Bucket 必须私有、KeyId/Secret 同一 RAM 用户、手机时间准确；无 body 请求的空 Content-Type 必须显式写。
- **OSS 探针失败**：Endpoint 要带 `https://`；Bucket 与 Region 不一致会 `NoSuchBucket`；缺 Put/Get/DeleteObject 会 `AccessDenied`。
- **恢复后数据不对**：工作记录用「回退上次恢复」；报销恢复无回退，恢复前先自己导一份。
- **Excel 打不开**：先跑 `./gradlew testDebugUnitTest --tests "*ExcelOoxmlTest"`；日期显示成 5 位数说明写成了数字而不是序列号+格式。
- **构建卡住**：看 `~/.gradle` 是否有停止增长的下载；`configuration-cache` 报错时先 `./gradlew --stop`。
