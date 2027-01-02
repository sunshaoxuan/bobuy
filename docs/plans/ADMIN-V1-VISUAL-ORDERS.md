# 订单和桌面采购首屏

用户授权本地独立工作树，sunshaoxuan/bobuy ccb6462c。对照 ADMIN-V1-VISUAL 的 390-filled、390-orders、390-list、1280-orders 和 1280-people。App 路由将 /admin/orders 挂到 Orders，另有 /admin/order-desk 聊天页不改。ProcurementHUD 桌面实际使用 ProcurementDashboard。仅调整这两个挂点的首屏展示和局部样式，订单去重行程信息、优先创建和客户商品数量、折叠批量操作。桌面采购弱化终结操作、去重状态。不改录单抽屉、移动采购、商城、权限、业务或数据。回退仅撤回本批页面和样式。PM 管理 CI、合并及发布。

最小验证为相关组件定向用例，合成接口四语 390、767、1280 订单空单与 21 单、批量展开和禁用状态，桌面采购空单与原确认入口。仅在本地采集截图和计算样式。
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

首选本地端口占用，使用 25286。Vite 冷启动导航在 14 秒超时，无有效截图。复用现有进程等待页面挂点，继续缺失的视口验证。

本机并行负载高，订单 3 条定向测试已通过，采购挂点 renders profit 在默认 5 秒内未完成。仅将该例超时调整至 60 秒补验。Vite 预处理完成后已取得中文 390 有单和展开截图，复用该结果。
桌面采购按钮按 danger 类名定位超时，未得截图。改为按工具栏实际按钮顺序定位并核对文案与弹窗。
临时定向类型配置缺少已有 src/libheif-bundle.d.ts，导致引用链 productPhotoUpload 报错。补入该声明，仅重查两个页面的引用链。
实拍发现 Ant 默认 danger 文字 rgb(255,77,79) 在白底对比不足，桌面空单截图仍在加载。仅加深终结操作前景色，按四语空态可见后采集。订单空单切换冻结用例同一 hash 未重新导航，改用各合成输入独立查询参数，只继续缺失组合。

## 结果与证据

* Vitest 的 Orders 创建入口、摘要和绑定订单确认 3 例通过。ProcurementHUD 的 renders profit/load/reconcile sections 单例补验通过。针对两页入口的 tsc 通过。终结按钮最终颜色以浏览器计算样式验收。
* [390 有单](../reports/evidence/admin-v1-visual-orders/zh-CN-390-filled.png) 显示六张完整卡片。首单样例没有客户别名，保留序号和商品，第二张能辨识林先生、车厘子和数量。摘要展示前两项，更多商品展开查看。[展开](../reports/evidence/admin-v1-visual-orders/zh-CN-390-list.png) 的空规格不再占行。[英文批量操作](../reports/evidence/admin-v1-visual-orders/en-US-390-bulk.png) 支持键盘展开，[冻结行程](../reports/evidence/admin-v1-visual-orders/zh-CN-390-frozen.png) 的三个按钮均禁用。
* 截图使用本地 Chromium 和合成接口，复用 21 单输入，缺少 totalAmount 时保留金额不完整提示。未执行订单变更、拨款或生产请求。CI 和发布交 PM。
* 简中、繁中、英文、日文在 390、767、1280 宽度分别采集空单和 21 单，均未横向溢出。全部有单样例第一屏可见第二位客户与商品数量。[767 英文](../reports/evidence/admin-v1-visual-orders/en-US-767-filled.png) 和 [1280 简中](../reports/evidence/admin-v1-visual-orders/zh-CN-1280-filled.png)。
* [桌面采购](../reports/evidence/admin-v1-visual-orders/zh-CN-1280-people.png) 只验证首屏工具栏、订单空态和确认弹窗。利润和重量区没有合成统计，显示数据不可用，不据此判断线上统计。[计算样式](../reports/evidence/admin-v1-visual-orders/styles.json) 中 bottom 为控件底部相对视口的纵坐标，单位为 CSS px。
* 桌面采购四语均打开确认弹窗后退出，未确认。控件高度均至少 44px。31 张截图含 24 张订单组合、3 张展开与冻结状态和 4 张桌面采购。

## PR #338 定向修复

