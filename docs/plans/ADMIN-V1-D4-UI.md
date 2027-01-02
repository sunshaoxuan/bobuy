# D4 手机留货

本机授权独立 74dd，sunshaoxuan/bobuy，origin/main efd1a9fd，codex-admin-v1-d4-ui。设计 §3.3、5、6、7。只读参考 [#292](https://github.com/sunshaoxuan/bobuy/pull/292) 67fdca84 的 MerchantStock、MerchantStockController 与 ADMIN-V1-D4-STOCK.md，未合入该分支。仅商家前端、任务与证据。PM 独占 CI 和交付，须在 #292 后发布。

* B4 清单进入留货及按选择顺序转入，验证无行程少买、超购公用、已有货、独立囤货与逐件改归属、追溯。核对操作号、回执、冲突及离开保护。
* 手机按人仅已加入档案，批量查询公用和专属，验证零值、公用不累加、分页和失败。订单控件仅供后续显式准入，验证默认关闭和合成准入载荷。排除编辑器、共享路由、商城及后端。
* 仅相关 Vitest、类型检查、合成浏览器四语 390×844 与 1280×800。回退撤入口及本批前端，保留服务端实物、关联及回执，未决先按号查证。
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


因复用 B4 请求传输及路由保护，检查 requestApi 和 RequestList.navigation。首轮 requestApi 4 项通过，StockWorkspace 抽屉 JSX 缺少闭合尖括号阻断另外两组加载及类型检查，修复后只跑这两组和类型。CLI 默认 Chromium 1259 不存在，改用已有 1255。

四语双视口首轮完成，英文预览把尚未确认的件标为 Fulfilled，改为计划匹配并列出已有实物匹配顺序。仅更新受影响的实购预览截图、样式和组件类型，不重跑清单实拍和已过接口用例。

预览重采时同一浏览器被下一项导航打断，前七张已更新，最后简中桌面仍为旧图且本轮未返回样式。只补最后一张，前七张复用未改的控件几何样式。

公用转专属实拍显示原客户恢复待买提示，此时没有原专属客户。限制为有原专属客户时显示，补该页截图及类型，另完成未决返回保护。

## 挂接与交接

* /admin/trips 请购清单打开 StockWorkspace。待买或接续中选择同商品同单位件，按点击顺序匹配新购或已有公用件。新购使用 B1 的真实规格、销售单位、币种，时间按设备本地输入转为带时区的时间。按件同价，称重逐包录克重和成本，未知成本传 null。回执按当次匹配列出归属。独立囤货从留货清单进入。调整归属必填原因，原关联请购恢复以回执为准。冲突保留当前画面，刷新请购需确认离开后重新选择。未决操作在当前抽屉保留原号，不跨强制刷新。
* MobileTrip 的按人列表用 useMemberStock 查询已加入客户，无订单也能查看。StockList 按客户或公用查件，通过 control 提供每件的选择位置。StockHistory 可从留货或已落实请购进入。
* **后续订单写方**须接好 #292 的 OrderPort、D1 Admission、D3/E/F 保护、价格及余额刷新，再由订单宿主从服务端获得明确准入和目标行版本。当前无准入查询，不挂载订单按钮。由宿主维护选中 Entry、展示目标和待买抵扣预览，传 admission 与 entries 给 StockOrderControl，ADD 用可选目标，KEEP_FOR_CUSTOMER 和 RETURN_PUBLIC 必须有实际分配及目标。onConfirm 接冻结 Command，宿主调用 saveStock 并保留操作号至核实，成功后刷新订单、计数及列表。未购移回请购的 withdraw 和票据联调另由订单、D2 写方负责。禁止以本地开关推断准入。

## 结果

2027-01-02 JST，frontend 定向 Vitest 分批 10/10，stockApi.test.tsx 4、requestApi.test.ts 4、RequestList.navigation.test.tsx 2。覆盖选择顺序、少买、超购、已有件、独立采购、按号恢复、冲突、分页参数、默认隐藏与三种订单动作合成回调、直接依赖的 B4 离开保护。tsc 继承现有配置，仅含 MobileTrip、RequestList、stock 测试和必要声明及依赖，通过。

[21 张实拍](../reports/evidence/admin-v1-d4-ui/) 与 [样式及请求](../reports/evidence/admin-v1-d4-ui/checks.json)。Vite 源码、Chromium 1255、合成 API 和独立路由壳载入实际 B4 入口与成员组件。四语双视口实购和追溯，8 次挂载各一次计数，控件高度至少 44px，无测得横向越界。手机另验零专属、共用不累加、非成员隐藏、计数失败重试、两件买三件、已有货、独立称重 450g 未知成本、调整归属。模拟改归属响应 503、回执 404，Esc 无法关闭且返回禁用，原号两次查询后恢复，仅一次写入。清理本次依赖链接，临时脚本移至系统临时目录。

未使用 #292 分支运行代码，未联调真实后端、数据库锁、订单票据、整页登录和真机。库存数量与归属变化由服务端负责。PM 须在 #292 之后安排交付和线上验证。

## #305 后续手机订单操作

按 PM 回派在原分支合入 origin/main d9b0ee43，主线 UI 标准保持原样。本节取代此前未接订单动作说明，沿用上方 §8 全部验收条款。仅商家前端、本文及新证据。生产准入不变，CI 与交付由 PM 跟进。

* 按 #305 的订单写入及回执合同核对移回客户、误选公用恢复、无货部分移请购、已购取消三去向、送达后仅更正。确认来源件、目标行版本、同号重试、拒绝/冲突和未准入隐藏。
* 按 /origin 验证原请购时间、购买、票据、分配、取消和更正。按后续 D4 合同实际提供的准入和版本挂接，不用旧 TripView 推断。首次检查 853d 尚无 ADMIN-V1-D4-ENTRY.md。
* 仅新增对应 Vitest、受影响 TypeScript、手机 390 及桌面 1280 定向实拍，复用原独立留货证据。回退仅撤前端入口，保留历史和未决操作号，不降级写入。

D4-ENTRY 已提供混选预览与确认合同，补合成无单、已购抵用及称重，核对原样确认与回执。复用 merchantCall 允许只读预览 POST 不传操作号，定向验证原带号写与新增请求。

Vitest 两组 13/13。定向类型发现逐件按钮传入含 actions 的外层对象、回执闭包类型未收窄。改传 entry 并限定 disposition 分支，重查类型并用浏览器实点确认。

### 手机挂接与本批证据

* 合同依据为主线 MerchantStockController、StockDispositions、RequestLineBridge、D4-ORDERS 及 853d 的 ADMIN-V1-D4-ENTRY.md 和 MerchantStockEntry。没有合入未发布分支。新合同 KEEP_FOR_CUSTOMER 移出本件，RETURN_PUBLIC 恢复误选前待买量。/origin 提供核实票行与净额、分配和更正记录，已替代单独的 trace 请求。
* MobileTrip 的可选 stockAccess 是内部接入参数，非服务端响应格式。必须由获准宿主提供当前商家、行程、可选货成员、真实 D1 Target、逐件 allocationId/版本、允许动作、可移请购量及其他客户目标。匹配到按人行程、客户、订单、行与订单版本后打开 StockOrderDrawer。已送或出账仅传 CORRECTION，复核和其他保护以写方为准。订单变化须同步刷新授权快照。无此输入时成员留货仍只读，逐件订单按钮隐藏。主线 TripView 不含这些授权与逐件版本，未新增假 HTTP 或生产开关。无单/抵用依赖 D4-ENTRY 服务，发布前还需 PM 协调准入读取与实际联调。
* 2027-01-02 JST，frontend 定向 Vitest stockOrderApi.test.ts 9/9、requestApi.test.ts 4/4。涵盖两种移回、无货部分撤回及 B4 原号查询、取消三去向、已送更正、拒绝未授权目标、原样确认与同号恢复。临时 tsconfig 继承项目配置，仅包含 MobileTrip、stockOrderApi 测试、声明和依赖，修正后 tsc 通过。
* [新增 13 张实拍](../reports/evidence/admin-v1-d4-ui/orders/) 和 [样式与合成请求](../reports/evidence/admin-v1-d4-ui/orders/checks.json)。Vite、Chromium 1255、createBrowserRouter 载入实际 MobileTrip，合成 API 与可选接入参数。缺准入隐藏入口，四语 390×844 和 1280×800 展开来源及票行无写入，抽屉控件高度至少 44px。手机实点改配、无货移请购时间留空、仅更正动作、跨专属与公用混选、抵用一件和称重新增一件、首次确认 409 后保留两件并重新预览确认。无 receive 或旧订单写入。已结束临时服务，测试壳移至系统临时目录。
* 未使用真实准入、后端、生产数据或真机。主线 UI 标准未修改。本次没有执行 CI、合并 PR 或上线。

## #316 实际授权接入

PM 指定 GET /api/merchant/stock/trips/{tripId}/access。#293 d26b1e86 的 MobileTrip 改动限于按品和导入，本批只改按人授权及工作区作用域，不改按品、ProcurementHUD、导航或后端，不合入未发布候选。替换前文 stockAccess 参数，保留 §8 验收。最小验证为真实 MobileTrip 合成 HTTP 的按需读取、写后重读、主体及行程切换时晚到响应、失败与撤权不放行、相关类型及受影响界面。回退关闭订单入口，不放宽服务端准入。PM 独占 CI 与交付。

#316 宿主授权快照条款已核对。首次浏览器已通过按品不读、按人入口和无单成员选货，临时拦截脚本漏声明 writes 导致 withdraw 响应中断。补变量，仅续验写后与切换，并取缺失计算样式。

### #316 结果，取代此前需宿主注入 stockAccess 的限制

核对 853d 的 ADMIN-V1-D4-ENTRY.md「宿主授权快照」和 MerchantStockAccess.Snapshot。真实 MobileTrip 在按人且在线、有已加入成员或订单时，按每次行程视图读取授权，无单成员也可接入。写后立即撤下旧授权，刷新行程、成员计数和授权。主体变化重建工作区，行程或视图变化不接受旧响应。停用、失败、错主体、版本失效不开放对应写操作。已打开抽屉在授权失效后保留输入，未决请求只可核对回执，查无回执不允许无授权重发。写时准入和锁由服务端继续执行。

2027-01-02 JST，frontend 的 vitest run src/components/useStockAccess.test.ts 3/3 通过，覆盖主体/成员/行版本、延迟与失败、撤权后移回和移请购均不重发。临时 tsconfig 仅含 MobileTrip、该测试、声明和导入依赖，tsc 通过。[手机与桌面证据](../reports/evidence/admin-v1-d4-ui/access/) 和 [请求顺序及计算样式](../reports/evidence/admin-v1-d4-ui/access/checks.json)。Chromium 1255、真实 MobileTrip 与 createBrowserRouter，合成 HTTP。按品不请求；无单成员可选货；一次移请购后第二次读取为空，逐件入口消失。延迟行程 8 响应后切回 7 并返回 503，旧响应不放行；主体 42 切换 43 后晚到的旧授权也不放行。复用原四语控件验证。本批未合入 #293 或 #316、未跑全量或生产。发布仍依赖 #316 及其服务端准入，未验证真实账号、数据库锁或真机。

## #296 原生前端失败调查，交 PM

2027-01-02 JST，原分支 c0918121，按 PM 要求仅读原生记录和相关源码，未重跑 CI 或本地测试，未改推荐组件、测试或工作流。以下为本机交接记录，不推送触发新检查。

* [失败 job 164797077822](https://github.com/sunshaoxuan/bobuy/actions/runs/53216465543/job/164797077822) 检出 c0918121 合入 b55e7ae6 的临时提交 17476d4b。Vitest 1251/1252，唯一失败为 RecommendationIssueDateEditor.test.tsx:83:282。该文件 46/47。D4 相关 useStockAccess 3、stockOrderApi 9、stockApi 4、requestApi 4、RequestList.navigation 2 均通过。
* [前一轮 job 164792372817](https://github.com/sunshaoxuan/bobuy/actions/runs/53214956802/job/164792372817) 检出 2badde17，树与 251466a8 相同，期次文件 47/47，总计 1249/1249。两轮均为 runner 镜像 20261220.41.1、Node 20.20.2、npm ci、npm test、Vitest 1.6.1。[检出差异](https://github.com/sunshaoxuan/bobuy/compare/2badde171861cc1dd5464e792e0843bf72669d54...17476d4bb40b6117fdd2f97f3e9ce734fdfadb8e) 的前端文件仅 StockOrderDrawer、stockApi、stockOrderApi、useStockAccess 及其测试、MobileTrip。期次组件和测试、锁文件、Vitest 配置、setup 及工作流相同。全套多了 3 个测试，不能推定两轮调度相同。
* [第 83 行](https://github.com/sunshaoxuan/bobuy/blob/c0918121a233c0061a9a4028507b59bf4bf17b52/frontend/src/components/RecommendationIssueDateEditor.test.tsx#L82-L84) 模拟提交 11 月 2 日却收到 11 月 3 日。已等到不一致提示，onSaved 未调用和原日期保留断言已通过。随后同步 getByRole 精确匹配 Save issue date，尚未执行最后的 toBeDisabled。失败日志的可访问角色列表显示按钮名为 loading Save issue date，DOM 有 disabled、ant-btn-loading 和 aria-label="loading" 图标，按钮文字仍在。
* [组件第 86 至 94、121 行](https://github.com/sunshaoxuan/bobuy/blob/c0918121a233c0061a9a4028507b59bf4bf17b52/frontend/src/components/RecommendationIssueDateEditor.tsx#L86-L121) 拒绝错配，清除 busy 并要求重读。锁定的 Ant Design 5.15.3 的 es/button/button.js 第 79 至 102 行由 effect 同步 innerLoading，图标仍在时可访问名称包含 loading。错误提示出现与按钮名称恢复之间有时序窗口。相邻 409 和网络失败测试已分别在 56ab94aa、44f355d1 改为 await screen.findByRole 后断言禁用。该用例独立渲染 Editor，使用注入的模拟读写，组件仅导入 React、antd。未见与 D4 的直接调用、样式或共享测试配置关联。
* 结论为本次快照命中了精确名称查询的时序窗口，未确定具体调度诱因。原门禁仍失败，历史通过不替代本轮。PM 可将第 83 行交推荐测试维护方按相邻用例等待名称恢复并保留禁用断言，本批不越界修改。

### #296 同步主线 75aa1f26

PM 已确认 c0918121 原门禁转绿。上节调查记录随本次必要合并保留。#314 合入后 MobileTrip.tsx 与 D4 共改手机行程宿主，需解决内容冲突。范围限双方挂接，最小验证为宿主定向类型检查及对照两侧差异核查汇总行程、商品采购和小票、客户库存准入与切换隔离，检查本次文档及宿主空白。复用原功能通过记录，不重跑 CI。

唯一冲突在管理页和工作区相邻两行。保留 ProcurementDashboard 的 summaryTrips={trips} 与 Workspace 的 owner={owner}、key={id}。以共同祖先为基准，分别比对合并结果相对两父版本的增删行及次数，均与另一侧改动一致。核对 MobileReceipts、MobilePurchases 及 useStockAccess 的主体、行程和页面条件均保留。复用锁文件相同的依赖，以临时配置继承 frontend/tsconfig.json，入口仅 MobileTrip.tsx 与 src/*.d.ts，tsc -p d4-tsconfig.json 退出 0。未重跑既有功能集或浏览器验收。

### #328 合入后的手机摘要与留货入口

8d00a737 与主线 cb5c6848 同改 MobileTrip。主线隐藏内部标识并重整样式，旧截图无法证明新挂接效果。本批只合并主线、解决手机宿主冲突并处理本 PR 商家请购、留货、订单抽屉中的内部标识。保留货号、客户编号、位置序号和原操作幂等载荷。沿用上文第 8 节，最小验证为相关入口 TypeScript、可见字段核对、手机按人打开库存及摘要、追溯和抽屉交互与样式。复用已有接口、重试及授权测试，不改商城，CI 归 PM。

首轮类型检查和手机按人、预览通过。追溯截图中小票版本与净额连写为 v1Net，另发现客户档案缺失时 StockFilter 仍向 Select 传入无选项的内部值。调整 StockList.tsx 的分行和缺档回退，仅复核此文件类型、追溯与缺档选择器。保留按人和预览证据。

唯一冲突文件 MobileTrip.tsx 保留主线 productSummary、订单序号、原样式及按人库存入口和逐行准入。库存列表与预览复用请购的限并发目录查询，缺档保留规格与单位。抽屉使用客户编号、客户下的订单和行位置及商品摘要。追溯保留来源类型、实购时间、金额、归属变化与原因，回执显示动作和数量。内部引用与幂等号用于请求和校验，旧截图中的标识展示已废止。

* 复用锁文件匹配的依赖。临时 tsconfig 继承前端配置，入口 MobileTrip、RequestList 与 src/*.d.ts，tsc 退出 0。后续 StockList 单入口及声明检查退出 0。
* Chromium 英文 390 × 844，真实路由与组件，模拟接口。[按人](../reports/evidence/admin-v1-d4-ui/summary/people.png) 显示客户编号 001、货号 MILK-85、专属及公用件数。[逐件追溯](../reports/evidence/admin-v1-d4-ui/summary/trace.png) 小票与净额分行。[选货抵用](../reports/evidence/admin-v1-d4-ui/summary/preview.png) 显示订单及行位置。可见文本未出现测试内部引用，缺档选择器不回显原始值。相关按钮高度至少 44px，圆角 8px，无阴影，测量未见横向溢出。[计算样式](../reports/evidence/admin-v1-d4-ui/summary/checks.json)。
* 仅调用模拟预览，无实际写入。浏览器无错误，有 React Router 未来版本提示。其他语言、桌面与已有写入流程沿用前批覆盖，未在本次新样式下复测。未改商城或共享样式。
