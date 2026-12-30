# 采购行程手机网页
从 origin/main df8f4314 建立任务分支，远端已有 codex 同名父引用，改以 mobile-trip-20261230 推送。只改手机网页和直接依赖后端。排除 iOS、结算、支付、独立后台、生产与合并。PM 负责合并发布和生产验收。

## 范围与最小验证
1. 固定行程、客户、按人、按品、管理单行栏，切换和编辑保留行程。商品浏览移除冗余主页和浏览行，保留购物车和返回。一次 Playwright 合成场景检查路径、四语窄屏、390/767/1280 布局、计算样式与截图。
2. 本商家客户档案新建编辑及加入。复用档案表单，定向验证回行程、重复加入持久去重且无订单。
3. 按人逐单代建、增删改量及已有合法状态。后端定向测试权限、错行程/客户、重复请求、并发冲突、保存与失败，核对现有状态限制。
4. 同一有效订单按分类、商品规格、单位汇总展开到客户。定向单测同名异规、不同单位、取消、多客改量。
5. 本地保存刷新、跨端更新与断线恢复。在隔离测试环境用甲2乙3→乙1验证5→3及按人核对，记录跨端观察延迟。仅追踪既有 PR 门禁，不重复预跑。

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
浏览器夹具首次启动被 Spring DevTools 源文件启动器阻止，未进入场景。仅关闭测试进程热重载后启动，复用 Maven 编译结果。

补充验证依据：旧客户接口会在轮询中读全量历史订单，改为行程内账号投影。原始 int 缺失数量会默认为 0，可能误删，改成显式必填。只新增 tripInputAndAccountScope 验证账号范围和缺量拒绝，复用已通过的其他写入用例。更新测试进程以加载修改后的类。
定向 TS 诊断发现 tripGroups.test.ts 夹具缺必填 phone，补 null 并仅复查该文件。账号姓名改从行程投影读取，补充未关联账号姓名断言。
Playwright 管理页切回按人时，ant-breadcrumb 拦截点击，实拍另见聊天悬浮按钮侵入管理热区。限定工具栏为直接子元素，聊天入口避开底栏，仅复测管理返回并续做尚未执行的桌面和商品页检查。
商品页实拍显示顶栏已有返回，底部返回重复；管理悬浮聊天入口白底白图。移除商品页重复返回并限管理区补深色 token，仅复查这两个局部，商品页等待加载后截图并实际点顶栏返回。

## 交付证据

- Java 17 + H2，MerchantWorkflowIntegrationTest 定向方法 tripCustomers、tripInputAndAccountScope 均通过。测试覆盖商家、角色、行程、客户、重复加入与建单、旧版本 409、增删改量、合法取消和非法状态、缺失输入。版本冲突使用旧版本请求验证，未作压力测试。
- Vitest 定向 tripGroups、StoreNavigation.hiddenNode 的四语移动底栏及 StorefrontContext 的返回用例，共 6 个通过。改动文件 TypeScript 定向诊断发现的夹具类型错误已修正。最终底栏精简与管理遮挡修正由 Playwright 直接验证。
- Chromium + Vite + 本地 Spring 测试配置，H2 实库、合成账号与订单。新建档案、编辑、加入后无单、分别建单。两个独立浏览器上下文共享行程 1000000。甲 2、乙 3 显示 5，乙改 1 后从写入响应到另一上下文观察合计 3 用时 12.190 秒。断网显示警告，恢复后自动取数、警告消失，按人核对乙 1。前台轮询间隔 15 秒，单次样本不代表生产延迟或上限。
- [实拍及计算样式](../reports/evidence/mobile-trip-20261230/)覆盖 390px 四语工具栏、767px 英文和 1280px 桌面原看板。390px 按钮约 71.6 × 44px，767px 约 147 × 44px，同一行，无页面横向溢出。管理返回按人和商品页购物车、顶栏返回保留 node 已通过。
- V69 仅新增关系表，回退应用可保留表。采购员行程代建允许未冻结的 IN_PROGRESS，PUBLISHED 仍要求配送日未过，行修改限未冻结、未挂起、未绑定款项或采购凭证、未采购或拣货的 NEW / CONFIRMED 单，最后一行通过取消整单处理。订单状态沿用服务端流转。取消单仅在按人保留历史。未跑生产、真实设备或 PostgreSQL 验收。

## PR #264 门禁修复
首轮 52681277061 中 ProcurementHUD.test.tsx 的 jsdom 媒体查询全部返回 false，桌面断言进入手机分支。明确桌面断点，保留全部断言。MerchantWorkflowIntegrationTest 中新增关联使后续 seed 删除档案违反外键，类级执行 V69 并先清理测试关系表。仅调整两处夹具，复用业务验证，由新提交自动门禁验证跨用例隔离及桌面断言，不在本地重复预跑。

