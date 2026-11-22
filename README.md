# 工作助手 · Android 原生版

个人自用的 Android 应用，三个模块共用一个底部导航（默认落在「发票管理」）：

| 模块 | 干什么 |
| --- | --- |
| **发票管理** | QQ 邮箱 IMAP → 筛出带发票附件的邮件 → 下载 PDF/ZIP/OFD → 逐张补全 → 打包 ZIP → 系统分享面板 |
| **报销统计** | 打包成功后自动把发票写入台账（日期/项目/金额/种类/备注），可筛选、编辑、导出 Excel、OSS 备份 |
| **工作记录** | 登记日期/企业/地点/类别/事由/费用，筛选排序、合计、Excel 导入导出、导出模板、OSS 备份 |

底线：金额只用整数「分」、凭据只进加密存储、异常必须可恢复、文件只落应用私有目录。

> **分工**：本文 = 为什么这么做（取舍、证据、边界）；[AGENTS.md](AGENTS.md) = 怎么继续干（硬性规则、常用命令、每轮进度）。接手或重开对话先读 AGENTS 顶部。

**导航**：只想跑起来看 §5；改代码前看 §2 结构 + §4 对应模块；构建/签名问题看 §5.2、§9。

## 1. 前置结论

### 1.1 QQ 邮箱 IMAP

`imap.qq.com:993` 隐式 TLS + IMAP `LOGIN`（用户名是完整邮箱）。密码是 **16 位授权码**，不是 QQ 密码（错则 `NO [AUTHENTICATIONFAILED]`）；OAuth2 走不通（Mail scope 只对审核合作方开放）。网页版必须先开启 IMAP 服务，并把「收取选项」改成「**收取全部的邮件**」——默认只给最近 30 天，更早的邮件在协议里根本看不到。

连接层用 Angus Mail 2.0.5（Jakarta Mail 的 Android 可用实现），已验证 Android 10 真机 SSL 993 登录、`BODY.PEEK` 取头部与正文正常，不依赖 `java.awt`。

### 1.2 分享与平台边界

- **只走系统分享面板**（`Intent.ACTION_SEND` + FileProvider）。不接入微信 OpenSDK、不配置 AppID、不判断 25MB 上限；微信仍会出现在系统面板里，由用户自己选。这样不依赖签名登记，也不受微信文件消息版本差异影响。
- Android only。Web 端没有原始 TCP socket，IMAP 无从谈起；加后端代理代持授权码是另一套安全模型，不做。
- 应用只申请 `INTERNET`，没有存储、联系人、包可见性权限；分享用 `content://` URI，不需要读写外部存储。

## 2. 工程结构

```
settings.gradle.kts / build.gradle.kts      # 单模块 :app，rootProject.name = 工作助手
gradle/libs.versions.toml                   # 版本目录（AGP/Kotlin/Compose/Room…）
gradle.properties                           # JVM 2G、build cache、configuration cache
local.properties                            # sdk.dir（不入库）
key.properties                              # release 签名配置（不入库，见 §5.2）
app/
  build.gradle.kts                          # applicationId、签名、R8、依赖
  proguard-rules.pro                        # 仅 PDFBox 可选 JP2 解码器的 -dontwarn
  src/main/AndroidManifest.xml              # INTERNET、FileProvider、allowBackup=false
  src/main/res/                             # 图标、主题、strings（应用名「工作助手」）、file_paths
  src/debug/                                # 仅 debug：127.0.0.1/localhost 明文（OSS 头回归测试用）
  src/main/kotlin/com/example/assistant/
    MainActivity.kt                         # ComponentActivity + edge-to-edge + Compose
    AssistantApplication.kt                 # 冷启动清理 archives/ 残留 ZIP
    Navigation.kt / NavigationKeys.kt       # Navigation3：Main / Settings / ExportTemplates
    mail/                                   # IMAP 会话、两阶段扫描、下载、重试、临时文件保留
    invoice/                                # 发票分组、元数据/金额/号码解析、补全、打包
    reimbursement/                          # 报销领域层：记录、筛选、种类、导出、分享导入
    records/                                # 工作记录领域层：字段、筛选、导入、导出、模板
    export/                                 # 通用 OOXML（.xlsx）写入器
    backup/                                 # OSS V1 签名、Http 客户端、探针、两套备份服务
    security/                               # Tink/Keystore 加密、IMAP 凭据存储、日志脱敏
    share/                                  # 系统分享面板封装（FileProvider）
    data/                                   # Room（assistant.db / workbench.db）、DataStore 配置、Repository
    ui/                                     # Compose：main / invoice / reimbursement / records / settings / components / theme
  src/test/                                 # JVM 单测（Robolectric 不引，纯 JVM + 依赖注入假实现）
  src/androidTest/                          # 真机 instrumentation（默认 assumeTrue 跳过）
tools/PdfRegressionSamples.java             # 生成金额裁决回归样本（cmap-conflict / nul-between-glyphs）
```

