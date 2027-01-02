# B3 商家手机改单

本机授权，sunshaoxuan/bobuy main 11df2df0，设计 §3 至 §7，基线 CD 53209085581 进行中。PM 独占 CI、合并、生产。只读参考 #295、#310，在 Orders 已展开订单内独立挂接，不改草稿、计价汇总、商城、二期及实物写方。

* #301 GET 状态未提供准入，停用时也可读。只增只读能力查询，共用当前准入与订单保护，验证默认拒绝、开放、越权及停用，只跑新增方法。
* 按行 ID 计算差异，已分配与缺货为下限，换品只换待买，已购交 D4 逐件处理。复用 B1 抽屉。验证同品异行、增减换、原因、停止清空、版本冲突、断线查回执与同号原载重试。
* 仅做新增模块定向测试及隔离合成接口浏览器验收，不接生产。停用撤销行程许可或撤下入口，保留 #301 和未决操作号、回执与历史，不回退已写数据。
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


首轮手机同名两行名称和规格重复出现，英文挤占编辑空间。合并 B1 选品标题与行标识，仅更新编辑态四语和双断点截图，核对、冲突态复用首轮结果。另补会话重载后原请求体丢失且查无回执的恢复分支，确认新版本后才开放重新编辑。仅补该分支及提交重试、差量测试和改动处类型检查。

补测确认未准入无入口，重载后无回执时复用了版本冲突文案，且脚本按文字命中提示和按钮两处。改为原请求未保留提示，按按钮角色继续验证恢复及提交，复用已通过的入口、四语布局及接口测试。

## 验收与接入

商家订单管理展开订单，GET /api/merchant/order-amendments/{orderId}/capability 明确返回 true 才显示调整入口，缺少许可时不展示。打开时重新检查并读取 #301 状态，原样提交 expected。未决回执独立保留查询入口。按账号和订单隔离，sessionStorage 只保存操作号与基础版本，请求体只留内存。断线先查回执，仍无回执仅允许人工原号原载重试。重载后无请求体且查无回执时核对当前版本与商品行再重新编辑。已分配行就地打开现有 D4 逐件处理抽屉，按客户、行程、行身份及版本核对授权。换入默认 1 件，需核对新品数量与单位。

2027-01-02 JST，Maven 离线 MerchantAmendmentsTest#mobileCapability 1/1，模拟准入，H2 合成订单。JaCoCo 报告提示既有 MerchantMultiDrafts 三个内部类型执行数据与当前类不一致，不据此报告覆盖率。Vitest amendmentApi.test.ts 5/5。Orders.tsx 和新增测试为入口的定向 TypeScript 检查通过。复用 lockfile 一致的依赖，未安装或启动全栈。

Playwright Chromium 隔离挂载真实 Orders、I18nProvider 和样式，合成接口。390×844 四语、767px 和 1280×800 英文，编辑和核对区无横溢，操作控件至少 44px。验证关闭准入、同商品两行独立操作、分配下限、选品换入、核对原因、409、重载无回执和一次提交后 v3 到 v4 回读。重载时中止了首屏在途查询，模拟 404 与 409，Ant Design 静态 message 有上下文警告。未验证原生手机键盘、真实账号、真实生产或并行 PR 组合。证据见 [截图及计算样式](../reports/evidence/admin-v1-b3-amend-ui/)。

## #313 无回执恢复

f9e47481 提交未到服务端，重载后只剩 v3 操作号，另一设备改至 v4，查回执 404 时原逻辑要求版本相等，永久停留在查询。仅调整无原载且缺回执的恢复分支，复用四语重新读取按钮。新增组件定向测试覆盖同版本、新版本、读取失败和旧视图，核验不重发、不丢其他操作、重开可继续编辑。复用此前其他测试和截图，仅补恢复状态手机与桌面验收。

查无回执后需主动重新读取。回读匹配订单、行程、当前版本及商品行，且版本不低于旧操作时才清掉对应标记。旧列表触发刷新，读取失败保留标记。不推断旧请求成功，不自动重放。

Vitest MerchantAmendmentRecovery.test.tsx 3/3，测试入口定向 tsc 通过。Chromium 隔离挂载真实组件和样式，模拟 v3 到 v4，中文 390×844 和英文 1280×800 均恢复至数量 5，清除原标记，全程仅 GET。按钮高 44px，无横溢。证据见同目录 recovery-styles.json 及两张 recovery 截图。未连接真实订单或生产。

## #313 同步主线

