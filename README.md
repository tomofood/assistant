# 工作助手 · Android 原生版

个人自用的 Android 应用，四个模块共用一个底部导航（默认「发票管理」）：

| 模块 | 干什么 |
| --- | --- |
| **发票管理** | QQ 邮箱 IMAP 收取发票；微信/手机文件可自寄到 QQ 邮箱后同链路处理 → 补全 → 打包 ZIP → 系统分享 |
| **报销统计** | 打包成功后自动入台账（日期/项目/金额/种类/备注），筛选、编辑、导出 Excel、OSS 备份 |
| **工作记录** | 登记日期/企业/地点/类别/事由/费用，筛选排序、合计、Excel 导入导出、模板、OSS 备份 |
| **现场拍照** | CameraX 拍照并烧入标题/日期/地点/经纬度水印；拍照历史可回看、删除 |

底线：金额只用整数「分」、凭据只进加密存储、异常必须可恢复、文件只落应用私有目录。

> 本文 = 为什么（取舍、证据、边界）；[AGENTS.md](AGENTS.md) = 怎么干（硬规则、命令、架构、决策索引）。规则冲突以 AGENTS 为准，接手先读它。跑起来看 §5；改代码看 §2 + §4；构建/签名问题看 §5.2、§9。

## 1. 前置结论

### 1.1 QQ 邮箱 IMAP 与 SMTP

`imap.qq.com:993` 隐式 TLS + `LOGIN`（用户名是完整邮箱）。密码是 **16 位授权码**，不是 QQ 密码；OAuth2 走不通（Mail scope 只对审核合作方开放）。网页版必须先开 IMAP，并把「收取选项」改成「**收取全部的邮件**」——默认只给最近 30 天，更早的邮件协议层根本看不到。连接用 Angus Mail 2.0.5，已在 Android 10 真机验证 SSL 993 登录、`BODY.PEEK` 取头/正文，不依赖 `java.awt`。

同一个邮箱与授权码也用于本地发票自寄：`smtp.qq.com:465` 隐式 TLS 发给自己（需在 QQ 邮箱设置中开启 SMTP），不新增第二套凭据，见 §4.12。

### 1.2 平台边界

- **分享与选文件都只走系统能力**：分享出去用 `ACTION_SEND` + FileProvider；接收微信/手机文件用 `ACTION_OPEN_DOCUMENT` 多选，或接收系统分享 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`。不接微信 OpenSDK、不配 AppID、不直接读微信私有目录；微信若只提供「用其他应用打开」而不提供系统分享，先保存到手机再用文件选择器导入。
- Android only：Web 没有原始 TCP socket；加后端代持授权码是另一套安全模型，不做。
- 只申请 `INTERNET`、`CAMERA` 与定位，无存储/联系人/包可见性权限；分享用 `content://`，接收文件只拿临时读授权并立即复制到应用缓存，不读写外部存储。

## 2. 工程结构

单模块 `:app`；根目录有 `gradle/libs.versions.toml`、`key.properties` + 外部 keystore（不入库）、`local.properties`（只有 `sdk.dir`）、`tools/PdfRegressionSamples.java`。

```
app/src/main/kotlin/com/example/assistant/
  MainActivity / AssistantApplication / Navigation*   入口、冷启动清 archives/ 与本地导入暂存、NavKey
  mail/          IMAP 会话、两阶段扫描、下载、重试、临时文件；本地导入暂存与 QQ SMTP 自寄
  invoice/       分组、元数据、PDF 文本、金额/号码裁决、补全、打包（纯 Kotlin）
  reimbursement/ 报销模型、种类关键词、按 key 去重导入、导出
  records/       记录模型、筛选/合计、候选、导入导出与模板
  camera/        水印配置、四角布局、Bitmap 合成、定位、成品与历史文件
  export/        XlsxWriter（OOXML）
  backup/        OSS V1 签名、Http、探针、两套备份
  security/      Tink/Keystore 凭据、日志脱敏
  share/         系统分享封装（FileProvider、当前 Activity）
  data/          assistant.db / workbench.db / record_settings
  ui/            Compose：main/invoice/reimbursement/records/camera/settings/components/theme
app/src/test/          JVM 单测（纯 JVM，不引 Robolectric）
app/src/androidTest/   真机 instrumentation（默认 assumeTrue 跳过）
app/src/debug/         仅 debug：回环地址明文（OSS 头回归）
```