分层原则：`mail/invoice/reimbursement/records/export` 是纯 Kotlin 领域层（可 JVM 直测）；`data/` 管 Room 与 DataStore；`ui/` 只做状态编排与渲染；`backup/ security/ share/` 是外部边界。没有 DI 框架，ViewModel 用 `from(context)` 手工装配。

## 3. 依赖选型

| 依赖 | 版本 | 理由 |
| --- | --- | --- |
| AGP / Gradle / Kotlin / KSP | 9.0.1 / 9.3.1 / 2.3.20 / 2.3.14 | 当前工具链；JDK 17 toolchain；compileSdk/targetSdk 36 |
| Compose BOM + Material3 | 2026.03.01 | 全 Compose，禁止 XML 布局；只用 material-icons-core（extended 已删，见 AGENTS 第三十轮） |
| Navigation3 | 1.0.1 | 三个目的地、一个返回栈，`NavDisplay` 足够；不引 Hilt/Nav2 |
| Room | 2.8.5 | 报销 / 工作记录各一个库；金额列存分（Int），查询排序在 SQL |
| DataStore Preferences | 1.3.0 | 扫描参数、OSS 配置、导出模板；键值稳定、可回退默认值 |
| Tink + Android Keystore | 1.24.0 | 授权码 / OSS Secret 的 AEAD 密文；密钥集由 Keystore 主密钥包裹（EncryptedSharedPreferences 已弃用） |
| Angus Mail | 2.0.5 | IMAP 附件名解码、multipart、`BODY.PEEK` 都靠它；不手写协议 |
| PDFBox-Android | 2.0.27.0 | PDF 文本与字体（CMap）读数；金额大写、号码、日期都从文本层取 |
| kotlinx-serialization-json | 1.13.0 | 备份 JSON、导出模板、清单 |
| desugar_jdk_libs | 2.1.5 | minSdk 24 用 `java.time` |

不引 Retrofit/OkHttp：OSS 只有 PUT/GET/DELETE 三个方法，`HttpURLConnection` 足够且签名头完全可控。不引图片库（本应用几乎不显示图片）。金额一律 `Int`（分），`(元 * 100).roundToInt()` 是唯一入口，禁止 Double 累加。

## 4. 关键设计

### 4.1 扫描、筛选与时间范围

两阶段：

1. `fetchRecentMessages(limit, range)`：`INBOX` 以 `READ_ONLY` 打开，取**最新 N 封**（`start = total - limit + 1`），`FetchProfile` 只带 `FLAGS + UID + HEADERS`，逐封按邮件日期（缺失退回接收日期）过滤出候选 UID。
2. `uidFetchMessages(candidates)`：只对候选逐封 `BODY.PEEK[]` 拉全文，枚举附件。

- **`BODY.PEEK` 而非 `BODY`**：裸 `BODY[]` 会置 `\Seen`，「只是扫描」不能把邮件标已读。
- **范围**：设置页只有「不限 / 近 5 天 / 近 7 天 / 起止日期」；N 收敛到 50–1000，默认 200。范围只筛**已取到的那 N 封**，不改变取数窗口；「不限」= 最新 N 封全收，不会逐年回看更早的归档。
- **fail-open**：标题/日期解析失败只记日志、保留候选；筛选 bug 最多多看几封，不会静默漏票。
- 附件类型固定 `.pdf` / `.zip` / `.ofd` / `.xml`（OFD/XML 只做元数据，不入包）；同封邮件有 PDF 又有 ZIP 时按 §4.5.1 分组，不重复计数。
- 第二阶段**逐封** FETCH 而不是一次 FETCH 全部：QQ IMAP 大约每 60 秒关一次 folder，整段 FETCH 会静默返回 0 个附件。

### 4.2 取附件字节

`FETCH` 必须在**已选中邮箱**的会话上执行（登录 ≠ SELECT）。每个 UID 前都走 `ImapSession.ensureInboxSelected()`；遇到 `FolderClosedException` 关掉会话、换新会话**重试该 UID 一次**，仍失败记 warning 继续下一封。

