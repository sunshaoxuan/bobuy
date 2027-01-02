# 全站功能画面隐藏内部 ID

基线 sunshaoxuan/bobuy origin/main b81c9e50，分支 fix/ui-hide-internal-ids。云端交 PR，本机 PM 合入、发布和验收。不写真实数据。

|授权的展示改动|最小验证（合成数据）|
|---|---|
|行程详情、列表、切换和提示改用区域日期|标题、切换及操作目标，390/767/1280px|
|订单、录单、拆单和金额以别名、商品、组内序号区分|同名缺名、生成键、金额总计与状态|
|商家、顾客、平台及共享组件的列、回退、提示和辅助文本|静态追踪显示来源及四语，针对命中路径检查渲染和交互|

保留商品目录号、客户编号和用户原文。仅调整展示，不改数据、请求标识、路由和计算。复用已有控件与翻译。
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


## 定向复核
- 首轮变更文件类型诊断发现调价来源是对象，改为只展示来源价格和业务目录号，复核该文件与随后修改的文件。
- Playwright 首次 390px 命中无障碍快照的 /url 路由。须保留 href，故单独核对路由，只在名称及可见文字上做无 ID 断言；继续未完成的四语布局和截图。
- 首次用例过滤未选中顾客跨行程请求、客户编号与草稿目标，补跑这些定向用例。
- 390px 首图发现下一组焦点框紧贴上一行，补组距和行高。繁中模拟行程误按语言索引递增主键，已改为四语同一请求目标。因样式变化仅重取行程展示矩阵。
- 目录号快照展示补回 itemNumber，顾客会话选择框隔离过期选项，订单列统一取可读标签，需复核同名规格、聊天切换和采购展示。另补仅涉及变更断言的结账、请求回执、同名购物车、推荐审核与客户分组。
- 后端 MerchantOrderDrafts、MerchantDraftSubmission 与 StorefrontService 的缺名商品可能直接使用商品主键。补同字段比对、目录号回退、错误提示和审计摘要测试。仅复核受影响的类型、各展示路径代表用例与更新后的行程矩阵。
- 英文 390px 截图标题日期在日数前换行，改用整体换行的 time；只复核标题和截图。远端 main 新增 #325，仅后端自送和文档，无前端文件变动。

## 云端证据与边界

- 静态审查 frontend/src 下 159 个非测试 TSX 文件，结合 JSX 表达式、属性、列定义、TS 辅助函数和本地化文案检索，回查 draft、multi、WEB、连续拆单和缺名回填的服务端来源。检查商家行程、草稿、拣货、采购、对账、自送、客服、顾客订单/结账/聊天、平台商品/推荐/审核、共享控件与通知。订单标签只选描述字段，行内缺名回填等于商品键时用目录号或本组序号。保留用户原文、档案编号与目录号。
- 定向 Vitest 三批分别通过 40、13、11 例，含受改动影响的重复用例，不按总和计独立覆盖。重点见 TripDetail 四语、ProcurementHUD 21 单分币种/状态/待定、PickingMaster 原订单与商品请求、ClientOrders 四语改单、ClientBilling 确认、ClientChat 切换、MerchantCustomers 同名草稿、RequestList 回执、StorefrontCommerce 重试、displayLabels 与 API 错误。按文件取 TypeScript 语义和语法诊断，无遗留报错。
- [Playwright 实拍](../reports/evidence/hide-internal-ids/) 使用 Chromium、本地 Vite、真实 TripDetail + I18nProvider + 内存路由和商家内容样式，拦截请求，仅返回合成数据。四语 × 390/767/1280 均通过，键盘展开切换和两组金额，链接及摘要最小高度 44px，文档与所测控件无水平溢出，名称无样例键且切换 href 仍指向目标。首语言加载的详情、金额、标签和两个局部 CSS 响应按接收顺序合计 SHA-256 为 33a5eaaab691bc9d2ca3e24678100546991827fc1606e1c1ea384a06fdbd0118。
- 浏览器检查限行程详情关键区域。其他页面按风险静态检查或定向用例覆盖，未逐页实机操作。保留 URL、表单提交值、人工输入、可编辑批量交换 JSON 和核验来源凭据，不改导出内容。任意用户文字或第三方返回的自由文本不做全局清洗。无真实写入、合入或发版。

## 追加范围 · 后台排版和功能设计

同一 PR #328 继续，e61070de 已包含本次 fetch 核对的 main 1de8d5ed。不单独发布隐藏 ID 补丁。沿用上方第 8 节。仅改信息展示、层级、布局、可读标签及相关测试，不改权限、数据请求、计算、功能开关、路由或业务操作。

