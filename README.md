# 工作助手 · invoice_mailer

个人用 Android 应用，两个互不依赖的模块，底部导航切换，默认进发票管理：

| 模块 | 干什么 |
| --- | --- |
| **发票管理** | QQ 邮箱 IMAP → 筛发票邮件 → 下载附件 → 打包 ZIP → 优先微信会话，失败回退系统分享 |
| **报销统计** | 确认分享后自动导入发票（日期/项目/金额/种类），Excel 导入导出、按文件名去重、底部合计 |
| **工作记录** | 登记日期/企业/地点/类别/事由/费用；筛选排序、末行合计、Excel 导出、自己的 OSS 备份 |

底线：密钥不硬编码、异常可恢复、隐私合规。

> **分工**：本文 = 为什么这么做（取舍、证据、边界）；[HANDOFF.md](HANDOFF.md) = 怎么继续干（环境、坑、待办、诊断、维护地图）。重开对话先看 HANDOFF §0。

**导航**：接手/跑起来 HANDOFF §0、§2；环境坑/改哪里 HANDOFF §2、§9；设计原因 §4（金额 §4.5.3、统计 §4.10）；导出 Excel §4.10.4；故障 §9（构建卡死见 HANDOFF §2 第 4 条）。

## 1. 前置结论

### 1.1 QQ 邮箱 IMAP

`imap.qq.com:993` 隐式 TLS + IMAP `LOGIN`（用户名是完整邮箱），默认关闭需在网页版开启。密码是 **16 位授权码**，不是 QQ 密码（错则 `NO [AUTHENTICATIONFAILED]`）；OAuth2 做不到（Mail scope 只对审核合作方开放）。「收取选项」必须改成「**收取全部的邮件**」。