取附件按「部件地址 → 显式 `BODY.PEEK[fetchId]` → 解析树按解码后的文件名匹配」逐个尝试，每次都用服务端声明长度校验字节数。故意不做「只有一个二进制部件就当附件」的兜底：那会在服务端没报大小时掩盖寻址错误，交付截断的 PDF。

附件名必须先过 `AttachmentFileName.decode`：折行归一（CRLF + 缩进 → 单空格）→ `MimeUtility.decodeText` → trim；扩展名统一走 `AttachmentFileName.extension`。不解码时 RFC 2047 编码名会变成 `pdf?=` 或空串，整封附件被静默丢弃（第三轮曾漏 3 封 4 张票）。

### 4.3 断点与重试

- **网络**：`RetryPolicy` 800ms → 15s 指数退避 + ±25% 抖动，等待可取消；无抖动会一起打向 QQ 被限流。
- **连接**：死 socket 重连重登；「第 7 封断了」变成「多一次登录」。
- **文件**：`findCompleteFile()` 同名且字节数吻合才复用，半截文件不当完整；下载索引记在 `download-index.json`。
- **批次**：逐项 settle；中途失败，已完成部分仍可打包/分享。

### 4.4 重名与文件名

「发票.pdf」重复十几次是常态。真正的身份是 **`stableId` 隔离子目录 + 每批清空 + 写原始文件名**，不靠 `(1)`、`(2)` 后缀。`FileNameSanitizer` 剥目录成分、替换非法/控制字符、折叠空白、截 96 字符（CJK 一字 3 字节）、避开 Windows 保留名。

`stableId` / `contentHash` 统一取分享原件 PDF 的 SHA-256 前 16 位；同批哈希重复只保留一份并记 warning，不静默丢。

### 4.5 压缩包、金额与发票列表

打包前先算总大小，超过 **512MB** 拒绝；`ZipOutputStream` 流式写，单条目超过 **40MB** 跳过并提示；取消/失败删 `.part`；写完探测头 `PK\x03\x04` 与尾 `PK\x05\x06` 才交出。条目名固定 `<stableId>/<原始文件名>`。

#### 4.5.1 嵌套 ZIP

12306 把 PDF + OFD 装在 ZIP 里。分组规则（`InvoiceGrouper`，回归 `InvoiceGrouperTest` 14 例）：

- 一个 PDF = 一张发票；同目录配对 OFD/XML 作为元数据来源（`parsedFrom`），OFD 默认不入包。
- 顶层 PDF 与 ZIP 混排、ZIP 内多个 PDF 都按上述规则各自产票，不再整体跳过。
- ZIP 内没有 `.pdf/.ofd/.xml`、ZIP 损坏或加密 → 记 warning 并**原样保留该 ZIP**，不产票、不猜内容。
- ZIP 内条目同名 → 只取第一份并记 warning；条目名做路径穿越防护。

漏发票比多带文件严重，所以降级一律「保留原件 + warning」。

#### 4.5.2 命名

```
所有进入 ZIP 的票金额都能读出 → 发票-共4张-123.00.zip
任一金额为 null              → 发票-共4张.zip      （不写金额，也不写「未知」）
```

「共几张」**只数 PDF**（一个 12306 ZIP 解出 PDF+OFD，按容器数会把 3 报成 4）。**绝不写部分和**：文件名会被当权威数字，少读两张也要等报销被退回才发现。金额按分累加后 /100、固定两位小数。

#### 4.5.3 金额解析

判据是「一个大写金额 + 该金额能在全文数字里找到」。数字池 = `\d+\.\d{2}` ∪ 带 `¥` 的数字。先归一化（控制字符/全角/`￥` 统一；NUL 换**空格**而非删除，删了会把 `145.28` 粘成假数），再只对 `¥` 后允许拼回被分隔的数字（最多两位小数），最后三层裁决：

1. **CMap 读数**：恰好一个字体「大写 + 该字体自己的数字」自证，且与合并文本首个大写不同 → 取它（`CMAP_UPPER`）；两个字体各自自证时不改判，但写 warning 请人工确认。
2. **合并文本**：≥2 个不同大写且恰好一个被全文数字印证 → 取它（`UPPER`）。
3. **兜底**：多个大写无法唯一定位时取第一个（`FALLBACK`）；无大写且多个不同数字 → `null`，不取众数、不猜。

印证必须用**同一字体自己的数字**：合并文本里 542.00 与 582.00 都能各配一个，反而分不开。单个大写一律按大写取，与数字冲突只写日志，不降 `FALLBACK`。

