# 手机网页历史测试行程关闭与删除
基线 sunshaoxuan/bobuy main 19a783d07010c6d81af0071c3528808261c6a7e6。仅修改手机采购行程、现有行程管理和直接依赖。保留单行导航，不涉及 iOS、自动识别、批量操作、生产数据或合并。CI、审查及发版由本机 PM 跟踪。

|授权修改|最小验证（仅合成数据）|
|---|---|
|手机 /admin/procurement 复用 TripCancellationPanel、权限、合法状态、影响预览、原因和确认，终态不重复关闭，不自动处理订单|预览撤销、确认关闭过期空发布行程再删除、订单保护|
|两列表逐条确认编号日期地区及后果，已取消、已完成、已结算才可软删除，已删除筛选可恢复可见性|服务端定向测试覆盖锁内校验、活跃拒绝、跨商家、权限、待处置保护、刷新持久化和历史关联保留，旧应用兼容|
|默认列表、选择器及自动选择排除已删除，历史详情与后续处置保留，不改订单、客户、付款、审计、结算|最后一项与过期链接，四语 390/767/1280 相关区域操作、实拍和计算样式|

复用现有定向验证，不跑全量。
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

## 定向修正
首批 390px 实拍发现管理页标题的 span 规则把「已删除」选中文字覆盖成灰色，Ant 默认危险按钮红色在白底对比不足。修正这两类控件并增加文字颜色采样，仅补测受影响区域和未完成视口，复用已通过的后台和交互证据。

含一笔待处置合成订单的 390px 英文预览确认了原因和处理方式均必填、无默认取消，但截图显示选择框内层仍为 32px。只调整该内层并补验此场景的高度、长文案和提交内容，空订单及列表不受影响。

1280px 英文已取消行的三个操作纵向堆叠，记录按钮换行至 54px。仅在宽屏增加操作列可用宽度，复用已通过的确认、刷新、权限和窄屏证据，补验 1280px 四语操作行。

## 交付证据
- 后端 Maven 定向运行 MerchantWorkflowIntegrationTest 的 cancellationPreservesCommitmentsAndBlocksOrdinaryWrites、cancelledTripRejectsNewDraftAndRetainsItself、deletionPreservesTerminalHistoryAndBlocksPendingOrders。3 通过，0 失败、错误、跳过。覆盖活跃拒绝、过期关闭、权限隔离、挂起后拒删仍能转移、已送达待结算拦截、已结算订单的行程/客户/金额/状态保留、终态恢复与详情。
- H2 PostgreSQL 模式独立旧表执行 V70，写入标记后再次执行并按旧字段插入。原 COMPLETED 仍隐藏，新增 PUBLISHED 可见。旧应用不识别标记，回退时可能重新显示。上线需先应用 V70。未连接生产、真实 PostgreSQL 或旧应用进程。
- Vitest 运行 MobileTripVisibility.test.tsx 两例及 Trips.test.tsx 的 disables editing frozen deliveries，3 通过，4 个非目标用例被名称过滤。对 Trips、MobileTrip、ClientChat 和新增测试入口执行 tsc --noEmit，退出 0。聊天选择器仅在候选中匹配订单行程，避免从历史订单重新选回隐藏项。独立客户历史及账单继续走客户查询。
- [实拍和计算值](../reports/evidence/mobile-trip-trash/)使用本地 Vite 和 Chromium，Playwright 拦截 API。390×844、767×844 两个入口和 1280×800 行程管理，各覆盖简中、繁中、英文、日文。20 组均通过。操作含 Esc 退出关闭预览、填写原因确认关闭、键盘打开删除确认、取消、确认、刷新与恢复，手机另检查最后一项和失效链接。含订单用例只在明确指定 HOLD 后提交，英文长选项 44px，无横向溢出。手机底栏五按钮同一行。未做真机、全量或前后端联调。CI、审查与上线归本机 PM。

## PR #265 复审 PRRT_kwDOQ44gus7KVGcE
fa543f80 的聊天候选仍来自商家日常列表，已删除与可见行程并存时，前者的订单对话无法选择。仅将 ClientChat 的两个读取切换至现有客户历史接口，保留原先一次读取本人订单、按行程筛选的交互及其他调用方传 tripId 的行为。不改服务端权限或商家筛选。

最小补验使用合成数据。一个前端用例检查两类行程并存时能从可见行程切到历史行程、选中指定订单对话及实际请求路径。一个 MockMvc 用例检查客户可读自己的两类行程和订单、其他客户隔离、商家日常列表仍隐藏删除项。复用原有样式与操作证据，不重跑无关验证。

首轮聊天用例在 jsdom 的 nwsapi 解析 Ant Select 样式选择器时报 SyntaxError。沿用 ClientTripScope.test.tsx 的 Select 替身触发真实页面 onChange，只重跑该聊天用例，保留实际 API 路径和传入 ChatWidget 的订单编号断言。

- Vitest `src/pages/ClientChat.test.tsx` 1/1 通过。模拟网络返回，仅请求 /api/customer/trips 与 /api/customer/orders。可见订单 11 → 历史订单 21 → 指定历史订单 22，验证 ChatWidget 入参，不发送消息。
- H2 + MockMvc `MerchantWorkflowIntegrationTest#customerChatKeepsOwnDeletedTripAlongsideVisibleTrip` 1/1 通过，0 失败、错误或跳过。商家列表仍保留 2000 且排除软删除项，客户 1001 两种行程及对应订单都能读取，客户 1002 两个列表为空，仅商家角色请求客户接口均为 403。