分层：`mail/invoice/reimbursement/records/export` 是纯 Kotlin，可 JVM 直测；`data/` 管 Room/DataStore；`ui/` 只做编排渲染；`backup/security/share/` 是外部边界。无 DI，ViewModel 用 `from(context)`。

## 3. 依赖选型

| 依赖 | 版本 | 用途 / 取舍 |
| --- | --- | --- |
| AGP / Gradle / Kotlin / KSP | 9.0.1 / 9.3.1 / 2.3.20 / 2.3.14 | JDK 17；compileSdk/targetSdk 36 |
| Compose BOM + Material3 | 2026.03.01 | 全 Compose，禁 XML；只用 material-icons-core |
| Navigation3 | 1.0.1 | 三个目的地一个返回栈，不引 Hilt/Nav2 |
| Room / DataStore | 2.8.5 / 1.3.0 | 两套库，金额存分；扫描参数、OSS 配置、模板 |
| Tink + Android Keystore | 1.24.0 | 授权码 / OSS Secret 的 AEAD 密文 |
| Angus Mail / PDFBox-Android | 2.0.5 / 2.0.27.0 | 附件名解码、multipart、`BODY.PEEK`；PDF 文本与 CMap |
| CameraX / ExifInterface | 1.7.0 / 1.4.2 | 拍照与预览；EXIF 方向修正 |
| kotlinx-serialization-json / desugar_jdk_libs | 1.13.0 / 2.1.5 | 备份 JSON、模板；minSdk 24 用 `java.time` |

不引 Retrofit/OkHttp（OSS 只有 PUT/GET/DELETE，签名头要完全可控）、不引图片库；无 GMS，定位只用 `LocationManager`。

## 4. 关键设计

### 4.1 扫描、筛选与时间范围

两阶段：`fetchRecentMessages` 用 `READ_ONLY` 只取**最新 N 封**的 `FLAGS + UID + HEADERS`，按邮件日期（缺失退回接收日期）筛候选；`uidFetchMessages` 再取全文、枚举附件。要点：用 `BODY.PEEK` 而非 `BODY`（不能把「只是扫描」的邮件标已读）；范围只在这 N 封里筛（不限 / 近 5 天 / 近 7 天 / 起止，N 50–1000 默认 200）；标题/日期解析失败 fail-open，保留候选；附件只认 `.pdf/.zip/.ofd/.xml`（OFD/XML 只做元数据）；第二阶段每 **5 个 UID 一批** —— QQ 约每 60 秒关 folder，整段 FETCH 会静默返回 0 个附件。

### 4.2 取附件与重试

`FETCH` 必须在**已选中邮箱**的会话上执行（登录 ≠ SELECT）：每个 UID 前 `ensureInboxSelected()`；批内失败（`FolderClosedException` / `BatchIncompleteException` / 结构为空）就关会话，已完成保留，剩余逐 UID 换新会话重试，仍失败记 warning 继续。取附件按「部件地址 → 显式 `BODY.PEEK[fetchId]` → 解析树按解码文件名匹配」逐个试，用服务端声明长度校验字节数；**故意不做**「只有一个二进制部件就当附件」，那会掩盖寻址错误、交付截断的 PDF。`RetryPolicy` 800ms → 15s 指数退避 + ±25% 抖动、可取消（无抖动会一起打向 QQ 被限流），认证/TLS 失败 fail-closed；死 socket 重连重登；`findCompleteFile()` 同名且字节数吻合才复用；逐项 settle，中途失败已完成部分仍可打包。

### 4.3 重名与文件名