回归样本在 `app/src/androidTest/assets/regression/`：`cmap-conflict.pdf` → **582.00**、`nul-between-glyphs.pdf` → **106.00**，由 `tools/PdfRegressionSamples.java` 生成。改金额裁决先跑 `RegressionSampleDeviceTest`。

#### 4.5.4 列表、补全与取消

状态机（`InvoiceReviewViewModel`）：`Idle / Scanning / Editing / Packing / Failed`。列表与勾选常驻：扫描成功后才替换列表；扫描取消/失败、补全中取消都保留已扫描结果。

**打包前强制补全**：五字段（号码/日期/项目/金额/销售方）任一为 null 或空白，逐张弹 `InvoiceEditDialog`；保存时仍缺字段不能退出，提示「还有字段为 null，请填写完整或选择放弃」；放弃的票不进列表也不进 ZIP。编辑只改内存，**不写回 PDF/OFD/XML**，也不改 `parsedFrom`；手动改金额标 `AmountSource.MANUAL` 并打日志。补全完成后自动打包并直接拉起系统分享，不再单独点「确认分享」。

**勾选语义**：空集合 = 全部；统计与实际打包共用 `InvoiceSelection`，合计由 `BundlePlan` 整分累加，任一 null 不写部分和。

**取消**：扫描走 `ReadCancellation` + 关闭 socket；打包取消先删 `.part` 再回 Idle，提示「已取消打包」。已启动的解析任务每张票前检查取消标记。

#### 4.5.5 临时文件生命周期

`beginRun()` 每次扫描前清 `invoices/`、`extracted/`、`archives/`；分享受理成功 **90 秒后**删 ZIP（系统面板/微信返回后才读文件），失败保留，用户取消立即删，冷启动由 `AssistantApplication` 调 `pruneSharedArtifacts()` 兜底。`exports/` 是工作记录/报销的用户数据，**永远不碰**。

### 4.6 存储与权限

全部在应用私有目录（`filesDir` 及其子目录），不写公共存储。清单只申请 `INTERNET`；分享用 `${applicationId}.fileprovider`，`file_paths.xml` 只映射 `files/archives/`，**不写 `<root-path>`**。

`allowBackup="false"`：默认备份会把 Tink 密文还原到没有对应 Keystore 主密钥的设备，读取直接 `InvalidKeyException`。`usesCleartextTraffic` 走平台默认（release 不允许明文）；只有 `src/debug` 的 `network_security_config.xml` 为回环地址放开明文，供 OSS 头回归测试使用。

### 4.7 分享

`ShareCoordinator` 只依赖 `SystemShareLauncher`：`AndroidSystemShareLauncher` 用 FileProvider 生成 `content://` URI，`Intent.ACTION_SEND` + `application/zip` 拉起 chooser。返回 `accepted` 只表示系统面板已受理，不代表对方已收到（Android 不回传投递结果）。失败原因从不静默。

### 4.8 错误处理

- IMAP/网络层：`RetryPolicy` 只管可重试错误（超时、断连、5xx 类）；认证失败、TLS 失败 fail-closed，不重试。
- 打包层：`BundleOutcome.Success / Rejected / Failed`，`Rejected` 是参数或体积问题，`Failed` 带原因；两者都落到 `Failed` 状态并给中文文案。
- 分享/备份失败只影响当前动作：不丢列表、不删已有文件，提示里带原因。
- 日志统一 `Log.i/w`，只打类名、数量、endpoint / bucket / keyId、maskEmail；不打授权码、Secret、`Authorization`。

### 4.9 凭据与密钥

授权码 / OSS Secret 只存 **DataStore + Tink AES-256-GCM**，密钥集由 Android Keystore 主密钥包裹后写入独立 SharedPreferences（`assistant_credentials_keyset`）。Endpoint / Bucket / Prefix / KeyId 是明文配置，与密文分开存放。

- **先验证再保存**：IMAP 先真实登录 `imap.qq.com:993` 成功才写库；OSS 先写 1 字节 `.oss-probe` 再删，成功才保存。打错不会覆盖可用凭据。
- 日志只用 `maskEmail`（`4***@qq.com`）/ `maskSecret`（只报长度）。
- 设置页可单独清除全部凭据；卸载即清。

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

内置七字段不可增删改；自定义字段功能已取消，`extras` 仅为兼容旧备份/旧库保留，不再提供编辑入口。

#### 4.10.1 存储：Room