|App.tsx 路由清单（/admin 下）|内容设计与最小验收|
|---|---|
|dashboard、trips、orders|指标与状态分布、行程工具和表单、录单及订单明细。检查列表和主操作换行|
|order-desk、live-carts、support|识别/核对、文本与客户目标、会话及上下文。检查输入和长文本|
|procurement、picking|行程范围、摘要、采购/收款/自送、筛选和拣货清单。含按开关显示的新增功能与手机分支，检查代表内容布局|
|products、product-markers、category-path-import、category-tree|商品档案和回收、标记预览、文件校验与树维护。检查工具栏、行操作和层级|
|recommendations、suppliers、regional-shelves、customers|内容目录与文章编辑、供应商清单、地区配置、同名客户档案。检查选择及表单分组|
|basic-data/currencies、basic-data/geographic-areas|币种数值、地区搜索与层级。检查列表与状态|
|users、settings、support-memory|账号权限、AI/邮件配置、记忆检索与确认。检查主要操作、空态与长标签|
|trips/:tripId、audit/:tripId|五个详情分区和审计记录。合成 21 单 141634 JPY，状态/币种/待价、同名缺名、键盘展开收起和金额对齐。检查缺口、拣货、配送和对账代表行|
|兼容入口|核对 stock-master、deleted-products、basic-data、currencies 重定向目标，登录及找回密码保持原有边界|

按功能使用局部组件与页面作用域，不做全局 Ant 重置。定向用例只覆盖改动内容；Playwright 使用合成接口，禁止真实写入，代表页核对 390/767/1280，四语长文案及焦点，保留双视口截图并区分静态和运行时覆盖。仅跟踪 GitHub 原生 CI。

追加验证记录：首批 10 例中 9 例通过，jsdom 未模拟 summary 键盘默认动作。仅该新增用例调整为原生点击验证收展，Enter、Space 与焦点移至真实 Chromium。调整详情样式加载顺序，确保列表基础样式先于分区布局。

单例点击后 jsdom 未维持原生 summary 焦点，移除该环境的焦点断言，浏览器中验证键盘焦点样式与收起后焦点；只重跑该单例及新增受影响的页头、指标、表单和客户目标用例。首轮真实 App 五区简中正常，仪表板合成响应缺 status，补齐公共 API 外层后重查各路由，补充收起后焦点检查。

第二轮发现币种与标记表、英文仪表板和订单明细在 390px 有表内横滑。调整局部行布局、分类导入间距、客服无会话状态和采购工具分组。修复合成数据的 live-carts 裸响应、执行日期、行程枚举及脚本收起焦点变量作用域。定向复测相应页面，补齐其他后台页面的合成检查。

复核远端新增 main e279ec5d（#317）。在原 PR 分支同步，补查 Orders 内 PriceDesk 逐份价格、包价、历史与操作目标，抽屉标题复用安全订单名称，合成数据只读验证，不提交价格。

价格抽屉发现业务键、历史操作者号及修订号直出，改为当前订单描述、历史内人员序号与时间。复核订单显示及读取、客服切换、工作台列布局、采购工具及待核价文案；商品档案模拟数据更正为分页对象，拣货改用分份数据，客户图标改为 44px 后复测；文字请购增加字段间距。

按改动文件定向 TS 诊断发现 PriceDesk.Editor 的异常分支仍使用 t，恢复该解构，仅复核该文件。

终检仅重查改动过的审计过滤器、记忆检索说明、请购提示、逐份拣货标号和采购状态。采购桌面等待读取合成订单后再截图。

开发模式 StrictMode 下采购桌面首批回调被旧请求隔离，8 秒内仍在加载，仅针对桌面将等待时间延至覆盖一次既有 15 秒轮询，未修改读取逻辑。

审计空态已核对，补充财务审计专用路径合成记录，验证前后值同屏且无业务键。

## 后台交付核对（替代首版行程截图）

基线 e279ec5d，包含 #317。兼容路径 stock-master、deleted-products 仍走商品档案及回收视图，basic-data 与 currencies 仍指向币种；静态核对路由，未改变权限或跳转。18 个商家入口、3 个平台入口、行程五区、财务审计、核价抽屉均通过真实 App 本地 Chromium 分批打开。下表按入口列出本次检查的状态与截图。