「发票.pdf」重复十几次是常态。磁盘身份 = **`stableId` 隔离子目录 + 每批清空 + 原始文件名**；ZIP 内平铺原名，跨票重名才加 ` (2)`、` (3)`。`stableId`/`contentHash` = 原件 PDF SHA-256 前 16；同批哈希重复只留一份记 warning。`FileNameSanitizer` 剥目录、替换非法/控制字符、折叠空白、截 96 字符（CJK 一字 3 字节）、避开 Windows 保留名。附件名必须先过 `AttachmentFileName.decode`（折行归一 → `MimeUtility.decodeText` → trim），扩展名走 `AttachmentFileName.extension`；不解码时 RFC 2047 名会变 `pdf?=` 或空串，整封附件被静默丢弃（曾漏 3 封 4 张票）。

### 4.4 打包：分组与命名

按「一个 PDF = 一张发票」分组，配对的 OFD/XML 只作元数据（`parsedFrom`）、不入包。分组细则见 AGENTS「发票附件分组」——**漏发票比多带文件严重**，所有异常降级都是「保留原件 + warning」。

打包约束：总大小 > **512MB** 拒绝、单条目 > **40MB** 跳过并提示、流式写入、取消/失败删 `.part`、写完探测 `PK\x03\x04` 与 `PK\x05\x06`。命名：

```
所有进入 ZIP 的票金额都可读 → 发票-共4张-123.00.zip
任一金额为 null             → 发票-共4张.zip   （不写金额，也不写「未知」）
```

「共几张」**只数 PDF**（12306 ZIP 解出 PDF+OFD，按容器数会 3 报成 4），金额按分累加后 /100、两位小数。**绝不写部分和**：文件名会被当权威数字，少读两张要等报销被退回才发现。

### 4.5 金额与字段解析

**OFD/XML 优先、PDF 兜底**：元数据读到的字段不被 PDF 覆盖，PDF 只补 null。类型 1 与纯视觉 OFD 的五字段全走 PDF；完整优先级见 AGENTS「字段来源与优先级」。

金额判据是「一个大写 + 该金额能在全文数字里找到」。先归一化：控制字符/全角/`￥` 统一，NUL 换**空格**而非删除（删了会把 `145.28` 粘成假数），再只对 `¥` 后拼回被分隔的数字。三层裁决依次是 CMap 自证、合并文本印证、兜底；细节见 AGENTS。关键的坑：**印证必须用同一字体自己的数字**——合并文本里 542.00 与 582.00 都能各配一个，反而分不开；单个大写与数字冲突只写日志，不降 `FALLBACK`。回归样本 `cmap-conflict.pdf` → **582.00**、`nul-between-glyphs.pdf` → **106.00**；改裁决先跑 `RegressionSampleDeviceTest`。

**非发票 PDF 拦截**：只按扩展名判断会把银行流水、快递底单也当成发票（2026-12-09 工行「个人账户历史明细」直接变成一张五字段全空的票，还从文件名抠出 20 位申请单号冒充发票号码）。所以完全依赖 PDF 文本的票要先过 `InvoiceDocumentText.shouldKeep`：文本非空且不含「发票 / 行程单 / 客票 / 报销单」就判为非发票，不进列表、不打包、不导统计；文本为空（纯图片 PDF）一律保留，判不了不猜。

**无附件发票邮件**：诺诺网只发 HTML 通知 + 下载链接，附件为空（2026-12-11 悦享动车 49 元样本）。第二阶段枚举不到目标附件时，先按白名单（发件人 `msg.nuonuo.com`、标题/正文发票标识、正文 href 唯一且在 `nnfp.jss.com.cn`）自动解析：跟随短链 302 到 `printQrcode` 取 `paramList`，表单 POST `/scan2/getIvcDetailShow.do` 拿到 PDF/OFD 直链（无需登录），下载后按魔数校验，只接受 PDF/OFD，APK/EXE/HTML 丢弃，成功后走既有分组/解析/打包/报销链路。多链接、解析失败或类型不符则回落提示条「另有 N 封发票邮件没有附件，请到邮箱点开链接下载后再扫描」，仍不产票；其他平台不抓链接、不登录第三方。

**51发票**：`dzfp@51fapiao.cloud` 的邮件有两种形态：带 PDF（可能另附仅含 XML 的 ZIP）的走既有附件分组链路；无附件时正文有唯一 51发票白名单直链（`dlj.51fapiao.cn` / `a.51fapiao.cn`），直接 GET 即返回 PDF、无需登录，下载后只认 `%PDF-` 魔数，HTML/APK/EXE 丢弃；多链接或失败回落缺附件提示。

