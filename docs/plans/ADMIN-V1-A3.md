# 一期 A3 操作回执和发布提示

独立工作树 e123，origin/main d0a41c7164acc83179dcada295bce814b22d81e7。仅本地开发、测试及 PR，PM 负责合并发布。先应用 K 的 V71，再应用新增回执表 V72。禁止倒序发布。

* 服务端只接现有商家创建草稿，保留无操作号调用。验证并发同键、内容冲突、授权查询、事务回滚、旧调用。
* 前端独立恢复模块和商家创建草稿请求适配。验证离线、响应丢失、同身份恢复、换人、403、原键重试和离开保护。不改录单页面、看板、自送、顾客商城、钱包或二期。
* 商家后台提示保存状态和发布影响时间，现有维护响应可提供预计结束时间。定向检查维护配置和四语提示区域。
* 停用时先停止新客户端发操作号，保留未决请求的原键查询和服务端回执。撤下提示及维护估时配置，不删表、不回写业务数据。未核实的操作禁止换号补交。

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

## 定向检查记录

维护配置测试中 test_write_freeze_replaces_only_the_api_upstream 仍断言旧的 register-account 精确路由，基线 bobuy.conf 已使用覆盖 register 和 register-account 的正则。只修正该保留断言并重跑此用例，不改路由。其余两个维护配置用例已通过。

已有 operationReceipts 验证占号后领域拒绝的回滚，尚未覆盖草稿实际写入后外层事务失败。新增 operationOuterRollback，仅运行该用例，断言草稿、客户和回执一起回滚。

## B 接入契约

* 现有 POST `/api/merchant/order-drafts` 可带 UUID 请求头 `X-Operation-Id`。前端用首次保存前已固定的草稿 UUID，旧请求省略此头仍用原逻辑。操作类型为 `save-draft`。GET `/api/merchant/operations/save-draft/{operationId}` 返回首次提交的 Draft 快照，当前业务状态仍以草稿列表为准。未查到返回 404，不代表写入已失败。相同键内容变化返回 409，禁止自动换号。
* 服务端 `MerchantOperations.execute` 接受稳定的类型化请求、同事务写入函数和结果访问校验。新增操作需独立的稳定类型名、最小结果引用、领域授权和冲突映射。查询使用 `result` 并再次核对目标。当前 AGENT 主体即商家，若引入独立员工，服务端和客户端须同时拆分身份。回执自身记录操作者、操作类型、时间、请求摘要与结果，不保存新客户别名。
* 前端 `saveOperation` 在内存中绑定待核操作和身份。关闭默认 401 写重试，身份恢复后只读查询。403 或冲突停止，超时查不到时由原表单保留输入和操作号，用户可原内容重试。离开保护覆盖请求发起后未确认时的刷新、关闭和普通链接。未修改录单页，首个请求前的编辑感知、切换前主动保存和 SPA 历史返回拦截留给 B 接入。
* 维护发布时既有脚本可接收环境变量 `BOBUY_MAINTENANCE_END`，取预计结束的十位 Unix 秒。商家后台遇到维护 503 后显示本地预计结束时间，未提供或已过期时仅说明检查间隔。每 20 秒只读检查身份接口，恢复后提示核对。无事前广播，未接通生产发布参数，未操作生产。

## 验收证据

* Maven 定向 MerchantWorkflowIntegrationTest 的 operationReceipts 与 draftRetriesSerializeAndNeverCreatePublicOrdersOrAccounts 通过，覆盖并发同键、冲突、隔离、占号回滚和旧客户端。使用 H2 PostgreSQL 模式，未验证真实 PostgreSQL 并发和部署顺序。
* Vitest `src/merchantOperation.test.tsx` 8 项通过，含离线、超时找回、未查到后原键重试、403、409、两种身份刷新、离开警告与恢复提示。改动的五个 TS/TSX 入口定向编译诊断为零。Python 维护配置三个用例通过。
* [提示区域截图](../reports/evidence/admin-v1-a3/)使用本地 Chromium、真实提示组件与商家 CSS、模拟维护响应。四语在 390、767、1280 px 共 12 组无溢出、重叠或裸键。390 和 1280 各四张图。隔离渲染包 SHA-256 为 JS `bd6631d28b0a857792efed2c3d9e3b83c92988abb4758a6a95716641e9dd145e`，CSS `2c295223a82cc4d25aeff5c09c9e6e16070b1fae38e4cf4afaa8e51f49124206`。未做完整页面、真机或线上验收。

首次隔离渲染高度为 640，缺少 UI 规范第 9 节要求的视口高度和计算样式。复用同一隔离包，仅补 390×844 与 1280×800 的截图和样式，767 结果复用。沿用 Ant Design Alert，无新增操作控件。

补充结果通过。operationOuterRollback 在事务内读到草稿及回执各一条，回滚后草稿、客户和回执均为零。四语指定视口共 8 组截图和 [计算样式](../reports/evidence/admin-v1-a3/styles.json) 已补齐，无溢出或重叠。