|/admin 下入口|检查内容|截图宽度|
|---|---|---|
|dashboard|经营指标、送货安排、订单、状态计数，手机分行|[390](../reports/evidence/admin-workspace/dashboard-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/dashboard-zh-CN-1280.png)|
|trips|发布表单、执行日期、回收筛选、送货表行与操作|[390](../reports/evidence/admin-workspace/trips-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/trips-zh-CN-1280.png)|
|orders|行程上下文、状态与批量操作、订单草稿、展开行的数量与单价|[390](../reports/evidence/admin-workspace/orders-page-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/orders-page-zh-CN-1280.png)|
|order-desk|原文和识别结果双栏，移动端上下排列，空态|[390](../reports/evidence/admin-workspace/order-desk-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/order-desk-zh-CN-1280.png)|
|procurement|移动行程清单与固定导航、桌面行程工具、导出与结算、金额组|[390](../reports/evidence/admin-workspace/procurement-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/procurement-zh-CN-1280.png)|
|live-carts|原文预览、同名购物车、按订单核验三个区域|[390](../reports/evidence/admin-workspace/live-carts-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/live-carts-zh-CN-1280.png)|
|support|会话搜索、无会话空态，选中后按需展示客户画像|[390](../reports/evidence/admin-workspace/support-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/support-zh-CN-1280.png)|
|picking|行程选择、按人/类别/单品分组，合成只读份额与重量|[390](../reports/evidence/admin-workspace/picking-page-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/picking-page-zh-CN-1280.png)|
|products|商品档案录入、筛选、商品卡片、目录号和操作|[390](../reports/evidence/admin-workspace/products-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/products-zh-CN-1280.png)|
|product-markers|标记预览、排序、启用状态及编辑，手机表格转分行|[390](../reports/evidence/admin-workspace/product-markers-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/product-markers-zh-CN-1280.png)|
|category-path-import|模板下载、推迟编号、文件和预览按钮分组，未上传|[390](../reports/evidence/admin-workspace/category-path-import-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/category-path-import-zh-CN-1280.png)|
|category-tree|结构交换、层级节点、图片和操作组|[390](../reports/evidence/admin-workspace/category-tree-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/category-tree-zh-CN-1280.png)|
|recommendations|列表、创建与翻页空态，文章编辑和上传队列样式静查|[390](../reports/evidence/admin-workspace/recommendations-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/recommendations-zh-CN-1280.png)|
|suppliers|新增入口、名称、规则和编辑表格|[390](../reports/evidence/admin-workspace/suppliers-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/suppliers-zh-CN-1280.png)|
|regional-shelves|配置类型与对应对象选择，初始未选状态|[390](../reports/evidence/admin-workspace/regional-shelves-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/regional-shelves-zh-CN-1280.png)|
|customers|同名档案、客户编号、排序、编辑与已注册区|[390](../reports/evidence/admin-workspace/customers-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/customers-zh-CN-1280.png)|
|basic-data/currencies|代码、符号、小数位、启用与保留状态换行|[390](../reports/evidence/admin-workspace/basic-data-currencies-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/basic-data-currencies-zh-CN-1280.png)|
|basic-data/geographic-areas|层级选择、当前选择、地区列表空态|[390](../reports/evidence/admin-workspace/basic-data-geographic-areas-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/basic-data-geographic-areas-zh-CN-1280.png)|
|users|平台用户数、角色筛选和账户表行|[390](../reports/evidence/admin-workspace/users-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/users-zh-CN-1280.png)|
|settings|AI 与邮件配置分组、就绪和操作区，未测试外部连接|[390](../reports/evidence/admin-workspace/settings-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/settings-zh-CN-1280.png)|
|support-memory|平台记忆检索、禁用态，未清空|[390](../reports/evidence/admin-workspace/support-memory-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/support-memory-zh-CN-1280.png)|
|trips/:tripId 录单|展开 21 单、同名缺名、待核价与右对齐金额|[390](../reports/evidence/admin-workspace/orders-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/orders-zh-CN-1280.png)|
|trips/:tripId 缺口|商品与缺口数量|[390](../reports/evidence/admin-workspace/deficit-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/deficit-zh-CN-1280.png)|
|trips/:tripId 待拣|订单描述、商品与已拣/订购数量|[390](../reports/evidence/admin-workspace/picking-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/picking-zh-CN-1280.png)|
|trips/:tripId 配送|自送核对概览、地址状态与自取，兼容概览分支|[390](../reports/evidence/admin-workspace/delivery-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/delivery-zh-CN-1280.png)|
|trips/:tripId 对账|客户与应收、实收、待收分列|[390](../reports/evidence/admin-workspace/ledger-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/ledger-zh-CN-1280.png)|
|audit/:tripId|返回、完整性、过滤器、前后值和操作人|[390](../reports/evidence/admin-workspace/audit-82731-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/audit-82731-zh-CN-1280.png)|
|orders 核价抽屉|单份价格、整包选中、历史展开，未提交|[390](../reports/evidence/admin-workspace/price-zh-CN-390.png) · [1280](../reports/evidence/admin-workspace/price-zh-CN-1280.png)|