**项目兜底**：OFD/XML 有就用；否则 PDF 明细栏 `*分类*品名`（可跨一个空行续行，连续两空行结束）；数电票取不到用 `*生产生活服务*餐饮费`；非数电票按 `CateringKeywords` 兜底，否则 null。第三层是给类型 1 餐饮票的：这类票没有 OFD/XML，原规则下项目恒为 null；只看销售方/文件名，避免乱猜。`CateringKeywords` 与 `ReimbursementCategory.DINING_KEYWORDS` 共用词表，所以兜底后种类必判「餐饮」；同名不视为重复。

**纯视觉 OFD**（只有 `OFD.xml` + `Content.xml` + 图片，无 `CustomData` / `CustomTag.xml` / `Attachs`）读出来全 null（2026-11-29 滴滴样本）。若仍按数电票处理，PDF 摘要被整段跳过，五字段全空，项目还误标餐饮费。现在按类型 1 走 PDF：五字段从票面取，项目回到 `*运输服务*客运服务费`（种类「交通运输」）。

**未识别字段日志**：扫描后不写中间文件，**打包结束时**才生成 `files/logs/未识别字段-YYYYMMDD-HHmmss.csv`（保留最近 10 份）。为什么用扫描结束快照：打包后字段已被补全，事后重算会把「手动补全」记成「未识别」。日志自动落盘并弹 Snackbar，点「查看」用 FileProvider 打开 CSV，无查看器退化为分享；列与处理方法见 AGENTS。

### 4.6 列表、补全与取消

状态机 `Idle / Scanning / Editing / Packing / Failed`，列表与勾选常驻：扫描成功才替换，扫描取消/失败、补全中取消都保留已扫描结果。**打包前强制补全**五字段：仍缺不能退出，放弃的票不进列表也不进 ZIP；编辑只改内存，不写回原件、不改 `parsedFrom`。勾选空集合 = 全部，统计与打包共用 `InvoiceSelection`，合计由 `BundlePlan` 整分累加。取消：扫描走 `ReadCancellation` + 关 socket；打包先删 `.part` 再回 Idle；解析每张票前检查取消标记。

### 4.7 临时文件生命周期

`beginRun()` 每次扫描前清 `invoices/`、`extracted/`、`archives/`；分享受理成功 **90 秒后**删 ZIP（面板/微信返回后才读文件），失败保留供「再次分享」，用户取消立即删，冷启动 `pruneSharedArtifacts()` 兜底。`exports/` 是用户数据，**永远不碰**。

发票页另有手动「清理临时文件」：列表标题右侧垃圾桶图标（列表为空时在空态卡片显示文字按钮），仅空闲/失败态可用；确认后删除上述三处目录并清空列表，`photos/`、`logs/`、`exports/` 与数据库都不动。扫描结果与勾选放进程级会话 `InvoiceSessionStore`，后台返回/Activity 重建不丢，进程被杀才清空。

### 4.8 存储、权限、分享与错误

全部在应用私有目录，不写公共存储；`file_paths.xml` 只映射 `archives/`、`exports/`、`logs/`、`photos/`，**不写 `<root-path>`**。`allowBackup="false"`：默认备份会把 Tink 密文还原到没有对应 Keystore 主密钥的设备，读取直接 `InvalidKeyException`；明文只在 `src/debug` 对回环地址放开。`ShareCoordinator` 只依赖 `SystemShareLauncher`：FileProvider 生成 `content://`，`ACTION_SEND` 拉起 chooser；返回 `accepted` 只表示面板受理，不代表对方收到，失败原因从不静默。打包层 `BundleOutcome.Success/Rejected/Failed` 都落到 `Failed` 状态并给中文文案；分享/备份失败只影响当前动作，不丢列表、不删已有文件。授权码/OSS Secret 只存 DataStore + Tink AES-256-GCM（Keystore 包裹密钥集），Endpoint/Bucket/Prefix/KeyId 明文；**先验证再保存**（IMAP 真实登录、OSS 写 1 字节 `.oss-probe` 再删），日志只打 endpoint/bucket/keyId、`maskEmail`/`maskSecret`。