独立库 `workbench.db`（不动 `assistant.db`），表 `records`：自增 `id` + 七个内置字段投影列（`feeCents` 存分）+ `extras` JSON。排序 `(date IS NULL), date DESC, id DESC`；`@Update` 整行写回；关库重开数据不丢。

#### 4.10.2 日期筛选易错点

「上月」在 1 月归一到上一年 12 月，不是空结果；区间两端包含，比较前一律截到零点；不存在的日期（如 `2026-02-30`）必须拒绝入表，不能被 `java.time` 顺延到 3 月 2 日；无日期的行只在「全部」出现。

#### 4.10.3 编辑窗

六字段用 `AppEditDialog`，不做就地编辑。企业名称与地点用同一个 `ExposedDropdownMenuBox` Autocomplete：输入即时过滤，点外部收起，地点把当前企业的历史置顶并加「该企业」徽章；事由下拉含历史自定义 + 「自定义…」；费用 `¥` 前缀 + 小数键盘，留空按 0，解析不出拒绝保存并留在弹窗；日期走日期选择器。

#### 4.10.4 导出 Excel 与模板

`.xlsx` 就是装固定 XML 的 ZIP，`XlsxWriter` 直接拼 `[Content_Types].xml`、rels、workbook、styles、sheet：

- 日期写**序列号 + number format**，不写文本；金额写数字，`<v>` 保留完整精度；文本用 `t="inlineStr"`，转义 `& < > " '` 并剔除禁用控制字符。
- `cellXfs` 索引按本工作簿实际格式现算，禁止硬编码；`fills` 至少两项、索引 0 必须存在，否则 Excel 判损坏。
- 表头加粗 + 冻结首行；列宽按内容自适应（汉字 2 宽，夹 [8,55]），否则中文日期显示成 `###`。

**模板**：`ExportTemplate(name, columns)`，列来源三选一——自动编号 / 记录字段 / 固定默认值；日期可配 `yyyy/yy`、`mm/m`、`dd/d`、`m月d日` 等，费用四档 `1200 / 1,200 / 1200.00 / ¥1,200.00`。默认模板「工作记录」七列，不可删除。末行：自动编号列写「合计」、第一个非费用非自动编号列写「共 N 条」、每个费用列求和。模板存 DataStore `record_export_templates`，JSON `{version:1, templates:[...]}`。导出文件名 = 模板名 + `.xlsx`，同名覆盖；不走模板的旧导出用 `工作记录-<时间戳>.xlsx`。

**从 Excel 建模板**：只读第一张表第一行表头，`序号` → 自动编号，内置七字段 label → 记录列，其余非空表头 → 保留标题的空默认值列；只生成草稿，保存才落库。

#### 4.10.5 导入 Excel

只支持本应用导出的文件：表头固定第一行、列名为内置七字段 label、**精确匹配**；列顺序任意、缺列按 null/默认值、多余列忽略；不猜关键词、不扫前 12 行。一个内置 label 都没有 →「不是工作记录的导出文件」。

行校验：日期不可解析跳过并报行号；企业名称与地点都空跳过；费用空白按 0、非数字按 0 并提示；「合计 / 共 N 条」行静默跳过，所以「导出 → 导入」是干净往返。导入前二选一：

- **替换全部**：先写 `records.before-import.json` 快照，再 `@Transaction` 清空 + 插入，失败回滚；没有任何可导入行时禁止清空本地。
- **合并**：日期 + 企业 + 地点 + 类别 + 事由 + 费用 + 备注七字段完全相同视为重复跳过，任一项不同保留。

`.xls` 与加密工作簿按 OLE 头（`D0 CF 11 E0`）拒绝，不能当普通 ZIP 解析。

#### 4.10.6 OSS 备份

只用到 PUT/GET/DELETE，且**任何请求都不带查询串**；待签串 `VERB\nContent-MD5\nContent-Type\nDate\n/<bucket>/<key>`。一次备份写三份：`records.json`（固定键最新状态）、`backups/records-<时间戳>.json`（不可变历史）、`records-manifest.json`（清单超 20 份删最旧；清理失败不影响成功）。

- `Content-MD5` 是 body MD5 的 **base64**，不是 hex；空 Content-Type 也必须参与签名。
- 无 body 的 GET/DELETE 必须**显式**写空 `Content-Type`：Android 的 `HttpURLConnection` 对 DELETE 仍会补 `application/x-www-form-urlencoded`，OSS 按收到的头算签名 → `403 SignatureDoesNotMatch`（回归 `OssHeaderDeviceTest`）。
- `Date` 手写英文 RFC 1123 GMT，不用默认 `Locale`（中文环境会写出中文星期）。
- 备份面板在「工作记录」标题栏云朵按钮里：状态、立即备份、从云端恢复、回退上次恢复、OSS 配置（复用设置页同一份 `record_settings`）。

