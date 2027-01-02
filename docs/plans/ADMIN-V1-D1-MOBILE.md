# D1 手机实购

本机授权，独立 24c0，sunshaoxuan/bobuy origin/main c46e3fad，codex-admin-v1-d1-mobile。按设计 §1.5、3、5、6、7。仅接采购按品视图与薄编排，复用 V77、MerchantPurchases、MerchantOperations、FieldLabelController。无迁移，不改共享导航、旧分配、商城、钱包、D2 至 D4。新品待 C1 #289。PM 负责 CI、合并、生产。

* 读取与权限。仅商家所属行程，沿用 Admission，未提供准入时禁止写。只有后续已隔离旧写的行程才可准入。停用撤销准入，保留查询、历史和回执，禁止切回旧写。
* 同事务实购、按行分配、部分缺货。定向 H2 检查门控、归属、版本、回滚和重放。复用 #283 原服务测试。
* 手机按品分类、分户原话、固定价与逐包输入、连续实拍、显式确认。合成接口验证四语窄屏、桌面、部分分配、失败重试与迟到响应，记录截图及计算样式。不执行全量检查或真实业务写入。

## 8. 标准验收条款（每个相关 issue 必须附上）
```text
功能与美观同时验收，须符合 docs/ui-ux-guidelines.md：
- 功能按本 issue 需求逐条通过，不改变未授权行为。
- 视觉与所在页面现有 UI 一致：复用已有 token 与组件，禁止原生未样式化控件，新控件与相邻控件齐高、同圆角档、间距统一。
- 具备默认 / hover / focus-visible / 选中或激活态；触控目标 ≥ 44px；键盘可操作；有可见标签或 aria-label；对比度足够。
- 四语文案（含较长的 en-US / ja-JP）在窄屏不溢出、不重叠。
- PR 附 390px 与 1280px 的改动区域截图（含关键状态）。Playwright 可用则用现有脚本或一次性检查生成。
- 主移动断点 767px 及 390px 下布局正常换行，无横向溢出。
- 只运行与本次改动相关的最小测试；PR checks 通过。
```

后端 Maven 3.9.9 离线 MobilePurchasesTest 两例通过。现有 Vite 不支持 configLoader，去掉该启动参数，使用工作区独立缓存，未开始页面验证。
主工作区依赖缺 firebase/app 与 firebase/auth，无法加载应用。本工作区按锁文件安装一次。
390px 清单渲染通过。自动化按精确两字查找时 Ant 按钮字间空格导致定位超时，改用允许空白的定位，只继续未完成的交互。

固定价预览截图发现拍照按钮在预览阶段仍可见且可点，选图后会被忽略。调整为预览时隐藏。两字重试同时命中提示和按钮，脚本限定按钮。补充按品来源、照片失败说明与价签确认保护，重跑受影响的拍照、预览和中断恢复流程，继续四语布局。
追加编排层的逐包顺序、过期报价令牌和冻结场景，前两例未覆盖这些输入。只执行新增用例。

### 手机按品实购

复用 §17.11 行程底栏和按品入口。清单按商品显示待买量及分户原话，分类筛选用 aria-pressed，保留隐藏卡片的输入与照片。照片状态和原图留在对应卡片，采用称重包时明确选择客户，分配预览单列列出各包及缺货。按钮、输入框和选户控件最小高度 44px、圆角 8px。[实拍及计算样式](../reports/evidence/d1-mobile/)

手机按品实购的「拍新品价签」在分类下方，独立选择供应商，不预选客户或订单。补档卡片仅列缺少的语言、分类或保存方式。回读价格和优惠期间分行显示。官方候选和来源用独立链接，另拍正面后展示预览和整行安全确认。补图失败保留原图，重新勾选后才能提交。按钮、输入和链接热区至少 44px。[四语补档及双视口补图](../reports/evidence/d1-listing/)

## 接口与停用