### 4.9 工作记录

| 字段 | 类型 | 显示 | 默认 | 筛选 |
| --- | --- | --- | --- | --- |
| 日期 | 日期 | `2026-10-25` | 今天 | 全部/本月/上月/本年/上年/区间 |
| 企业名称 | 文本 | 原样 | 空 | 子串，忽略大小写 |
| 地点 | 文本 | 原样 | 空 | 子串；按当前企业置顶 |
| 报告类别 | 选项 | 原样 | 报告表 | 报告书/报告表（多选） |
| 事由 | 选项（可自定义） | 原样 | 拍照 | 内置 + 历史自定义（多选） |
| 费用 | 货币（分） | `¥1200.00` | 0 | — |
| 备注 | 文本 | 多行 | 空 | — |

内置七字段不可增删改，自定义字段已取消。独立库 `workbench.db`，排序 `(date IS NULL), date DESC, id DESC`；`AppEditDialog` 弹窗编辑，企业/地点共用 Autocomplete，地点把当前企业历史置顶。列表列式横滑，列宽在 `Dimens`；地点列 112dp（去 12dp 间距后 100dp，6 个汉字约 85.5dp，留余量防截断）。

- **日期**：「上月」在 1 月归一到上一年 12 月；区间两端包含、比较前截零点；不存在的日期拒绝入表；无日期的行只在「全部」出现。
- **导出/模板**：`.xlsx` 是固定 XML 的 ZIP，`XlsxWriter` 直接拼；日期序列号 + format、金额数值、文本 `inlineStr`，`fills` 至少两项且索引 0 存在，否则 Excel 判损坏；列宽自适应（汉字 2 宽，夹 [8,55]），否则中文日期显示 `###`。模板三选一列来源（自动编号/字段/固定值），末行合计 `showTotals` 默认关闭；从 Excel 建模板只读第一行表头。
- **导入**：只认第一行表头内置 label，不猜关键词；日期不可解析跳过报行号、企业与地点都空跳过、费用空白按 0、合计行跳过，所以「导出 → 导入」干净往返。**替换全部**先写 `records.before-import.json`，再事务清空 + 插入，可导入行为空时禁止清空；**合并**按七字段全等判重；`.xls`/加密工作簿按 OLE 头拒绝。
- **OSS 备份/恢复**：只写 PUT/GET/DELETE、不带查询串；`records.json` + 不可变 `backups/records-<时间戳>.json` + manifest（超 20 份删最旧）。恢复是**唯一**能破坏未导出数据的操作——覆盖前写 `records.before-restore.json`，「回退上次恢复」读它；恢复 = 下载 latest → 事务清空 + 插入，无自动合并。备份是**明文 JSON**，只上传用户自己的私有 Bucket。
- **批量**：只作用于当前筛选结果；全选只加可见行、全不选清整个集合；合计只描述屏幕上的行（`合计 · 共 N 条 · ¥X`）。

### 4.10 报销统计

| 字段 | 类型 | 显示 | 编辑 | 筛选 |
| --- | --- | --- | --- | --- |
| 发票号码 | 文本 | 不显示 | ✗ | — |
| 发票文件名 | 文本 | 不显示 | ✗ | — |
| 日期 | 日期 | `2026-09-02` | ✗ | 全部/本年/上年/起止 |
| 项目 | 文本 | 原样 | ✗ | 子串 |
| 金额 | 货币（分） | `¥46.80` | ✗ | — |
| 种类 | 下拉（可自定义） | 原样 | ✔ | 多选 |
| 备注 | 文本 | 原样 | ✔ | — |