## PM 复核修复（基于 3932078c）
- 失效输入为已开始采购的 IN_PROGRESS 行程。手机页优先选择该行程，但视图可建单判断及草稿创建、提交均用普通预订条件，已加入的新客户无法代建首单。仅在采购员行程接口使用单独的写入条件。保留普通客户、通用草稿与 PUBLISHED 日期限制。H2 定向覆盖加入后首单、重复提交、非本人商家和角色、未加入客户、错误商品、通用草稿创建和提交、过期行程。
- 原加入和改行依赖冻结派生值，重复加入还会提前返回。显式限定可写状态，终态禁加入、建单与改行，保留合法状态流转。定向覆盖 CANCELLED、COMPLETED、SETTLED 和原状态流转。Playwright 只增补 390px 进行中实际页面加入、建单、改量、按品核对及终态按钮，复用未变桌面证据。
- 既有 CI 52682029864 前端 job 163038317254 在 RecommendationFromProduct.test.tsx:39 重试时按钮仍是 loading Register this issue with selected product。仅将响应丢失后的同步查询改为等待原可访问名称恢复，保留重复提交及请求体断言，只运行该失败用例。PM 跟踪推送后的 CI。

### 修复结果
- Java 17 + H2，MerchantWorkflowIntegrationTest#activeTripOrder+terminalTrips 共 2 例通过。专用接口在持有行程锁时复核状态。普通客户的 Trip.bookableOn 未改，通用草稿仍按原条件创建和提交，拒绝用未提交的通用草稿 ID 代建。已完成行程 DELIVERED → SETTLED 的原有合法操作通过。
- Vitest 仅运行 RecommendationFromProduct.test.tsx 中 prevents double submission and retries the exact body after an uncertain response，1 例通过。没有修改商品推荐业务。
- Playwright 390 × 844，独立 Spring 测试实例和合成数据。行程 1000000 的已采购订单 1000001 使行程进入进行中。新建采购客户丙，[加入后无单](../reports/evidence/mobile-trip-20261230/active-joined-390.png)，[代建 3 件](../reports/evidence/mobile-trip-20261230/active-create-390.png)，[保存后仅一笔新单 1000006](../reports/evidence/mobile-trip-20261230/active-order-390.png)，改为 1 件后[按品展开得 2+1=3](../reports/evidence/mobile-trip-20261230/active-items-390.png)。行程 1000003 已完成，客户页无加入入口，[按人无代建及改行按钮](../reports/evidence/mobile-trip-20261230/completed-390.png)。五个状态均无页面横向溢出，计算样式同目录。未重复执行原场景，后续 CI 由 PM 跟踪。

## PRRT_kwDOQ44gus7KUWTn 关联账号代建（基于 28d2d238）
- 账号单可通过商家档案关联归组。原实现误将展示键当作档案代建身份，并用分组存在性代替加入记录，未加入且没有档案单时提交返回 403。
- 仅修复前端代建身份和加入提示。展示仍合组，明确加入或已存在档案单时优先用档案，否则仅用实际账号单的账号。客户页依据 members 显示加入状态。不得自动加入或失败后换身份重试，不修改服务端权限。
- 最小验证为 Vitest 定向检验推导关联、混合顺序、已加入以及原单身份，再用 390px Playwright + Spring/H2 关联已验证且本商家已批准的真实测试账号。验证无成员时档案代建被拒、账号代建经 requireAccount 成功，手动加入后以档案代建，留存截图和请求结果。复用其他视口和无关流程的既有证据。

### 关联账号验证结果
- Vitest 仅执行 tripGroups.test.ts 的 separates a linked profile 用例，通过。覆盖未加入、已加入、账号单与档案单正反顺序及订单身份保持。三个改动 TS/TSX 文件定向类型诊断通过。
- Chromium 390×844，独立 Spring/H2 合成数据。通过商家接口关联已验证和批准的账号 1001，行程 1000000 已有账号单 1000001。未加入时直接用档案请求返回 403，页面仅传 accountId 成功创建 1000003，回读无档案 ID 且成员仍为空。[客户页仍可明确加入](../reports/evidence/mobile-trip-20261230/linked-join-390.png)。加入后原两单保留，页面仅传 profileId 成功创建 1000005，回读仍归账号 1001。[三单合组](../reports/evidence/mobile-trip-20261230/linked-orders-390.png) · [请求和回读结果](../reports/evidence/mobile-trip-20261230/linked-identity.json)。两次写入均为 HTTP 200，未修改 MerchantOrderDrafts.requireAccount 或任何后端授权条件。