#### 4.10.7 恢复安全网

恢复是**唯一**能破坏未导出数据的操作，而需要它时往往正是「本地这份是错的」。`restoreFrom()` 覆盖前先写 `records.before-restore.json`，面板里的「回退上次恢复」读它。恢复 = 下载 latest → 事务清空 + 插入，无自动合并。

#### 4.10.8 批量、合计与隐私

批量模式只作用于**当前筛选结果**：全选只加可见行，全不选清整个集合；删除一次 `deleteByIds`，导出所选按表格顺序写文件。底部合计只描述屏幕上的行：`合计 · 共 N 条 · ¥X`，筛选时加「已筛选」。

记录只在私有目录；备份是**明文 JSON**，只上传用户自己的私有 Bucket，不经第三方 —— 这两条写在设置页原文。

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

- **身份键**：`InvoicePreview.reimbursementKey()` = `no:号码` → `hash:内容哈希` → `fn:规范化文件名`。同 key **只保留第一条**，不合并字段；号码/文件名不显示，但导出保留（否则导出→导入会丢去重键）。
- **唯一入口**：发票打包成功后由 `InvoiceReviewViewModel` 自动导入 `BundleResult.plan.rows`（即进入 ZIP 的行，含被跳过的大文件/缺原件条目）。没有手动导入按钮，也不导入「已扫描但没打包」的票。导入只做内存转换，**不写 PDF/OFD/XML**；日期/项目/金额读不出保持 null，不填今天、不当 0。
- **幂等**：Room `upsertAll` **不是 REPLACE**——先查 key 是否存在，存在就跳过；再次分享同一张票不会把用户改过的种类/备注覆盖回解析结果。
- **提示**：分享受理后「已打包 N 张，已加入报销统计 X 张」；X=0 写「已打包 N 张（报销统计已是最新）」。导入失败只记日志，不影响打包与分享。
- **刷新**：切到「报销统计」tab 时 `refresh()` 重读 Room + recompute，不置 loading；首屏/恢复才走 `reload()`。
- **种类**：`ReimbursementCategory.guess(项目)` 关键词匹配，交通优先于餐饮，「配送」归餐饮，通用词（如「服务费」）落「其他」。内置三项（交通运输/餐饮/其他）不可删；自定义从编辑弹窗下拉最下方「自定义」新增，无删除入口。
- **筛选**：日期（全部/本年/上年/起止）、项目子串、种类多选；折叠状态不丢筛选。
- **导出**：固定七列（文件名 / 号码 / 日期 / 项目 / 金额 / 种类 / 备注），日期序列号、金额真数字；文件名 `报销统计-<时间戳>.xlsx`，同一秒重复导出加序号。
- **云备份**：`reimbursements.json`、`reimbursements-manifest.json`、`backups/reimbursements-<stamp>.json`，与工作记录的 `records-*` 完全隔离；恢复替换本地全部报销行，**无回退**。

## 5. 构建、签名与安装

### 5.1 环境

- JDK 17（Gradle toolchain）；Android SDK 路径写在 `local.properties` 的 `sdk.dir`。
- Gradle 9.3.1（wrapper）/ AGP 9.0.1 / Kotlin 2.3.20 / KSP 2.3.14。
- 首次构建需要联网拉依赖；之后可离线（Gradle cache 已开）。

### 5.2 Release 签名

正式密钥库在仓库**外面**：`C:/Users/Administrator/keys/assistant-release.keystore`（PKCS12，RSA 2048，SHA256withRSA，有效期至 2054-04-09）。`key.properties` 在项目根目录，已被 `.gitignore` 忽略，格式：

```properties
storeFile=C:/Users/Administrator/keys/assistant-release.keystore
storePassword=<口令>
keyAlias=assistant-release
keyPassword=<口令>
```

`app/build.gradle.kts` 会读这四项：齐全则创建 `release` signingConfig；缺失或为空则 **回退 debug 签名并打 warning**（能装，但不是正式签名，不能覆盖安装正式包）。换机器时把 keystore 与 `key.properties` 一起拷走即可，**不要提交进 Git**。

重新生成（仅当密钥丢失、且接受老用户必须卸载重装时）：

```bash
keytool -genkeypair -v \
  -keystore C:/Users/Administrator/keys/assistant-release.keystore \
  -storetype PKCS12 -alias assistant-release \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Assistant, OU=Mobile, O=Assistant, L=Nanchang, ST=Jiangxi, C=CN"
```