- **身份键**：`no:号码` → `hash:内容哈希` → `fn:规范化文件名`；同 key 只留第一条、不合并。号码/文件名不显示但导出保留（否则导出→导入会丢去重键）。
- **唯一入口与幂等**：打包成功后自动导入进入 ZIP 的行，无手动导入；只做内存转换，读不出的字段保持 null、不填今天、不当 0。`upsertAll` **不是 REPLACE**：先查 key，存在跳过，再次分享不会覆盖用户改过的种类/备注。
- **种类**：`guess(项目)` 关键词匹配，交通优先于餐饮，「配送」归餐饮，通用词落「其他」；内置三项不可删。切到该 tab 时 `refresh()`（不置 loading）；提示「已打包 N 张，已加入报销统计 X 张」，X=0 写「报销统计已是最新」。
- **导出 / 备份**：固定七列，日期序列号、金额真数字，文件名 `报销统计-<时间戳>.xlsx`；`reimbursements.json` + manifest + `backups/reimbursements-<stamp>.json`，与记录隔离，恢复替换全部行且**无回退**。

### 4.11 现场拍照

底部第 4 个 tab。CameraX 取景 + 实时水印预览，拍照后按原图合成水印，再预览确认、分享。

| 水印项 | 规则 |
| --- | --- |
| 标题 | 文本；开启显示时**不能为空**，否则快门被拦下并提示 |
| 日期 | 固定 `2026年11月30日`，默认当天，点日期框用日历选；自定义日期只在本次运行有效 |
| 地点 | 文本；开启显示时**不能为空** |
| 经纬度 | `LocationManager`（GPS → NETWORK）自动定位，6 位小数 + 方向单位；取不到时两行一起隐藏 |
| 布局 | 只有四角（左上/右上/左下/右下）、小/中/大三档字号、白/黑/黄、无/描边阴影/半透明黑底 |

- 设置存 DataStore `camera_settings`；**日期例外**，只放进程级 `CameraSession`，Activity 重建、切 tab、旋转屏幕都保留；只有进程被杀/冷启动才回到今天。字号按**成品宽度**比例（3.2% / 4.2% / 5.5%），换分辨率不用重调；不做字体族切换。
- 排版：块宽取「最宽一行（名称 + 至少 1 字 + 内容）」与标题的较大者；标题居中、1.2 倍字号、下方与块同宽横线；其余名称左对齐、内容右对齐，行距 1.15。几何在 `WatermarkLayout.block`，预览与成片同一比例。
- 成品落 `files/photos/现场拍照-yyyyMMdd-HHmmss.jpg`；超长边先降采样避免 OOM，按 EXIF 摆正后重新编码 JPEG(95)。
- 分享走 `ShareCoordinator`（`image/jpeg`），面板**从当前 Activity 启动、不带 `FLAG_ACTIVITY_NEW_TASK`**；返回后自动清空预览、回到取景，**不再询问录入工作记录，成品不删**（接收方可能还在读 URI）。
- 拍照历史：右上「相册」（预览/分享中隐藏）打开 `CameraGalleryScreen`；只读 `files/photos` 的 jpg/jpeg，排除 `capture-*` 与 0 字节，按文件名倒序；缩略图、全屏、单张分享、单张/批量删除（二次确认后真删）。
- 权限：`CAMERA` + 定位，进 tab 时申请；拒绝相机显示说明卡，拒绝定位只隐藏经纬度；有权限但拍照时还没坐标 → 提示「定位未完成，水印已省略经纬度」。真机回归 `CameraWatermarkDeviceTest`（`-e assistant.camera true`）：合成图与底图必须有像素差异，设置写入后原样读回。

### 4.12 本地发票导入（微信/手机文件 → QQ 邮箱）