PM 回派 CI 53296812090，Orders.test.tsx 的 does not offer a completed trip as a draft destination 失效。日志显示 Frozen 是地区，去重后只在选项 Frozen · 2099-02-01 出现。完成状态 Delivered 已显示，冻结阶段缺省时红色标签为空。范围限于 Orders 缺省冻结提示及该例，复用现有四语冻结说明，验证行程选择器、完成状态、冻结提示和创建抽屉排除该行程且未建草稿。仅运行该例，复用原视口等通过项，不动选择权限、抽屉和接口。

定向 Vitest 通过 1 例，其余 7 例跳过。确认地区日期合并显示、Delivered 和冻结警示可见，抽屉默认选中 No trip，完成行程不在可选项且没有创建草稿。未新增视口检查，缺省阶段的长提示沿用四语文案并允许换行。

## PM 组合验收补正

Trip.java 返回 DELIVERY_PENDING_SETTLEMENT、SETTLED_FROZEN、CANCELLED、ACTIVE 和服务端英文原因。两页原先直显阶段值，桌面采购还在顶部、对账表和收款区直显阶段或原因。按真实输入提供四语提示，阶段缺省或未知时安全降级，不重复状态。采购账本同一格按 ProcurementHudService.resolveSettlementStatus 的四种状态显示；收款只读仍以既有规则控制。仅定向测试实际冻结阶段、服务原文隐藏、缺省或未知提示和原完成行程保护。复用其余验证，权限和请求不变。

定向 Vitest 3 例通过，跳过 10 例。订单覆盖已送达待结算与草稿排除，采购覆盖已结算锁定、收款只读和服务原文隐藏。四语映射用例覆盖取消、可编辑、缺省、未知及账本状态。完成和取消、已结算分别由行程状态与锁定提示表达，缺阶段且已冻结时显示行程已锁定。未复跑其他测试或重新实拍。

## 展开区第二轮整改

用户截图 codex-clipboard-2fa9084a-f5c8-4020-bacc-afb39239e823.png 中状态与值分隔过远，付款状态、说明、调整行程分占多行。round2/390-orders_counts_1.png 中全零徽标重复占行。以 cde67ddb 为基线，仅改订单页展开区和该页计价徽标。成组排列状态和控件，说明保留可见，展开表单独占整行，减少商品表前空白。隐藏零计数，不过滤业务数据或改变调行程准入。复用 §8 和既有未受影响项。只验证本批交互和显示，车厘子 2kg 一箱 5980 未付款样例，四语 390、767、1280、1600 实拍测量，核对计价非零、调行程打开关闭、冻结保护。仅本地提交，交 PM 组合。

* 本地 Chromium 合成样例「新西兰大粒车厘子 2kg（整箱）」数量 1，未付款，5980。四语 [1280](../reports/evidence/admin-v1-visual-orders/expanded/zh-CN-1280-main.png) 和 [1600](../reports/evidence/admin-v1-visual-orders/expanded/zh-CN-1600-main.png) 状态、支付、调整与说明同行高 44px，商品表上间隔 8px。[390](../reports/evidence/admin-v1-visual-orders/expanded/zh-CN-390-main.png) 简繁两组同行，英日整组换行。[767](../reports/evidence/admin-v1-visual-orders/expanded/ja-JP-767-main.png) 日文说明换行后整行 58.5px，其他语言 44px。四语均无页面横向溢出。
* 390、1280 简中额外验证 [选择目标后取消](../reports/evidence/admin-v1-visual-orders/expanded/zh-CN-1280-move.png)、[核价](../reports/evidence/admin-v1-visual-orders/expanded/zh-CN-390-price.png) 抽屉开关后调整入口仍在、[冻结](../reports/evidence/admin-v1-visual-orders/expanded/zh-CN-390-frozen.png) 禁用改状态且无调整入口。未提交写入。行程和单笔均保留待价 1、待称重 1，赠送 0 和全零订单徽标不占位。共 22 张截图及[测量结果](../reports/evidence/admin-v1-visual-orders/expanded/measurements.json)。
* 定向 tsc 订单入口通过。Orders.test.tsx 的绑定订单确认与 3 个禁止调整场景共 4 例通过，其他用例未重跑。撤回本地新增提交即可回退本轮布局。