- [折叠 390](../reports/evidence/admin-workspace/collapsed-390.png) · [折叠 1280](../reports/evidence/admin-workspace/collapsed-1280.png) · [四语订单及核价证据目录](../reports/evidence/admin-workspace/) · [逐视口测量](../reports/evidence/admin-workspace/widths.tsv)。每个入口测简中、英文 390/767/1280，金额与核价另有繁中、日文。以文档 scrollWidth 和选中控件/表格的内部宽度检查排版，合成界面在测量点无横向越界。截图为代表视区或长页面，不包含每个折叠项。
- 订单组以 21 单、141,634 JPY、其中一单另有 1 项待核价演示。Enter 打开、Space 收起，确认焦点保留、可见轮廓、行程链接和摘要高度至少 44px、21 行金额右边界一致及 tabular-nums。无障碍快照排除 URL 后检查合成主键、UUID、拆单键。核价切换整包、展开记录，保留时间、来源、价格与原因。服务端只给操作者号，使用当前历史列表首次出现顺序区分，序号不跨列表关联。读历史仍使用原订单、行、分配三段标识。
- 本轮 Vitest 分批验证：首批 9 例通过、1 例 jsdom 限制，改后该例随 8 例通过。同步 #317 后 7 例通过，含独立 PriceDesk 历史与读取目标、待价、订单、客服切换、标记、仪表板、采购工具。各批有重叠。变更文件定向 TypeScript 诊断及 git diff --check 通过。
- 仅本地合成接口，拦截外站、非 GET 和 WebSocket，未提交真实业务操作。终端使用 Vite 开发模式，采购桌面在既有轮询后读取成功。未验证真实环境开关、收付款、上传、导入、外部服务、全部弹窗或每种数据组合。空态与有数据状态按表选取，未作全站四语逐状态实机验收。原有可编辑编号输入、业务编号、用户自由文本、URL、操作键与数据计算保留。交本机 PM 决定合入和发布。

## PM 复验失效例与补验范围

- audit-82731-zh-CN-390.png 仍有 PRICE 和 amount:5500。此前只断言无主键且金额存在，遗漏业务语义。按四语本地化审计事件、变动前后、字段和值，数字用界面语言格式化，未知键、主键、未知枚举和无法解析内容不直出。
- 自送概览联系人缺失时只剩 1.，改为带订单序号和可读占位，保留地址核验状态。只补验审计与自送相关展示、四语、窄屏与证据，沿用第 8 节。

补验时 main 新增 0089fa7b（#326）且与自送有冲突，新增配送历史和跨行程包裹使用主键、业务键。同步后保留跨行程选择、按次追溯，补验这些自送显示和选择目标。审计模拟完整性接口需精确匹配路径以区分明细与校验，更新审计截图。

### PM 复验结果

- 已同步 main 0089fa7b。财务审计与采购时间线共用 AuditEntry，覆盖服务端 11 类事件和 PRICE 样例。已知业务字段按类型显示，金额不猜币种，无法识别的键、原始对象和枚举不透出。自送无地址、空白联系人显示「未填写联系人」。跨行程包裹使用已加载区域及日期、商品与序号；历史接口只有引用时按当前历史列表的首次出现顺序区分行程、订单和操作人，保留每次交付的结果、时间和包件数。序号不跨列表使用，不参与请求。
- 定向 Vitest 首批 6 例、同步后自送 7 例通过，含 1 例重复。覆盖四语价格前后、未知事件、损坏值、缺联系人、跨行程显式选择与失败重试、按次追溯；模拟请求，未写真实数据。受影响文件 TS 定向诊断通过。
- Chromium 仅补验审计和自送概览，四语各 390/767/1280，共 24 个测量点。审计核对本地化事件、两组业务标签、5,500 和 6,700、无样例技术键；自送核对缺省文案和无裸序号。已刷新 [审计手机](../reports/evidence/admin-workspace/audit-82731-zh-CN-390.png)、[审计桌面](../reports/evidence/admin-workspace/audit-82731-zh-CN-1280.png)、[自送手机](../reports/evidence/admin-workspace/delivery-zh-CN-390.png)、[自送桌面](../reports/evidence/admin-workspace/delivery-zh-CN-1280.png)，四语见同目录。采购时间线复用组件，跨行程抽屉由单测覆盖，未重跑其他页面。

GitHub 前端检查 53249896038 在本 PR 已改的 ClientOrders.test.tsx:56 “打开编辑失败后重试”未找到 Quantity Tea · pack。失败提示出现后 Ant 按钮的内部 loading 由 effect 解除，原测试立即点击有竞态。仅调整该用例等待可交互，检查第 2 次读取仍指向同一订单并保留标签断言，仅跑该失败用例，未改运行时代码。

重试用例追加的可见性检查在 jsdom 解析 Ant Select 复杂选择器时抛 SyntaxError。恢复按原标签检查 DOM，按文字定位所属按钮，仅重验同一用例。

该单例已通过，确认第二次调用读取 row.id 且可按可读数量标签找到输入框。