- 入口：发票页「从微信/手机导入文件」用系统文件选择器多选；微信等应用可通过系统分享把文件发给工作助手（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`）。不直接访问微信私有目录，不申请存储权限；不做图片/截图 OCR。
- 流程：URI 流式复制到 `cache/local_invoice_import/session-*` → 校验扩展名/魔数/大小 → 在独立目录复用 `InvoiceGrouper` 与 `InvoiceFieldResolver` 预检（非发票 PDF 拦截同现有口径）→ 确认页展示收件邮箱、发票、附件与大小 → 每张发票单独一封 SMTP 邮件（附件为该张 PDF 与配对 OFD/XML）→ 结果页提示重新扫描 QQ 邮箱，由现有 IMAP 链路统一产票。**不直接加入当前列表、Room 或报销统计**。
- 发送：复用设置页保存的 QQ 邮箱和授权码，收件人固定为自己；`smtp.qq.com:465` 隐式 TLS + 证书主机名校验，不提供明文或其他端口。认证失败、连接失败、连上后中断（结果未知）分别处理；结果未知不自动重发，先扫描邮箱确认；重试只补发可重试失败项，已成功项不重发。
- 限制：只接文档型发票 PDF/OFD/XML/ZIP（只有 OFD/XML 没有 PDF 的不发送）；单文件 ≤40MB、本次总量 ≤512MB；PDF 只认 `%PDF-`，OFD/ZIP 只认 `PK\x03\x04`。微信若只提供「用其他应用打开」（`ACTION_VIEW`）而不提供系统分享，先保存到手机再用文件选择器导入。
- 清理：成功、取消、结果页完成后删除本次 session；部分失败暂存留到重试/放弃；冷启动清 `cache/local_invoice_import`。不动 `files/exports|photos|logs`、Room、备份以及扫描使用的 `files/invoices|extracted|archives`。

## 5. 构建、签名与安装

### 5.1 环境

JDK 17（Gradle toolchain）；SDK 路径在 `local.properties` 的 `sdk.dir`；首次构建需联网，之后可离线。

### 5.2 Release 签名

正式密钥库在仓库**外面**（PKCS12，RSA 2048，SHA256withRSA，有效期至 2054-04-09）。`key.properties` 在项目根目录、已被 `.gitignore` 忽略：

```properties
storeFile=C:/Users/Administrator/keys/assistant-release.keystore
storePassword=<口令>
keyAlias=assistant-release
keyPassword=<口令>
```

`app/build.gradle.kts` 读这四项：齐全则建 release signingConfig，缺失或为空则**回退 debug 签名并打 warning**（能装，但不能覆盖正式包）。换机器时把 keystore 与 `key.properties` 一起拷走，**不提交 Git**；密钥丢失只能重生成，老用户必须卸载重装。校验：`apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk`。

### 5.3 构建与产物

```bash
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

本地只执行当前需要的具体任务：先用单测/debug 验证，定稿后只跑 `:app:assembleRelease`；不要 `clean`，不要一次构建全部变体/测试类型。release 已设 `lint { checkReleaseBuilds = false }` 跳过 `lintVitalRelease`，lint 需要时单独跑 `./gradlew lintDebug`。测试、真机 instrumentation 见 [AGENTS.md](AGENTS.md)「常用命令」。release 默认只打 `arm64-v8a`（真机架构，可用 `-PtargetAbi=<abi>` 覆盖），开 R8/资源压缩；AGP 9.1.1 对齐 Kotlin 2.3.20，避免旧 R8 的 Kotlin metadata 重写异常，R8 耗时仍受机器内存影响；对外发版**必须递增 versionCode**，否则覆盖安装被拒。版本号在根目录 `version.properties`，发版改 `versionCode` / `versionName` 并提交。

### 5.4 安装与转交

`adb install -r app/build/outputs/apk/release/app-release.apk`。发给家人/同事：传 `app-release.apk`，或仓库里已打好的 `dist/工作助手-1.0.apk`，允许「安装未知来源应用」后点开即可；要求 Android 7.0（API 24）以上，不需要 Google 服务。华为/荣耀若被「纯净模式」拦截，需关闭或选「仍要安装」；`INTERNET` 是普通权限，应用没有运行时权限弹窗。

### 5.5 应用内首次使用

「发票管理」→ 设置 → 填 QQ 邮箱 + 16 位授权码（先真实登录）→ 可选填 OSS（写探针）→ 回首页选范围与 N → 扫描 → 勾选 → 打包并分享 → 缺字段逐张补全 → 系统面板选微信/QQ/网盘。打包成功自动进「报销统计」；工作记录可直接新增或导入。

## 6. Android 配置