按 PM 要求将 origin/main d9b0ee43 合入 f48b854e。V89 后 StatementsTest 缺少 DeliveryLedger，复用 [#305](https://github.com/sunshaoxuan/bobuy/pull/305) 的修复和 交接中 StatementsTest 5/5 结果（原 job 164780664398）。仅核对合并冲突、直接影响、验收条款和证据路径，未变化的改单行为复用上文验证。共享规范以主线为准，专属验收记录保留在本文件。

### 商家订单未购调整抽屉

按规格、货号与展示顺序区分同名商品，目录标题复用 MerchantProductRow。并列显示已分配、缺货和待买，调整总量时保留原值与差量。底部核对区与行列表独立滚动，窄屏按钮可折行，数量加减键 44px 见方。提交结果不明时先查原回执。样例见 [B3 手机改单验收](../reports/evidence/admin-v1-b3-amend-ui/)。

唯一冲突为共享规范末尾追加。主线的对话预览与多行草稿改动未修改本 PR 的订单入口和改单组件。见[手机恢复](../reports/evidence/admin-v1-b3-amend-ui/zh-CN-390-recovery.png)、[桌面恢复](../reports/evidence/admin-v1-b3-amend-ui/en-US-1280-recovery.png)及[计算样式](../reports/evidence/admin-v1-b3-amend-ui/recovery-styles.json)。

## #313 同步 #316 与 #309

fb919292 提取手机准入校验，#316 在相同位置新增 WITHDRAW 末件取消、赠送行限制和待价分支。合入 bb4d784e，合并时仅共用订单锁定与计价模式校验，手机准入不使用撤回例外。保留主线 V87 测试夹具、V88 写入和 #309 公共 QUANTITY。因共用判断与夹具改变，离线 H2 仅验 MerchantAmendmentsTest 的 mobileCapability、manualSwapAndReplay、withdrawAndFreeze。比对主线写入分支与原 PR 前端，复用 #316 的末件与处置验证、#309 查询验证和本 PR 无回执恢复证据，不重跑其他检查。停用沿用上文。

唯一冲突 MerchantAmendments.java 已解决。与主线比对，WITHDRAW 末件取消、赠送零价及禁止增量、称重待价、公共 QUANTITY 均保留。手机入口沿用正价按件限制。上述三项离线 H2 测试 3/3 通过，失败、错误、跳过均为 0。复用 [#316](https://github.com/sunshaoxuan/bobuy/pull/316) 含 protectLastAndSpecial 的 12/12 及 [#309](https://github.com/sunshaoxuan/bobuy/pull/309) 查询证据。改单前端与 fb919292 一致。未测真实 PostgreSQL 或生产。

## #313 合入 #328

5bcd33bb 抽屉标题暴露 businessId 和缺别名时的 customerId，商品缺名、缺货号时暴露商品键，行说明和数量控件还含内部行号。合入 cb5c6848 后在 Orders 沿用主线订单摘要和列表序号，商品复用 productSummary，保留业务货号，按展示顺序区分同名行。仅改本批商家入口、抽屉和直接验证，不改商城及共享样式。沿用上文 §8 和停用方式。

最小检查为 Orders 及改动组件定向类型检查、合成订单挂点与手机编辑到核对，覆盖缺名、同名、无货号、可访问名称与无回执标题。按 §8 仅补相关视口截图和样式。写入、断线防重逻辑不变，复用先前验证。

首次 Playwright 本地 Vite 导航等待 load 超过 8 秒，未进入挂点。将导航与控件等待分离，延长本地加载窗口，继续未取得证据的视口。类型检查和无回执标题定向测试已通过，沿用结果。

Orders 和恢复测试入口定向 tsc 通过，Vitest 仅运行 pending revision 3，1/1 通过。Chromium 载入真实 Orders、主线工作区样式及模拟 API，390px 四语、767px 和 1280px 英文通过。抽屉摘要与列表一致，文本及 aria-label 未出现样本内部键，保留 SKU-281。中文手机同名第二行从 3 调至 4，其他行不变，缺名无货号加购显示未命名商品和规格。核对后未提交。控件至少 44px，无横溢。以[手机编辑](../reports/evidence/admin-v1-b3-amend-ui/zh-CN-390-summary-edit.png)、[手机核对](../reports/evidence/admin-v1-b3-amend-ui/zh-CN-390-summary-review.png)、[桌面](../reports/evidence/admin-v1-b3-amend-ui/en-US-1280-summary-edit.png)与[计算样式](../reports/evidence/admin-v1-b3-amend-ui/summary-styles.json)为 #328 阶段摘要验收，旧截图仅记录历史交互。未使用真实账号或生产。

## #313 手机作业就地处理

c29a9a29 已分配行只提示另去留货管理，切页会丢未存输入。标题暴露版本，序号优先且无名商品未提示核对。按定稿 §7 与上文 UI §8，合入 4798e55c，仅改商家改单抽屉和直接接点。就地复用 D4 抽屉和授权检查，保留输入，处置后禁止旧快照写入。停用可撤下行入口，不改 D4 权限与数据。

最小验证覆盖订单行、客户、行程、版本、账号及权限不符拒绝，正确行打开与返回、处置后未存保护、名称规格及缺失提示。只做直接类型检查、合成数据手机交互、四语 390px 与英文 767px、1280px 视觉，复用历史写入与回执检查。

定向 tsc 首次报 TS2352，授权测试样本缺少库存批次、商品及成本字段。补全 StockAccess 样本，因两例均使用该样本，仅重跑该文件两例与原类型入口。

首次 Orders 隔离挂载的模拟路由把普通客户列表误匹配为行程详情，导致 accounts.map 失败。仅修临时脚本按行程精确匹配，继续未完成的视口验收。

定向 tsc 通过，Vitest amendmentStock.test.ts 2/2。复用 checkedAccess、StockOrderDrawer 及现有 D4 提交，未改业务权限。合成 API 挂载 Orders、工作区样式和真实抽屉。中文手机修改第一行 3 到 4 并填原因，第二行 500 g 客户不匹配时拦截，匹配后点一次逐件处理直达目标，返回保留原输入。模拟转公用只发一次对应第二行的 D4 请求。成功后原改单停用提交，重新读取须确认放弃未存输入，取消保留。四语 390×844、英文 767×800 与 1280×800 均验证往返、隐藏版本、控件至少 44px、无横溢。仅浏览器模拟，未测试真实设备、真实业务写入、全站导航或现场试用。

[手机改单](../reports/evidence/admin-v1-b3-amend-ui/zh-CN-390-stock-edit.png) · [逐件处理](../reports/evidence/admin-v1-b3-amend-ui/zh-CN-390-stock-unit.png) · [桌面](../reports/evidence/admin-v1-b3-amend-ui/en-US-1280-stock-unit.png) · [计算样式](../reports/evidence/admin-v1-b3-amend-ui/stock-styles.json)