核对签名（口令从 `key.properties` 取，不要贴到聊天/日志）：

```bash
keytool -list -v -keystore C:/Users/Administrator/keys/assistant-release.keystore -alias assistant-release
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

### 5.3 构建与产物

```bash
# Debug（开发自用）
./gradlew :app:assembleDebug
# 产物 app/build/outputs/apk/debug/app-debug.apk

# Release（正式签名 + R8 + 资源压缩）
./gradlew :app:assembleRelease
# 产物 app/build/outputs/apk/release/app-release.apk
```

release 开启 `isMinifyEnabled` / `isShrinkResources`，规则 `proguard-android-optimize.txt` + 项目 `proguard-rules.pro`。包是**通用 APK**（未按 ABI 拆分），arm64 / armv7 手机都能装，体积约 8.4MB。R8 首次构建在 4GB 内存机器上要半小时左右，之后有缓存会快很多；内存紧张时先关掉其他 JVM/IDE。

版本号在 `app/build.gradle.kts`：`versionCode = 1`、`versionName = "1.0"`。每次对外发版**递增 versionCode**，否则同签名覆盖安装会被系统拒绝。

### 5.4 安装与转交

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

发给家人/同事：直接传 `app-release.apk`，或本仓库已打好的 `dist/工作助手-1.0.apk`（8,402,821 字节）；对方在手机上允许「安装未知来源应用」后点开即可。要求 Android 7.0（API 24）及以上；不需要 Google 服务。需要核对完整性时用 `sha256sum`（Windows 可用 `certutil -hashfile <文件> SHA256`）。

> 华为/荣耀等机型装完若被「纯净模式」拦截，需在系统设置里关闭纯净模式或选择「仍要安装」。`INTERNET` 是安装期普通权限，应用没有运行时权限弹窗。

### 5.5 应用内首次使用

1. 「发票管理」→ 右上「设置」→ 填 QQ 邮箱 + 16 位授权码 → 保存（会先真实登录验证）。
2. 同页可填 OSS（Endpoint / Bucket / Prefix / AccessKey）→ 保存（写 1 字节探针验证）。只做本地使用可跳过。
3. 回首页选范围与「扫描最近 N 封」→「扫描邮箱」→ 勾选 →「打包并分享」→ 缺字段的票逐张补全 → 系统面板选微信/QQ/网盘等。
4. 打包成功自动进「报销统计」；工作记录页可直接新增或从 Excel 导入。

### 5.6 测试

```bash
# JVM 单测：49 个测试类 / 299 个用例（8 个 @Ignore，实际执行 291 个，0 失败）
./gradlew testDebugUnitTest

# 单个类 / 单个方法
./gradlew testDebugUnitTest --tests "com.example.assistant.invoice.InvoiceGrouperTest"

# Lint
./gradlew lintDebug

# 构建测试 APK
./gradlew :app:assembleDebugAndroidTest
```

真机 instrumentation 默认 `assumeTrue` 跳过，必须带 `-e <flag> true` 才跑（华为机需亮屏解锁，否则 InstallStaging 挂起）：

```bash
MSYS_NO_PATHCONV=1 adb shell am instrument -w \
  -e class com.example.assistant.invoice.InvoiceBundleDeviceTest \
  -e assistant.bundle true -e limit 100 \
  -e from 2026-06-01 -e to 2026-07-31 \
  com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