最后一步不是可选项：QQ IMAP 默认只给最近 30 天，更早的邮件根本不在协议里。症状是 `EXISTS` 与 `1:*` 一致、`LIST` 完整，看起来像服务端只有这几封；决定性线索是交出的正好是网页版最新那几封。`dart run tool/dump_mailboxes.dart` 的「显式区间 1:*」从个位数变几百即生效。设置路径：网页版 → 设置 → 账号与安全 → IMAP 服务 → 短信验证 → 同区域收取选项。出处：[QQ 帮助](https://help.mail.qq.com/detail/0/1087)、[收取选项](https://mail.west.cn/help/detail?id=131)。

### 1.2 微信与 Web

`fluwx` 的 `WeChatShareFileModel` 不支持 `WeChatScene.TIMELINE`；客户端校验文件体积（文档写 25MB，会话随版本变化）和调用方签名（debug 签名 → `errCode=-1`）。所以形态是 **ZIP 发到会话，由用户挑联系人**，朋友圈排除。Web 不做：浏览器没有原始 TCP socket，IMAP 无从谈起；加后端代理代持授权码是另一个安全模型，本项目 **Android only**。出处：[微信分享手册](https://developers.weixin.qq.com/doc/oplatform/Mobile_App/Share_and_Favorites/Android.html)、[fluwx](https://pub.dev/documentation/fluwx/latest/fluwx/WeChatShareFileModel-class.html)。

## 2. 项目结构

```
config/dart_defines.example.json  # 复制为 dart_defines.json（gitignore）
android/app/src/main/             # Manifest / MainActivity / res（FileProvider paths、启动页）；AGP 9.1 / Kotlin 2.4 / Gradle 9.3.1 / JDK 17 / minSdk 24
lib/
  main.dart / app.dart            # 入口、Provider、主题、路由、中文本地化
  core/                           # config / errors(sealed) / logging(脱敏) / utils(日期金额、取消令牌)
  data/
    mail/ invoice/                # IMAP 两阶段扫描与三策略取字节；发票列表、compute 后台解析
    models/ secure/ settings/     # 模型；密钥库；原子 JSON 配置
    records/ excel/ backup/       # Room/JSON 记录与快照；OOXML/导入映射；OSS V1 签名备份
    files/ download/ archive/     # 私有目录与临时文件；重试复用；ZIP 与嵌套解压
    pdf/ share/                   # 四路解码与金额裁决；fluwx（唯一 import）/系统分享/回退
  di/app_dependencies.dart        # 组合根，支持测试替身与「去掉微信」装配
  ui/ state/ pages/ widgets/      # 三个 ChangeNotifier；main_shell/home/records/settings/…；列表与弹窗
```

## 3. 依赖选型

| 依赖 | 版本 | 理由 |
| --- | --- | --- |
| `enough_mail` / `flutter_secure_storage` | ^2.1.7 / ^11.2.0 | 附件名解码与 multipart 自己写是安全敏感活；授权码等价密码，存 AndroidKeyStore 包装的 AES-GCM |
| `archive` / `share_plus` | ^4.5.0 / ^13.3.1 | 必须 `archive_io` 流式 ZIP（`ZipEncoder` 会 OOM）；系统回退自带 FileProvider，不要存储权限 |
| `fluwx` / `provider` | ^6.0.6 / ^6.1.5+1 | 唯一能拉微信原生分享（≥Flutter 3.41，降级见 §7.2）；三个 `ChangeNotifier` 足够 |
| `http` / `crypto` | ^1.6.0 / ^3.0.7 | OSS 只 PUT/GET/DELETE 且 `enough_mail` 已带入；V1 签名 HMAC-SHA1、MD5 是协议要求 |
| `file_selector` / `path_provider` / `path` / `flutter_localizations` | ^1.1.0 / — | SAF 读 xlsx 不要权限且不碰 `win32`（HANDOFF §8.7）；目录、路径、全中文界面 |

不用 `dio`：发票附件走 IMAP 内存字节，「断点」在文件级按声明长度校验；OSS 仅三方法，拦截器/进度都用不上。不用 `permission_handler`：见 §4.6，零运行时权限。

## 4. 关键设计

### 4.1 扫描、筛选与时间范围

两阶段：`fetchRecentMessages(N, '(UID FLAGS BODY.PEEK[HEADER])')` 只拉头部跑筛选 → `uidFetchMessages(命中 UID, '(UID FLAGS BODY.PEEK[])')` 只对命中拉全文枚举附件。

- `BODY.PEEK` 而非 `BODY`：裸 `BODY[]` 会置 `\Seen`，「只是扫描」不能把邮件标已读。
- **取数据 fail-open**：标题解不出的邮件保留候选；筛选 bug 最多多看几封，不会静默漏发票。
- **附件固定** `.pdf`/`.zip`；同封两者都有只取 PDF（否则 ZIP 里的 PDF 被数两次），只有 ZIP 则保留。`InvoiceFilter` 里没有 `allowedExtensions`，不做开关。
- **时间范围**：设置页只有「不限 / 近 5 天 / 近 7 天 / 起止日期」；起止按钮同一行，选任一端清掉近 N 天，旧的非预设天数仍作兼容 chip 显示。服务端粗筛（`SINCE` 提前 7 天、`BEFORE` 取结束日次日），设备端按邮件 `Date` 精筛。没有发件人白名单，也没有「仅未读」开关。
- **「不限」按年份逐段检索**，不取最后 N 封：导入过历史的邮箱里旧邮件占更大序号，取尾部会落进几年前的归档。`SEARCH SINCE 1-Jan-Y BEFORE 1-Jan-(Y+1)` 逐年回看，达到扫描范围（默认 200）停、连续 3 空年份停、最老到 2000、总量 ≤ 2×范围，跨年按 UID 去重。

### 4.2 取附件字节

`FETCH` 必须在**已选中邮箱**上执行：登录 ≠ 选中。状态放在会话自身 `_inboxSelected`，唯一入口 `downloadAttachmentOnce` 先 `ensureInboxSelected()`，**重连必须清标志**。

`enough_mail` 没有 `fetchMessagePart`。按 `getPart(fetchId)` → 显式 `BODY.PEEK[fetchId]` → 用 `decodeFileName()` 在解析树里按名匹配，三策略逐个试，**每次都按服务端声明字节数校验**。故意不做「只有一个二进制部件就用它」的兜底：那会在服务端没报大小时掩盖寻址 bug，交付截断的 PDF。

### 4.3 断点与重试

- **网络**：`RetryPolicy` 800ms→15s 指数退避 + ±25% 抖动，等待可取消；无抖动会一起打向 QQ 被限流。
- **连接**：`ensureConnected()` 检测死 socket 就重连重登；「第 7 个断了」变成「多一次登录」。
- **文件**：`findCompleteFile()` 同名且字节数吻合才复用，半截文件不当完整。
- **批次**：逐项 settle；中途失败已完成部分仍可用。

### 4.4 重名与文件名

`发票.pdf` 重复十几次是常态。`AttachmentNameAllocator` 以磁盘已有名为种子，但真正的身份靠**按 `stableId` 隔离子目录 + 每批清空 + 写原始名**（§4.5.5），`(n)` 不再出现。`FileNameSanitizer` 剥目录成分、替换非法/控制字符、折叠空白、截 96 字符（CJK 一字 3 字节）、避开保留名。

### 4.5 压缩包、金额与发票列表

打包前算总大小，超 512MB 拒绝；`ZipFileEncoder` 流式写；取消/失败删半成品；写完做 `PK\x03\x04` + `PK\x05\x06` 头尾探测再交微信。单附件超 40MB 跳过并提示。

#### 4.5.1 嵌套 ZIP

12306 把 PDF+OFD 装在 ZIP 里。`ZipService.buildArchive` 打包前先解压，但不改下载器记账：下载落 `invoices/<stableId>/`、解压落 `extracted/<容器哈希>/`，各自写原始名，同名条目取第一。有 PDF 就提 PDF 丢容器（OFD 默认不入包）；损坏/加密/无目标类型 → 原样保留并记 warning（漏发票比多带文件严重）；条目名用 `p.basename` 挡穿越。要 OFD 就在 `AppConfig.archiveEntryExtensions` 加 `'ofd'`。解压提示走 `notes`，「有东西丢了」才走 `skipped`。

#### 4.5.2 命名

```
金额全部解析出 → 发票-共4张-123.00.zip
任一解析不出   → 发票-共4张.zip     （不写金额，也不写"未知"）
```

「共几张」**只数 PDF**（一个 12306 ZIP 解出 PDF+OFD，按容器数会把 3 报成 4）。**绝不用部分和**：文件名会被当权威数字，少读两张也要等报销被退回才发现。

#### 4.5.3 金额解析

从每张 PDF 自身解析，按**分**累加（`int`，`(amount*100).round()`，末尾 /100），不用 `double`。多数发票数字表格是图片，`（大写）`始终是文本；真机样本里金额有的来自 12306 的 GBK 字面串数字、有的来自大写，**两条路都得留**：大写为主、数字印证；数字只在「全文只有一个不同数字」时单独采信（子集字体会造出 `3388946.34` 伪数）。

先归一化（控制字符/全角/`￥` 统一，NUL 换**空格**而非删 —— 删了会把 `145.28` 粘成假数），再只在 `¥` 后拼回被分隔的数字（最多两位小数），最后三层裁决：① 恰好一个 CMap 读数被自己数字印证；② 合并文本 ≥2 个不同大写且恰好一个被全文数字印证；③ 兜底取第一个并标候选数。两个大写都被印证时退回第一个并写 `⚠ 文档中存在 N 个不同的大写金额`，人工确认而不是改解析器。任一张读不出显示「未识别」、文件名不写金额、**绝不写部分和**。实现见 `lib/data/pdf/`。

回归样本：`发票-共5张-542.00.zip` → **582.00**（跨字体 CMap 字形冲突）；`发票-共2张.zip` → **106.00**（字形间 NUL）。改金额解析前先跑 `dart run tool/diagnose_bundle_amounts.dart "<zip>"` 存基线，输出不是预期值就把完整输出贴回来；**别靠推断改规则**。真机那份 zip 已不在工作区，靠合成回归钉住 582.00。日志每张票一行（金额/来源/印证/理由），发票列表逐行显示，诊断脚本打印每个 CMap 读数。

#### 4.5.4 列表、取消与同源

分享前弹两列（项目/金额，末行合计张数）确认；销售方只进日志 `InvoiceAmountReport.seller`，不进 UI。读不出写「未识别」而不是留空。

扫描后直接显示**发票列表**：一行一个 PDF（不是附件 —— 12306 的 ZIP 里 PDF+OFD 算一张），列文件名、销售方、项目、日期、金额；自动读全部附件，失败只影响那行并可「重新读取」，读取中可取消。计数用 `selectedInvoiceCount`，勾选仍按附件粒度；压缩包无 PDF 的附件隐藏并移出选中。

**同源**：明细与列表共读 `InvoiceMetadataReader` 和同一批磁盘文件（`PipelineController._localPaths`），所以列表、明细、ZIP 都不冒 `(1)`；「下载并分享」优先复用，只补缺失。

**取消是两层**：慢 FETCH / greeting / 退避挂 `ReadCancellation`，点「取消读取」立即显示「正在停止…」并关当前 IMAP socket；PDF/OFD 元数据解析走 `compute()` 后台 isolate，UI 不再被大 PDF 卡住。已启动的 isolate 不能强杀，但每张 PDF 前检查取消，列表保留取消前已读出的行。结果卡片只留总数与打包结果，不再重复逐张金额、跳过项、分享通道/状态与隐私说明。

日期与项目名：
- **一行一个日期**：`displayDate` 有出行取出行否则开票，`dateLabel` 与值同源；在所有解码分支找（数电票日期有时只在 UTF-16 字面串），`月` 可能解成 `U+6762`，故允许中间夹字；无标签时只采用全文唯一合法日期；12306 带 `HH:mm` 的才是乘车日期。日期与发车时间被票种文字隔开时（`26349120093000286146.zip` 的 `2026年05月24日 电子发票（铁路电子客票） 16:45开`），`_travelDateSpaced` 允许 日 与 时间 之间有界且无数字的间隔，仍取乘车日期 05-24 而非开票日期 05-26（真实样本回归钉死）。发票号码由 `InvoiceNumberParser` 同样跨解码路线提取。
- **UTF-16BE 字面串**：`PdfTextExtractor` 加路线 `cmapIndex=-3`（CJK ≥30%），候选交 `InvoiceSummaryParser` 打分（销售方 +2、项目 +2、`类别·明细`/`车票：A-B` +1）；项目名拒收列标题词，切掉粘连的乱码地名与表格数字。
- **12306 站名来自同封 OFD**：`Doc_0/Attachs/rai_issuer_*.xml` 的 XBRL 明写 `<rai:DepartureStation>`，不是猜版式；OFD 只读不进包，金额仍从 PDF 读。PDF-only 旧邮件退回 2.1 万条 GBK 表还原伪装成 Latin-1 的字节。

#### 4.5.5 临时文件生命周期

`beginRun()` 每次扫描清 `invoices/`/`extracted/`/`archives/`；`runAndShare` 的 `finally` 执行 `endRun()`；压缩包成功延迟 90 秒删（微信在面板返回后才读）、取消立即删、失败保留供「再次分享」、冷启动 `pruneSharedArtifacts()` 兜底。`exports/` 是统计模块用户数据，**永远不碰**。

### 4.6 存储与权限

`LocalFileManager` 用 `/storage/emulated/0/Android/data/<pkg>/files`，回退 `/data/data/<pkg>/files` —— 全是私有目录。所以只申 `INTERNET`、`ACCESS_NETWORK_STATE`，零运行时权限；交付走 `FileProvider` 的 `content://` URI。`ENOSPC`（errno 28）单独翻成「设备存储空间不足」。

### 4.7 分享回退

ZIP>25MB / AppID 未配 / 微信未装或旧 / `registerApi` 失败 / `share()` false → `share_plus` 系统面板；微信返回 true（已受理）→ 结束。

回退不是锦上添花：微信失败多半是应用修不了的（没装、旧版、AppID 没配、debug 签名 `errCode=-1`）。通道与失败原因保留在 `ShareOutcome`（含 `weChatFailureReason`），失败文案可见；结果卡片不再单列通道/状态，但回退从不静默。

### 4.8 错误分类

`app_exception.dart` 的 `sealed` 异常族带 `message`（日志）、`userMessage`（中文）、`recoverable`（重试是否有意义）：

| 异常 | 可重试 | 场景 |
| --- | --- | --- |
| `AuthenticationException` / `TlsException` | ✗ | 授权码错/IMAP 未开、证书失败（fail-closed） |
| `NetworkException` / `ServerException` / `StorageException` | ✓ | 超时、协议/寻址错、写盘失败含磁盘满 |
| `ArchiveException` | ✗ | 打包参数问题 |
| `ShareException` / `CancelledException` | ✓ | 换通道、用户取消 |

匿名异常默认可重试；**每个外部调用都要归类**，否则只剩「请稍后重试」。

### 4.9 授权码安全

`flutter_secure_storage` 11.x（`storageNamespace: 'invoice_mailer'`，AES-GCM + RSA-OAEP，`resetOnError: true`）；写密钥库后清内存副本；`maskSecret()` 只报长度、`maskEmail()` 变 `zh***@qq.com`；微信 AppID 走 `--dart-define`；**先验服务器再写密钥库**（打错不覆盖可用凭据）；`allowBackup="false"`。

### 4.10 工作记录

| 字段 | 类型 | 显示 | 默认 | 筛选 | 排序 |
| --- | --- | --- | --- | --- | --- |
| 日期 | 日期 | `2026-10-25` | 今天 | 全部/本月/上月/本年/上年/指定/区间 | ✔ |
| 企业名称 | 文本 | 原样 | 空 | 子串忽略大小写 | ✔ |
| 地点 | 文本 | 原样 | 空 | 子串 | ✔ |
| 报告类别 | 选项 | 原样 | 报告表 | 报告书/报告表（多选） | ✔ |
| 事由 | 选项（可自定义） | 原样 | 拍照 | 默认拍照/送审/评审会/审核/审核通过 + 自定义（多选） | ✔ |
| 费用 | 货币 | `¥1200.00` | 0 | — | ✔ |

再加固定的**备注**共七个内置字段，另可加文本自定义字段。内置字段不可增删改；备注与自定义字段值都在 `extras`，按字段 id 存。

- 日期：存储 `formatIsoDate`、显示 `formatDisplayDate`，此刻写法相同但**函数仍有两个**；排序用底层 `DateTime`。
- 费用：输入接受 `500`/`500.50`，存整数分；行和合计共用 `formatYuanWithSymbol` 格式化同一个 `RecordTotals.feeCents`，不逐行取整再相加。
- 底部只描述**屏幕上的行**：`合计 · 共 N 条 · ¥X`，筛选时有「已筛选」标记；合计行固定在表格下方，不是 `DataRow`。
- 筛选栏摘要与「清除筛选」在标题右侧；`LayoutBuilder` 限制 trailing 宽度、摘要 `ellipsis`，窄屏不遮「筛选/筛选中」。

#### 4.10.1 存储：Room，文档格式不变

Android 用 Room（`workbench.db`）的 `records` 表；Dart 侧 `RecordStore` 仍只认一个 JSON 文档（`{version, updatedAt, count, records}`），`LocalJsonStore`/`RoomDocumentStore` 只是两个实现，备份/导入导出/测试都不用动。表结构：`id` + 七个内置字段的**投影列**（排序/查询用，`feeCents` 是分）+ `payload`（原样 JSON，事实来源）。留列又留 payload 是刻意的：列给 SQL，payload 是真相，自定义字段免频繁迁移，投影算错也不丢数据。通道 `MethodChannel('invoice_mailer/storage')`，Kotlin 单线程 executor。库空而旧 JSON 在时导入一次并改名 `.migrated`，已有数据永不覆盖。

#### 4.10.2 日期筛选易错点

「上月」在 1 月靠 `DateTime(year, month-1)` 自动归一到上年 12 月；「指定日期」未选时**不过滤**；区间两端包含，比较前截到零点；不存在的日期（如 `2026-02-30`）拒绝入表，不能被 `DateTime` 顺延到 3 月 2 日。

#### 4.10.3 编辑窗

六字段用弹窗而非就地编辑。企业名称用 `Autocomplete`（按最近使用排序，忽略大小写/空格去重）；地点用**同一种标准 `Autocomplete`**，该企业历史置顶 +「该企业」徽章，其余后置去重（见 §4.10.12）；事由 = 设置选项 + 自定义，**老记录里已删的事由仍可选**；费用 `¥` 前缀 + 小数键盘，留空按 0，解析不出拒绝保存。窗内无说明文字，只留费用与自定义事由两条提示。企业名称控制器由控件持有（父级 `dispose` 会崩），保存时从控件读；地点/企业控制器由父级持有并显式传入。

#### 4.10.4 导出 Excel

`.xlsx` 就是装固定 XML 的 ZIP；`xlsx_writer.dart` 直接拼 `[Content_Types].xml`、`_rels/.rels`、`xl/workbook.xml`、`xl/_rels/workbook.xml.rels`、`xl/styles.xml`、`xl/worksheets/sheet1.xml`。必须写对（测试 `xlsx_round_trip_test.dart` 全覆盖）：

- **样式**：`cellXfs` 按本工作簿实际格式现算，`styles.xml` 与 `s=` 共用一张 map；格式串与索引各硬编码时 Excel 只说「内容有问题」。
- **日期/金额**：日期写序列号 + 格式码（文本不能排序），金额写数字且 `<v>` 保留完整精度（按显示舍入会真改值）。
- **`fills`/`fonts`/`borders`**：索引 0 必须有，`fills` 至少两项，否则 Excel 判损坏。
- **文本**：`t="inlineStr"`，转义 `& < > " '` 并剔除禁用控制字符；一个 `&` 就废整个文件。
- **表头/列宽/文件名**：加粗 + 冻结首行；按内容自适应（汉字 2 宽，夹 `[8,55]`，日期按实际格式量），否则中文日期变 `###`；文件名 = 模板名 + `.xlsx`，同名覆盖。

模板不保存列宽。**模板是一张表**：导出时不再隐式补列；内置默认模板首列是普通「自动编号」列（标题「序号」，按导出顺序 1…N，可改名/移动/删除），新建模板从零列开始。每列来源三选一：自动编号、记录列（内置或自定义字段）、默认值（每行同文本，留空即空列）；再配标题，日期/费用列另有格式。末行合计：自动编号列写「合计」、第一个非费用非自动编号列写「共 N 条」、每个费用列求和；没有合适列就留空。允许重复字段与空列；旧模板无 `source` 时按有无 `field` 还原，无 `datePattern` 回落默认，不认识的字段保留成空列+标题。

**从 Excel 建模板**：统计设置页「导出模板」标题独占首行，下一行并列「从 Excel 导入 / 新建」。导入只读第一张表的表头，复用记录导入的表头探测：`序号` 变自动编号、匹配字段的变记录列、其余变保留标题的空默认值列，进同一编辑器成草稿，不保存不落盘。

日期格式 `DatePattern` 支持 `yyyy/yy`、`mm/m`、`dd/d`，其余原样（`m月d日`→10月23日）；下拉按今天显示样例，可自定义且实时预览，无日期记号的写法拒绝；同一格式串同时产预览与 Excel number format（`m月d日`→`m"月"d"日"`），单元格仍是真序列号。费用四档 `1200`/`1,200`/`1200.00`/`¥1,200.00` 只改 number format。

编辑器保存 = 校验 → `await` 写盘 → 留本页提示；完成 = 先保存再返回，失败留本页报错，绝不「退出即丢弃」；取消 = 不写。`saveTemplate` 返回 `bool` 并把 `StorageException` 变可见错误；列标题 `onChanged` 即时写回模型，否则上移/增删后标题回滚。`flutter test test/xlsx_round_trip_test.dart` 只证明自己能读回自己写的；另用 `tool/export_sample_xlsx.dart` 交 openpyxl 复核。

#### 4.10.5 导入 Excel

**Android（第 23 轮定稿）**：只支持本应用导出的文件，表头固定第一行，列名为内置七字段的 label（日期 / 企业名称 / 地点 / 报告类别 / 事由 / 费用 / 备注），**精确匹配**；列顺序任意、缺列允许（缺的按 null 或默认值）、多余列忽略；不猜关键词、不扫前 12 行。一个内置 label 都没有 → 「不是工作记录的导出文件」。行校验：日期不可解析跳过报行号、企业地点都空跳过、费用非数字按 0 提示、提示最多 20 条；「合计 / 共 N 条」行跳过，所以「导出 → 导入」是干净往返。导入前选「替换全部」（先写 `records.before-import.json` 快照，再事务清空 + 插入）或「合并」。`.xls`、加密工作簿、表头不匹配明确拒绝。

Flutter 原版在前 12 行找表头并关键词猜映射；Android 不沿用：固定表头更可预测，也避免把别的表格猜成工作记录。

#### 4.10.6 OSS 备份

无官方 Dart SDK；这里只要 PUT/GET/DELETE，且**任何请求都不带查询串**（V1 签名要把查询串拼进待签名串，写错只报 `SignatureDoesNotMatch`），所以列备份用应用自己的 `records-manifest.json`。待签名串统一 `VERB\nContent-MD5\nContent-Type\nDate\n/<bucket>/<key>`。一次备份写三份：`records.json`（固定键最新状态）、`backups/records-<时间戳>.json`（不可变历史）、`records-manifest.json`（清单超 20 份删最旧，清理失败不影响成功）。`Date` 头手写英文 RFC 1123（`zh_CN` 走 `intl` 会出中文星期）；`Content-MD5` 是 body MD5 的 **base64** 不是 hex（写 hex 得 `InvalidDigest` 且签名一起错，头与签名用同一变量）。`Content-Type` 空串参与 GET/DELETE 签名。Secret 存密钥库，Endpoint/Bucket/前缀/ID 是明文配置；「测试连接」= 写 1 字节探针再删。

#### 4.10.7 恢复安全网

恢复是**唯一**能破坏未导出数据的操作，而需要它时常常正是「本地这份是错的」。`restoreFrom()` 覆盖前先写 `records.before-restore.json`，设置页「回退上次恢复」读它。**别在改动里删掉。**

#### 4.10.8 隐私边界

记录只在私有目录；备份只上传用户自己的 OSS，不经第三方；**备份是明文 JSON**，所以 Bucket 必须私有、Secret 不能贴聊天记录。这两条写进设置页原文。

#### 4.10.9 备份面板位置

在统计页标题栏点云朵打开：状态（上次备份/对象键/本地条数与合计）、操作（立即备份/从云端恢复/回退上次恢复）、对象存储配置（默认折叠、没配好时展开）。「已配 OSS 但从未备份」有小圆点；刻意不做「改过未备份」脏标记。不在 `RecordSettingsPage` 里。

#### 4.10.10 应用标识与导航

- **应用名/图标**：工作助手 = `AppConfig.appName` + manifest `android:label`，两份字面量必须同改；绿底白卡片 + 绿标题条 + 3×2 小格，`mipmap-*` 五密度 48/72/96/144/192。
- **首屏/启动页**：`MainShellPage` = `Scaffold` + `IndexedStack(HomePage, RecordsPage)` + `NavigationBar`，默认 index 0；启动绿 `#07C160` 只在 `values/colors.xml`，12+ 走 `windowSplashScreen*`，更早用 `launch_background.xml`。

两页各自短标题「发票管理」「统计」，外壳不加第二个 AppBar；「下载并分享」在 `InvoiceListCard` 底部。

#### 4.10.11 字段

列是 `record_settings.json` 里的列表，**内置七个不写进文件**（名称/类型/顺序由代码决定）：`{version:2, fields:[{id, label, type:"text"}]}`。内置七字段不可增删改（id 被筛选/合计/导入映射/导出模板引用）；自定义只有文本类型；内置备注与自定义值都在 `extras` 按 id 存（改名不丢、空值不写键）；顺序内置在前、新增按添加序；删字段连值删，否则重建同名会「复活」。导入映射先按内置关键词再按用户字段名匹配；模板引用已删字段时列仍在但导出为空。

#### 4.10.12 批量与地点下拉

「批量选择」打开后最前加勾选框和工具栏：`已选 N 条`/全选/全不选/导出所选/删除所选。**所有操作只作用于当前筛选结果**；全不选清整个集合，避免清筛选后冒出「以为没选」的行。批量删除一次写盘；导出所选按表格顺序直接 `exportWorkbook(records:)`，模板复用同一弹窗。

地点用**与企业名称同一个标准 `Autocomplete`**，不要另造 `MenuAnchor` 状态：点字段/打字展开、点外部收起、每次输入按当时企业名重算过滤；该企业历史置顶 +「该企业」徽章，其余去重、不与置顶重复；打开后仍可手打新地点。实现在 `RecordsController.locationsForCompany` 和 `record_edit_dialog.dart`，测试 `record_edit_dialog_location_test.dart` 覆盖置顶/徽章/去重/实时过滤/企业切换/点选/手打。

### 4.11 报销统计

第三个模块，位于底栏**中间**（发票管理 / 报销统计 / 工作记录，默认仍落发票管理）。一句话：发票分享确认后自动进这里，做一份可编辑种类/备注、可导出报销的台账。

| 字段 | 类型 | 显示 | 编辑 | 筛选 | 排序 |
| --- | --- | --- | --- | --- | --- |
| 发票号码 | 文本（唯一） | **不显示** | ✗ | — | — |
| 发票文件名 | 文本 | **不显示** | ✗ | — | — |
| 日期 | 日期 | `2026-09-02` | ✗ | 全部/本年/上年/起止日期 | ✔ |
| 项目 | 文本 | 原样 | ✗ | 子串 | ✔ |
| 金额 | 货币（分） | `¥46.80` | ✗ | — | ✔ |
| 种类 | 下拉（可自定义选项） | 原样 | ✔ | 多选 | ✔ |
| 备注 | 文本 | 原样 | ✔ | — | — |

- **身份是发票号码，文件名兜底**：`ReimbursementRecord.key` 取规范化后的 `invoiceNumber`（trim + 小写 + 去空白，前缀 `no:`）；号码为空/「未识别」时回退规范化文件名（前缀 `fn:`）——保证读不出的票"分享两次只进一条"。号码由 `InvoiceNumberParser` 从 OFD 的 `发票号码:` 标签、文件名里的 20 位数字、或全篇唯一的 20 位数字按优先级提取（多个不同号码则不猜，返回 null）。文件名不再唯一：**号码不同的同名文件都能保留**。两者都不显示但**导出**（否则导出→导入会丢掉去重键）；旧文档无号码时 `fromJson` 从文件名补出 20 位号码，使新旧行共用同一键。金额沿用整数分。
- **数据来源**：`PipelineController.runAndShare` 在确认弹窗返回 true 后，把本次勾选的**全部**发票（含未读取/读不出的）交给 `onSharedInvoices` 回调（app.dart 接到 `ReimbursementController.importSharedInvoices`）。转换 `ReimbursementRecord.fromInvoice` 对每张票都产出一行，只有身份键（发票号码，或读不出时的文件名）冲突才被 `merge` 跳过；读不出的日期/金额/项目保持 `null` / 「未识别」，UI 显示「未识别」、合计跳过未识别金额（不当 `¥0`、不填今天）。发票号码随分享数据层的 `InvoicePreview.invoiceNumber` 带过来，确认弹窗不显示该列。**时机是「确认分享」，不是分享通道成功**：微信 `errCode=-1` 或回退都不能让用户白丢报销行。导入失败被就地吞掉并记日志，绝不中断分享。
- **筛选是可折叠下拉**：`reimbursement_page.dart` 的 `_FilterBar` 仿统计模块用 `Card + ExpansionTile`，默认收起、头部显示「筛选中」与摘要。展开后三组：**日期**（左上角标注，第一行 全部/本年/上年，第二行「起止日期」弹 `showDateRangePicker`）、**项目名称**（子串）、**种类**（左上角标注，多选）。切换折叠不丢筛选，筛选恢复自上一次会话时自动展开。
- **种类判定**：`ReimbursementCategory.guess(项目)` 关键词匹配，交通优先于餐饮，都不中落「其他」。内置三项（交通运输/餐饮/其他）不可删；自定义项从**编辑弹窗种类下拉最下方的「自定义」**新增（点它弹小输入框，新增后自动选中），无删除入口，页面顶部无「种类设置」按钮。历史行原文保留。
- **日期单行显示**：报销行只存一个 `date`，取发票自带的可解析日期——`InvoicePreview.displayDate = travelDate ?? invoiceDate`，即能解析出乘车/出行日期就用它（12306 车票、滴滴等），否则用开票日期；表格仍是单行日期值，不加标签行。
- **编辑弹窗显示所有字段**：点行弹窗列出发票文件名/日期/项目/金额/种类/备注，只有种类与备注有输入控件（其余只读展示，不写"其他字段来自…"那种提示）；未识别的日期/金额显示「未识别」。备注是单行，与种类下拉等高，两者之间留固定 16px 间距。
- **底部与导出同源**：和统计模块一样，`ReimbursementController._visible` 是表格、合计、导出的唯一来源。**底部统计压成一行**：`合计 · 共 N 张 · ¥X`（选择时 `已选 · N / M 张 · ¥X`，随勾选实时变），筛选中额外挂「已筛选」徽章；金额右对齐吃满剩余宽度。`导出所选`按表格顺序写文件。导出列固定七列（发票文件名 / 发票号码 / 日期 / 项目 / 金额 / 种类 / 备注），日期是序列号、金额是真数字（sheets 可排序求和）。
- **云备份（只备份 + 恢复，无回退）**：AppBar 云朵按钮打开 `reimbursement_backup_sheet.dart`，配置复用工作记录的 `record_settings`（endpoint/bucket/prefix/keyId + 系统密钥库的 secret），本页不提供配置编辑，未配置时提示去统计模块填。**对象键与工作记录完全隔离**：`reimbursements.json`、`reimbursements-manifest.json`、`backups/reimbursements-<stamp>.json`（统计模块是 `records-*`），两套数据共存一个 Bucket 互不覆盖（测试 `reimbursement_backup_test.dart` 钉死这一点）。恢复前弹确认，会替换本地全部报销行；不提供「回退上次恢复」。实现是独立的 `ReimbursementBackupService`，只复用 `BackupSnapshot`/`BackupManifest` 数据类型。
- **Excel 导入**：复用 `XlsxReader`，前 12 行探测表头、关键词猜映射后**摊开给用户逐列改**（列名不同也能对应），按发票号码（读不出时按文件名）去重；缺日期或缺文件名的行跳过并报行号。`.xls`/加密表明确拒绝。
- **存储**：和统计共用 `workbench.db`，但走 Room 新增的**通用 `documents` 表**（`name` + `json`，v1→v2 带 migration，不碰 records/settings 两张表）；Dart 文档 `{version, updatedAt, categories, records}` 原样存一个键 `reimbursements`。非 Android 回退 `LocalJsonStore`。新增数据集不必再改 Kotlin schema。

## 5. 运行步骤

### 5.1 配置与构建

工具链已就绪（Flutter 3.47.7 / Dart 3.13.5、JDK 17 `D:\Program Files\Java\jdk-17`、SDK `E:\AndroidSDK`，compileSdk 36 / minSdk 24）；环境坑见 HANDOFF §2（含九个坑）。

```bash
cp config/dart_defines.example.json config/dart_defines.json   # 填 WECHAT_APP_ID
flutter run --dart-define-from-file=config/dart_defines.json
flutter build apk --release --target-platform android-arm64 \
        --dart-define-from-file=config/dart_defines.json
# 产物 build\app\outputs\flutter-apk\app-release.apk
```

`WECHAT_APP_ID` 可留空：微信通道整体禁用、直接走系统面板，其余功能正常；QQ 授权码永远不进文件（应用内输入存密钥库）。仅 arm64 省下载缩包，代价是 x86 模拟器装不了。release 探测 `android/key.properties`，无则回退 debug 签名并警告，微信会拒 `errCode=-1`。CI（`.github/workflows/android-release.yml`）手动或 `v*` 触发，Secrets 注入 AppID 与签名，Gradle 走腾讯镜像、Maven 走阿里云（详见 HANDOFF §2）。

### 5.2 应用内步骤

发票管理：登录 → 选时间范围（不限/近 5/近 7/起止）→ 扫描 → 自动读列表（可取消）→ 勾选 → 下载并分享 → 微信会话，失败回退系统面板 → 结果卡片看张数与打包结果 → 再次分享不重下。统计：底部导航进入 → 点行编辑、表头排序、chip 筛选、合计随筛选变化 → 云朵开备份面板。

### 5.3 微信开放平台配置

<https://open.weixin.qq.com> 创建移动应用审核拿 AppID → 填**包名**（与 `applicationId` 一致，默认 `com.example.invoice_mailer`，发布前改掉并同步 `namespace`/`MainActivity.kt`/目录）和**签名**（keystore MD5 去冒号小写；`keytool -list -v -keystore <jks> -alias <alias> | findstr MD5`）。debug 签名试跑就把 `~/.android/debug.keystore`（口令 `android`，alias `androiddebugkey`）的 MD5 也登记。

## 6. Android 配置

- 权限只有 `INTERNET`、`ACCESS_NETWORK_STATE`；无存储/联系人/包可见性查询权限（§4.6）。
- `<queries>` 放 `com.tencent.mm` 和 `ACTION_SEND`，否则看不到微信是否安装。
- FileProvider `${applicationId}.fileprovider`，`file_paths.xml` 只映射四个私有根，**不写 `<root-path>`**；缺映射报 `Failed to find configured root…`。
- `<application>`：`android:label="工作助手"`、`allowBackup="false"`（默认备份会把加密凭据还原到没有对应 keystore 的设备 → `InvalidKeyException`）、`fullBackupContent="false"`、`usesCleartextTraffic="false"`。
- 不要自建 `WXEntryActivity`：fluwx manifest 已用 `activity-alias` 声明，自建会 manifest 合并冲突。
- `minSdk = 24` 写字面量而非 `flutter.minSdkVersion`；低了 manifest merge 直接失败。

## 7. 已知限制与不确定性

### 7.1 功能边界

微信只能发会话不能发朋友圈；>25MB 主动走系统面板，更小的版本差异也可能拒收；**没有字节级进度**（IMAP 一次交回整块，按文件报「第 n/m 个」是准确的）；Android 不回传「对方是否收到」（`completed` 只表示已受理）；不做 Web（§1）；扫描窗口默认 200 上限 1000。

### 7.2 Flutter < 3.41 的降级

`fluwx 6.0.6` 要求 Flutter ≥3.41；微信层隔离在 `wechat_share_channel.dart`，两条路：

- **降到 fluwx 5.7.7**：`sdk: ">=3.0.0 <4.0.0"` / `flutter: ">=3.3.0"`、`fluwx: ^5.7.7`、`share_plus: ^10.0.0`、`path_provider: ^2.1.2`，按 [MIGRATE_TO_V6](https://github.com/OpenFlutter/fluwx/blob/main/doc/MIGRATE_TO_V6.md) 调 API。
- **彻底移除微信 SDK**：删 `fluwx` 与 `wechat_share_channel.dart`，`AppDependencies()` 改 `ShareCoordinator.systemOnly()`。系统面板里仍可选微信，只是不进微信自己的联系人选择器。

## 8. 安全与隐私

- **密钥**：无硬编码。AppID 走 `--dart-define`，授权码/OSS Secret 运行时输入存 AndroidKeyStore（AES-GCM + 独立 namespace + `resetOnError`）；`maskEmail`/`maskSecret`，OSS `Authorization` 不进日志。
- **传输/出口**：IMAP 隐式 TLS 993 且 `onBadCertificate=false`，`usesCleartextTraffic="false"`，OSS HTTPS；邮件方向只连 `imap.qq.com:993`，备份只到用户自己的 OSS，未配置即无请求。
- **数据/权限/撤回**：全在私有目录、`allowBackup="false"`、卸载即清、可「清空所有本地数据」；2 个普通权限、0 运行时权限；不读联系人；退出登录删授权码、清空本地数据、单独删 Secret 都在设置页。

## 9. 故障排查

- **登录/扫描**：`NO [AUTHENTICATIONFAILED]` = 授权码错/失效或 IMAP 没开；登录卡住 = 网络/公司网络封 993（`telnet imap.qq.com 993`）；扫不到附件看「当前筛选条件」与日志 `candidate(s) matched the filter`，类型固定 .pdf/.zip；扫得远少于网页版先查 QQ「收取选项」是不是「收取全部的邮件」（默认只给 30 天，§1.1）；没有「近 30 天」预设就用起止日期或「不限」。
- **读取卡住/取消无效**：取消已贯通 FETCH、socket、退避与 PDF 解析；点后先显示「正在停止…」，慢网等 in-flight 关闭。
- **分享/金额**：微信 `errCode=-1` = 签名不匹配（登记 keystore 或 debug MD5）；成功但对方没收到 = Android 不确认投递（确认在微信里点了发送）；ZIP 打不开或金额不对看结果卡片「包含发票」数与列表逐张金额，细证据跑 `diagnose_bundle_amounts.dart`（§4.5.3）。
- **构建/签名**：`minSdkVersion 23 … smaller than 24` 改回 24；`Duplicate class`/`WXEntryActivity` 冲突删自建 activity（§6）；`InvalidKeyException` = 设备从备份恢复过，确认 `allowBackup="false"` 后重新登录；`.gradle`/`.kts` 并存或 AGP 不符只留 `.kts` 并重跑 `flutter create --platforms=android .`，Kotlin 2.x 用 `kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }`；`Failed to find configured root…` 查 `file_paths.xml`，图标缺失跑 `flutter create`；构建卡住查 `~/.gradle/` 有无停止增长的 `gradle_download`（HANDOFF §2 第 4 条）。
- **统计数据**：筛选后合计看着不对 = 合计本就是筛选后的，筛选时有「已筛选」标记；xlsx 打不开先跑 `test/xlsx_round_trip_test.dart`（它逐格区分「部件缺失」与「内容错误」）；Excel 导入日期成 5 位数/只进几行 = 原文件日期是文本或无格式（`46000` 被当费用）/ 写法不可解析。
- **OSS/恢复**：`SignatureDoesNotMatch` = Bucket 私有、ID/Secret 同一 RAM 用户、手机时间准确；`NoSuchBucket`/`AccessDenied` = 地域不一致或 RAM 缺 Put/Get/DeleteObject；恢复后记录变少用「回退上次恢复」换回 `records.before-restore.json`；「立即备份」灰的需填 Endpoint、Bucket、ID 并保存过 Secret，且本地至少一条记录。