手机沿用行程「按品」。宽屏验收同页可用 /admin/procurement?trip=2000&view=items&d1=1。普通桌面入口不变。

* AGENT 的 GET /api/merchant/trips/2000/purchases 返回 trip、legacy、writable、photos、rows。仅有效模式 LEGACY 显示原按品汇总。已切换行程停用或撤权后，即使无 V77 事实也保留符合 demand 条件的只读需求，原回执可另查。已备按异行程或无行程来源的已分配实物统计，同程来源记为已买。V77 尚无独立留货标记，同程转留货须等 D4 确定口径。
* POST /api/merchant/trips/2000/purchases/550e8400-e29b-41d4-a716-446655440000 用以下合成请求。以 GET 返回的 item、target 和 quote.priceToken 为准。每个 split 内按实际包件顺序送件，计件时每件 grams 为空，缺货时给出原因。只报缺货可传空 pieces。GET 同一操作路径回查 trip、batch、decisions 和分配号。冲突返回 409。缺货回执不生成空批次。

```json
{"trip":2000,"item":{"productId":"A","spec":"冷藏","unit":"100g","currency":"JPY","mode":"PER_100G"},"purchasedAt":"2027-01-01T03:00:00Z","priceToken":"sample","splits":[{"target":{"orderId":1,"lineId":1,"orderRevision":1,"revision":0},"pieces":[{"originalCost":"5970","grams":"1500"}],"shortage":1,"reason":"售罄"}]}
```

* 实拍沿用 [C1 契约](ADMIN-V1-C1-LABEL.md)，价签按商品组带来源行与版本，成功的 current 与清单现价令牌一致才可采用。称重只有净重和包价完整才可指定分户。手录金额作为实购原始成本，异价明确提示，不从手机直接改商城定价。只拍照不创建采购记录。
* 写入同时要求 bobbuy.mobile-purchase.enabled=true、已有 MerchantPurchases.Admission 按商家及行程准入、行程有效。主线 #308 按服务端商家和行程授权，单开页面属性不能写。停用将属性置 false 并重启，撤销行程准入，保留表和历史。实拍另受 bobbuy.field-label.enabled 控制。接入生产前须由 PM 确认旧写隔离及 C3/D/E 保护，不得开放两套写入。未改生产配置或全局导航。

## 验收与限制

* Maven 3.9.9 离线 MobilePurchasesTest#weightedAndFrozen 1/1 通过。共 3 例，H2 PostgreSQL 模式，模拟准入。B2 当前仅计件，称重沿用 #283 在合成订单确认前模拟 V74 模式。未验证 PostgreSQL 真锁。
* TypeScript 编译器只检查五个修改的 TS/TSX 文件，零诊断。独立 Vite 与 Chromium，真实应用壳、合成接口。390 四语、767 中文、1280 中文无横向溢出，控件至少 44px，资产响应 SHA256 与计算样式见[截图同名 JSON](../reports/evidence/d1-mobile/)。中文清单沿用首轮，修正预览拍照后另存预览和四语编辑证据。
* 三户 5/1/1/3，切换分类后保留输入。固定价 1280 买 3 缺 1 合计 3840，模拟断线同号同请求重发。两张照片乱序返回，不覆盖已填 123g，移除手录后分别采用 1500g 与 1200g，5970 加 4776 合计 10746，各归指定行。另验上传失败后重试、错货号未登记、只读与旧清单切换。
* 合成照片仅测试传输和界面。未验证实体相机、AI、真实调价或生产账号。队列及未提交编辑仅在当前按品页面内存保留，离页后不恢复。无新品、补图、改正历史分配、未分配余量入库或下游结算。当前仅对有效确认行采购，未关联商品待 C1 #289。CI 和发布由 PM 跟进。

## PR #293 前端检查失败交接