- 清单申 `INTERNET`、`CAMERA` 与定位（拍照 tab）；`<queries>` 只声明 `ACTION_SEND`；`allowBackup="false"`；`windowSoftInputMode="adjustResize"`。MainActivity 为 `singleTop` 并接收 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`（PDF/ZIP/OFD/XML/octet-stream），冷启动与热启动都只消费一次。
- FileProvider `${applicationId}.fileprovider`；缺 `file_paths` 映射会报 `Failed to find configured root…`。
- 主题由 Compose 接管，`enableEdgeToEdge()`，页面自处理 insets；图标五密度 + adaptive icon。

## 7. 已知限制

- 扫描窗口 = 最新 N 封（50–1000，默认 200），不翻页回溯；日期范围只在这 N 封里再筛。
- QQ IMAP 约每 60 秒关 folder；长扫描靠逐段重连兜底，仍可能单封失败（记 warning）。
- 发票解析是启发式：无大写金额、号码不唯一时留 null，宁可让用户补全，不猜。
- 分享只表示面板受理，不确认对方收到；微信大小上限由微信决定。
- 本地导入不直接读微信私有目录；微信只提供 `ACTION_VIEW` 时需先保存到手机再用文件选择器。不做图片 OCR，只有 OFD/XML 没有 PDF 不产票。
- SMTP `Sent` 只表示 QQ 邮箱服务器已接收，不保证立刻投递到收件箱；需要重新扫描邮箱才能进入发票列表。
- 报销统计无 Excel 导入（已取消），恢复无回退；工作记录自定义字段已取消。
- 单机使用：无登录、无云同步；换机靠 OSS 备份或 Excel 导出。
- R8 下 PDFBox 的 JPEG2000 解码器不打包（`-dontwarn com.gemalto.jp2.**`），含 JPX 图像的 PDF 文本提取会退化。

## 8. 安全与隐私

- **密钥**：仓库无口令/授权码/Secret；`key.properties`、`*.keystore` 被忽略；凭据运行时输入，Tink AEAD 加密后存 DataStore。
- **传输**：IMAP 只连 `imap.qq.com:993`；本地发票自寄只连 `smtp.qq.com:465` 隐式 TLS（校验主机名）；OSS 走 HTTPS；release 不允许明文。
- **数据**：全部私有目录；`allowBackup="false"`；卸载即清；分享用临时 `content://`；`archives/` 的 ZIP 90 秒后删除；本地导入暂存放 `cache/local_invoice_import/`，成功/取消/放弃或冷启动删除，不改原文件。
- **第三方**：不接微信 SDK、统计/广告 SDK；仅 QQ 邮箱（IMAP/SMTP）与用户自己的 OSS 通信。

## 9. 故障排查

- **登录失败** `AUTHENTICATIONFAILED`：授权码错/失效，或网页版没开 IMAP；不是 QQ 密码。
- **扫描远少于网页版**：QQ「收取选项」不是「收取全部的邮件」，或 N 太小、日期范围太窄；看日志 `phase1 total=… candidates=…`。
- **某封附件为 0**：多为 folder 被服务端关闭；看 `FolderClosedException`，重扫通常恢复。
- **金额/项目「未识别」**：该票没有可读大写金额或格式特殊；餐饮票按销售方/文件名兜底，仍缺就打包前补全，不要改规则硬猜。打包后看 `files/logs/未识别字段-*.csv`。
- **打包没反应/列表为空**：勾选集为空表示「全部」；结果为 0 先查筛选条件与 N。
- **安装被拒**：`INSTALL_FAILED_UPDATE_INCOMPATIBLE` = 签名不同，先卸载；`versionCode` 未递增也会拒。装完闪退先确认 Android ≥ 7.0，看 `adb logcat -s AndroidRuntime`，R8 问题查 `proguard-rules.pro`。
- **OSS `SignatureDoesNotMatch`**：Bucket 私有、KeyId/Secret 同一 RAM 用户、手机时间准确；无 body 请求的空 Content-Type 必须显式写。探针失败则检查 Endpoint 带 `https://`、Bucket 与 Region 一致、缺 Put/Get/DeleteObject。
- **恢复后数据不对**：记录用「回退上次恢复」；报销无回退，恢复前先导一份。
- **Excel 打不开**：跑 `./gradlew testDebugUnitTest --tests "*ExcelOoxmlTest"`；日期显示 5 位数字说明写成了数字而不是序列号 + 格式。
- **构建卡住**：看 `~/.gradle` 是否有停止增长的下载；configuration-cache 报错先 `./gradlew --stop`。