```

主要入口：`InvoiceScannerDeviceTest`（`assistant.scan`）、`InvoiceBundleDeviceTest`（`assistant.bundle`）、`InvoicePackShareDeviceTest`（`assistant.pack.share`）、`InvoicePackCancelDeviceTest`（`assistant.pack.cancel`）、`InvoiceScanCancelDeviceTest`（`assistant.scan.cancel`）、`InvoiceScanSettingsDeviceTest`（`assistant.scan.settings`）、`RegressionSampleDeviceTest`（`assistant.regression`）、`OssHeaderDeviceTest`（`assistant.oss.headers`）、`RecordsImportDeviceTest`（`assistant.records.import`）、`RecordsBackupRealDeviceTest`（`assistant.backup.real`）。

## 6. Android 配置

- `AndroidManifest.xml`：只申 `INTERNET`；`<queries>` 只声明 `ACTION_SEND`（不查微信包）；`allowBackup="false"`；`windowSoftInputMode="adjustResize"`。
- FileProvider `${applicationId}.fileprovider`，`file_paths.xml` 只映射 `files/archives/`；缺映射会报 `Failed to find configured root…`。
- 主题 `@style/Theme.` 由 Compose 接管；`enableEdgeToEdge()`，页面自行处理 insets。
- 图标 `mipmap-*` 五密度 + adaptive icon（`mipmap-anydpi-v26`）。
- `src/debug` 的 network security config **只**给 `127.0.0.1`/`localhost` 开明文，release 不含该配置。

## 7. 已知限制

- 扫描窗口 = 收件箱最新 N 封（50–1000，默认 200），不翻页回溯；更早的邮件只能把 N 调大，最多看到最近 1000 封，再多就扫不到。日期范围只是在这 N 封里再筛，不会扩大窗口。
- QQ IMAP 大约每 60 秒关一次 folder；长扫描靠逐封重连兜底，仍可能遇到单封失败（记 warning 继续）。
- 发票解析是启发式：无大写金额、号码不唯一时按规则留 null，宁可让用户补全，不猜。类型 1 的票只从 PDF 取，数电票从 OFD/XML 取。
- 分享只表示系统面板受理，不确认对方收到；微信文件大小上限由微信自己决定（本应用不预判）。
- 报销统计不提供 Excel 导入（已取消），也没有「回退上次恢复」；工作记录自定义字段已取消。
- 单机使用：无登录、无云同步；换机靠 OSS 备份或 Excel 导出。
- R8 下 PDFBox 的 JPEG2000 解码器不打包（`-dontwarn com.gemalto.jp2.**`），含 JPX 图像的 PDF 文本提取会退化。

## 8. 安全与隐私

- **密钥**：仓库内无任何口令/授权码/Secret；`key.properties` 与 `*.keystore` 被忽略。授权码/OSS Secret 运行时输入，Tink AEAD 加密后存 DataStore，密钥集由 Keystore 包裹。
- **传输**：IMAP 只连 `imap.qq.com:993` 隐式 TLS；OSS 走 HTTPS；release 不允许明文。
- **数据**：全部私有目录；`allowBackup="false"`；卸载即清；分享用临时 `content://` 授权；`archives/` 的 ZIP 90 秒后删除。
- **日志**：只打类名、数量、endpoint/bucket/keyId、maskEmail；不打凭据与签名头。
- **第三方**：不接微信 SDK、不接统计/广告 SDK；除用户自己的 OSS 外不发任何请求。

## 9. 故障排查

- **登录失败** `NO [AUTHENTICATIONFAILED]`：授权码错/失效，或网页版没开 IMAP；不是 QQ 密码。
- **扫描结果远少于网页版**：QQ「收取选项」不是「收取全部的邮件」；或 N 太小、日期范围太窄。看日志 `phase1 total=… start=… limit=… candidates=…`。
- **某封邮件附件为 0**：多为 folder 被服务端关闭；看 `FolderClosedException` warning，重扫一次通常恢复。
- **金额/项目显示「未识别」**：该票没有可读的大写金额或字段格式特殊；打包前补全即可，不要改解析规则硬猜。改金额逻辑先跑 `RegressionSampleDeviceTest`。
- **打包按钮没反应/列表为空**：勾选集为空表示「全部」；若扫描结果为 0，先查筛选条件与 N。
- **安装被拒**：`INSTALL_FAILED_UPDATE_INCOMPATIBLE` = 签名不同（旧包装的是 debug 签名），先卸载；`versionCode` 没递增也会拒。
- **装完打不开/闪退**：确认 Android ≥ 7.0；看 `adb logcat -s AndroidRuntime`，R8 相关问题优先查 `proguard-rules.pro`。
- **OSS `SignatureDoesNotMatch`**：Bucket 必须私有、KeyId/Secret 同一 RAM 用户、手机时间准确；无 body 请求的空 Content-Type 必须显式写（§4.10.6）。
- **OSS 探针失败**：Endpoint 要带 `https://`；Bucket 与 Region 不一致会 `NoSuchBucket`；RAM 缺 Put/Get/DeleteObject 会 `AccessDenied`。
- **恢复后数据不对**：工作记录用「回退上次恢复」；报销恢复无回退，恢复前先自己导一份。
- **Excel 打不开**：先跑 `./gradlew testDebugUnitTest --tests "*ExcelOoxmlTest"`；日期显示成 5 位数说明写成了数字而不是序列号+格式。
- **构建卡住**：看 `~/.gradle` 是否有停止增长的下载；`configuration-cache` 报错时先 `./gradlew --stop` 再重试。