2027-01-01 UTC，候选 b5ab7341，基线 c46e3fad。[原运行 53185093390 的前端作业 164697491260](https://github.com/sunshaoxuan/bobuy/actions/runs/53185093390/job/164697491260) 执行 npm test，174/175 文件、1212/1213 用例通过。唯一失败 ClientOrders.test.tsx:56:145，keeps the order list usable when opening the edit view fails。19:07:49 UTC 记录找不到 Quantity 98e8de5e-2122-451b-89c8-693439d90b60。该标识来自合成 fixture。

1. 测试直接挂载 ClientOrders，模拟 API、身份与令牌，不加载采购路由。D1 改动未触及该测试、顾客订单页、编辑组件、其四语资源、依赖锁或 Vitest 设置。未发现直接关联。
2. 第 55 行模拟首次请求拒绝并等到 temporary read error，第 56 行立即第二次点击 Edit order。失败 DOM 仍有该错误、订单 #9 和编辑按钮，未见编辑表单。ClientOrders.tsx:79 至 83 在请求开始时清空旧错误，146 行用 editBusy 控制 Ant Button loading。锁定依赖 antd/es/button/button.js:85 至 102、117 至 126 用 effect 同步 innerLoading，加载时拦截点击。错误提示已渲染与按钮已能响应可能有时序差。最终快照按钮无 loading 类，缺少点击当时状态和调用次数，不足以确认根因。
3. [既有前端作业 164677258584](https://github.com/sunshaoxuan/bobuy/actions/runs/53178656468/job/164677258584) 于 18:15:38 UTC 记录 ClientOrders.test.tsx 10/10 通过。该分支 34735b0f 只改录单组件，其基线 e9502f6d 至本批基线相关测试、组件、语言资源、依赖和测试配置均无差异。该证据支持疑似瞬态，不能代替本次失败门禁。同基线 D4 前端作业 skipped，不计通过。

本次只读调查，未执行本地复跑、未改商城、未触发或重跑 CI。本节仅保留在本机任务文档，避免推送触发新检查。交 PM 在原运行结束后处理失败作业，若同点复现，交商城测试负责人采集第二次点击时 loading 和 mocks.view 调用次数。

## #289 合入后补充范围

原 PR #293 合入 fe148b60，按 §3.5 和 R1 仅接手机按品实拍的未绑定采集、采购目录补缺、原操作号取价、官方图候选与另拍无价正面。保留商品绑定、商家权限、私有准入和生产开关。目录调价与实购确认分离，禁用时隐藏相关写入口。不改商城、全局导航、迁移或下游。前一节调查时留在本机，本次随任务文档更新归档。PM 独占 CI 和发布。

* 核 C1 现有 R1 条件、回读、原号重试和图片边界，未变部分复用 #289 测试。检查新增前端类型。
* 合成接口定向检查未绑定采集、仅补缺项、已建档重试、识别迟到与已手改、价签不自动登记、官方候选和无价正面确认及失败，按 §8、§9 验证新增区域四语手机和桌面。

接口核对发现 D1 原 quote 仅返回公开商品，无法在后续需求中核对 C1 私有商品令牌。分类树通用接口也未公开 C1 可选的前 200 个叶节点集合。仅在 D1 编排复用 C1 来源绑定和分类选项，新增一例验证私有报价读取与提交、一例验证分类开关及归属。既有营销定价和上架服务不改。

新增补图允许买齐后继续，静态检查发现旧价签采用按钮随之可能恢复可点。按剩余目标数单独限制采用，另测需求清零后保留补图但不再采用。补充验证异价冲突不建档、未到期的未来优惠不替代当前价，只检查新增分支。

### C1 手机接入结果

本节取代首批记录中等待 #289 的说明。新入口随 D1 writable、photos 展示。使用 /api/mobile/suppliers 读取可选供应商，POST /api/product-photo-intake/labels/{operation} 的 capture 只带 supplierId、market=JP 和 observedAt。原商品拍摄仍绑定商品、货号、版本及来源，不以错货号创建新品。沿用 [C1 补档与图片契约](ADMIN-V1-C1-LISTING.md)。只有未绑定采集的 NEEDS_LISTING 且未建档才出现补档表单。GET /api/merchant/trips/{trip}/purchases/listing-categories 复用 C1 实际可选叶节点，要求商家、行程准入及两个开关。有效单位、包装和日文规格依赖原识别，无法核实时提示重拍。其余仅补缺少的语言、分类和保存条件。原号 /listing 仅传档案字段，建档后 /retry 续取价格。

核对 fe148b60 的 FieldLabelPricing.apply，按日本自然日和冲突规则查单，资料完整时自动批准，校验当前及优惠时段回读，未变逻辑复用 #289 的 FieldLabelIntegrationTest 证据。手机不调用批准或公开发布接口。展示 READY.current 和独立优惠区间，原商品另核对清单价格、令牌、单位和有效期。仅明确采用才写入实购草稿，手录实购成本不回写定价。新建采购档案无对应确认需求时不分配。原号读取图片进度，官方候选仅展示安全 HTTPS 链接及来源，不自动转入图库。独立正面照片另行确认，服务端检查版本、敏感内容和图库。开关及停用同前，不自动开启生产。

* Maven 3.9.9 离线 MobilePurchasesTest#listing* 新增 2/2 通过。H2 模拟准入和来源绑定，覆盖分类准入与跨商家拒绝、私有商品无来源不回价、有来源按令牌采购且保持非公开。
* 修改的四个 TS/TSX 文件定向类型检查零诊断。Chromium 合成接口 [截图与样式](../reports/evidence/d1-listing/) 覆盖 390 四语补档、中文 390 与 1280 补图及桌面补档。无横向溢出，按钮、链接、输入与确认标签热区至少 44px。合成 PNG 为单色占位。仅补英文说明与分类，原号建档一次、取价重试一次。官方候选与来源出现，正面首次拒绝后重置勾选，重确认后成功。迟到结果保留手录 1111，未发生实购请求。末次按剩余目标限制采用后单独验证重叠优惠待核、未来 980 不替代当前 1280、已买齐隐藏采用且保留补图。前述截图的资源摘要对应此单独保护调整前的渲染。
* 未用真实相机、外部 AI 与官方来源，也未验证生产或真实 PostgreSQL。照片与草稿仅当前页面内存保留，重试需留在本页。候选链接没有自动采纳功能。公开发布仍独立。当时尚无生产准入实现。

## #293 正面图预览修复

[CodeQL 检查 164736139496](https://github.com/sunshaoxuan/bobuy/runs/164736139496) 对 6c633b96 的 PurchaseListing.tsx:193 报告两处 DOM text reinterpreted as HTML，列 16 至 25 与 70 至 79，分别对应正面照片链接和缩略图直接引用 photo.url。仅修复正面预览，原文件不再直接用作导航或渲染地址。将已解码像素与查看操作的纯文本分离，保留缩略图、放大查看、确认及原上传流程。只检查该文件的类型和该处手机、桌面预览、换图、失败及确认提交。原有建档、取价、分配证据复用。不改门禁或抑制规则，PM 跟踪原生检查。

定向结果：PurchaseListing.tsx 类型检查通过。Chromium 合成图片和接口下，390×844、1280×800 的[改动区域及计算样式](../reports/evidence/d1-preview/)无横向溢出。390 验证损坏图片不生成链接，换图重置确认，纯文本「查看原图」打开浏览器重新编码的 image/png，预览未携带合成文件附加字节。上传沿用原处理文件，模拟首次拒绝后重新确认并成功。原生 CodeQL 结果待 PM 跟踪，未在本机重复门禁。

## #293 557b70d3 前端检查交接

[失败作业 164740374069](https://github.com/sunshaoxuan/bobuy/actions/runs/53198558647/job/164740374069) 于 2027-01-01 20:59:19 UTC 报 RecommendationFromProduct.test.tsx:47:52，1227 项中仅此一项失败。实际检出 493562a，将 557b70d3 合入 9977455e 的测试合并提交。

* [上次通过作业 164736026638](https://github.com/sunshaoxuan/bobuy/actions/runs/53197212464/job/164736026638) 检出 bc85d15，将 6c633b96 合入 fe148b60。20:47:54 UTC 同文件 9/9，整次 1227/1227。两次均为 Node 20.20.2、npm test。两次主线之差只有 #291 的四个文件，无前端或工作流变更。候选之差仅 PurchaseListing.tsx 和文档证据。测试直接挂载 RecommendationFromProduct，模拟 API，未引入手机补图。该用例、业务组件、相关依赖锁、语言资源与测试配置一致，没有发现 D1 直接关联。
* 第 47 行等到 Product changed 即用第 29 行同步 getByRole 按完整名称查询。日志的按钮实际名称为 loading Register this issue with selected product，带 ant-btn-loading、aria-label="loading" 图标及 disabled 属性。快照已有 Reload、Keep this offer note 和 Original source variant。名称不匹配发生在禁用断言执行前，后续重载分支本次未执行。相邻测试第 40 至 41 行已注明相同时序并异步等候。证据指向错误提示出现时加载图标尚未退出的时序窗口，无法由快照确定退出时刻。
* 本地记录，不推送，不改推荐组件，不复跑测试或 CI。交 PM 按原生失败作业处理，上次通过不替代当前门禁。

## 同步 d9b0ee43

合并 #305 所在主线。唯一冲突是共享 UI 规范末尾并行追加，完整采用主线，独有的手机按品实购与新品补图条款移至本任务第 8 节下，链接按本目录调整。前次前端失败调查随本次更新归档。未改 D1 前端与功能代码，复用原交互及截图。

主线 V85 已提供 TripAdmission.purchaseAdmission，生产仍无 SyntheticPermit，不能靠页面开关取得写权限。以此说明更新此前准入实现缺失的历史描述。V88 需求查询采用更正后的数量，#305 的释放及留货分配另有调用路径，D1 apply 仍使用普通分配参数。合并后准入、来源锁与需求查询输入已变，仅定向执行 MobilePurchasesTest#partialReplayAndStop 覆盖手机读取、分配、缺货、重放及停用。其余原生检查由 PM 跟踪。

静态核对通过：共享规范与 d9b0ee43 完全一致，任务文档含原样第 8 节和两项 D1 验收条款，七处相对链接均有效，无冲突标记。Maven 3.9.9 离线 MobilePurchasesTest#partialReplayAndStop 在隔离 H2 与模拟准入下 1/1 通过。

## #293 d26b1e86 商品标记测试交接

[前端作业 164791199534](https://github.com/sunshaoxuan/bobuy/actions/runs/53214590544/job/164791199534) 检出 7347dc8，d26b1e86 合入 d9b0ee43 的测试提交。2027-01-01 23:16:20 UTC，1236 项仅 ProductMarkerEditor.test.tsx:11:477 失败。

* 第 11 行首次点击、模拟 assign 参数核对和等待 Markers saved 均已通过。随后同步 getByRole 按 Save markers 精确查询才失败。快照同时显示 Markers saved、按钮 disabled、ant-btn-loading 及 aria-label="loading" 图标，实际无障碍名称为 loading Save markers。失败点在 toBeDisabled 执行前。组件第 30、34、39 行分别处理保存状态、成功提示和按钮加载态。证据指向成功提示已出现、加载图标尚未退出的时序窗口，日志未记录退出时刻。
* [前一候选首次作业](https://github.com/sunshaoxuan/bobuy/actions/runs/53198558647/job/164740374069) 和[重试作业](https://github.com/sunshaoxuan/bobuy/actions/runs/53198558647/job/164751091126) 实际检出 493562a，同文件均 12/12 通过。两版均 Node 20.20.2、npm test。557b70d3 至本候选前端差异仅商家草稿与预览相关七个文件。此测试直接挂载标记编辑器，模拟 API 和用户上下文，测试、组件、标记依赖、词条、依赖锁与测试配置相同。未发现 D1 直接关联。整套测试数量不同，历史通过不能替代当前门禁。
* 只读调查，记录留在本机，未修改无关模块，未执行本地复跑、推送或 CI 重跑。由 PM 处理原失败作业。

### #308 合入后的 D1 准入与称重核对

本次随分支同步归档上次本地调查。PM 报告重跑 164801194113 命中已知 ClientOrders:56 Quantity 时序问题，不改商城，不重跑 CI。合入 37f6cbc7 后，已切换但尚无 V77 实购或缺货记录的行程在撤权或停用后会被旧推断分流到旧页。仅调整手机看板、建档分类和登记准入，使用 V85 有效模式，核对 V91 实拍计价方式及单位。最小验证限 MobilePurchasesTest，用实际行程切换覆盖无实购撤权、停用、禁止写入和已购回读，称重走真实草稿和目录单位，复用既有手机交互证据。仅核本次差异和冲突，不动生产授权。

* 看板和分类读取 TripAdmission.effectiveMode，不再在只读事务调用加锁准入。登记仍在行程锁内调用 purchaseAdmission，复核授权、开放状态与 V85 模式。只读回执保持原商家范围。
* 核对 FieldLabelListing 调用的 MerchantProductPricing.fromLabel、FieldLabelPricing 与 PurchaseLabels。主档按件对应 EACH，称重对应 PER_100G，价签须与主档和绑定单位一致。手机还核对订单单位、货号、规格、有效价及令牌。每百克价签接受 100g、100g当たり、每100克、每百克，不把 kg 或其他别名自动换算。复用 [C1 主档测试](ADMIN-V1-C1-PRODUCT-PRICING.md) 的 masterBlocksWrongBasisWithoutSale 和销售单位拒绝证据。
* 首轮 6 例中 5 例通过。weightedAndFrozen 在更新合成商品前沿用 seed 首次保存前的对象，触发 prd-1000 乐观锁。仅该用例改取最新商品版本，单跑该例，复用其余结果。
* 同一 H2 库内 store.seed() 遇到已有商品会跳过。称重用例写入的 V91 主档会污染后续按件用例。测试初始化显式恢复原有空主档，与首轮各按件用例实际输入一致。
* 单跑 weightedAndFrozen 通过。合计 6 个不同用例通过，使用 H2、真实 V85 切换与 V91 主档，测试替身只提供行程许可和建档来源。验证 398 JPY/100g 读回、1500g 和 1200g 分包、失效令牌拒绝和完成后禁写。未复跑清空主档后的整组，未验真实相机、外部 AI、PostgreSQL 行锁或生产。

### 同步 #319 的测试授权修复

PM 定位原作业 164808354416 的失败来自 MerchantStockOrdersTest 测试授权。本次仅合入 origin/main cc5bd6b4 并记录依据，最小核对为冲突、差异及直接依赖。沿用 [#319 的验证记录](ADMIN-V1-F2-ADMISSION.md)，合成测试为商家 1000 配置库存许可，deliveryOutcome 先授权并激活行程，修复后该方法 3/3 通过。未改生产名单。

#319 调整 TripAdmission 构造注入及自送使用的 requireActive(long)，D1 通过 Spring 注入，读取 effectiveMode 和登记使用的 purchaseAdmission 实现均未变。#311 调整赠送行更正和计价，未改 D1 需求读取的 MerchantAmendments.QUANTITY。合入无冲突，沿用上节 D1 六例和既有手机证据，不重复执行本地测试或重跑 CI。PM 负责原生门禁与交付。
