# B2 整单提交界面

授权独立本地工作区，sunshaoxuan/bobuy main e9502f6d。依照 #280 与 [提交契约](ADMIN-V1-B2-SUBMIT.md)。PM 独占 CI、合并和发布。

* 只读查询按当前主体、草稿版本、行程冻结及既有 PieceAdmission 判定。仅用 MerchantDraftSubmissionIntegrationTest 新增方法验证合成三行、关闭、失效、越权、冻结和规格。不增加生产准入，不改变写入规则。
* 商家多行编辑器仅对准入的已保存版本展示提交。核对未关联片段、人工价与目录规格。用合成三行验证原因集合、换商品、提交回执和映射，以及关闭时隐藏。
* 独立 API 验证超时原键查询、404 后同内容显式重试、403 停止与 409 保留和恢复。仅定向类型检查、相关测试和四语 390、1280 实拍与计算样式。
* 不改商城、共享导航、订单规则、迁移或生产配置。回退先隐藏提交入口，撤回能力读接口，保留订单、原草稿、映射和回执，未确认结果先按原号核实。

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

只读接口 GET /api/merchant/multi-drafts/{id}/submission-capability?revision=... 返回 draftId、revision、allowed 和 reason。没有新准入实现，原锁内复核保持。Maven 离线定向 MerchantDraftSubmissionIntegrationTest#readOnlyCapability 1/1 通过，H2 PostgreSQL 模式。既有写入链路沿用 #280 记录。客户端将原 persist 的送达逻辑抽出供提交共用，409 读取业务码，因此只跑直接受影响的 multiDraftApi.test.ts（含已有 6 项）。

首版类型检查通过后，复用 B1 目录名称展示预览，限定重读后仅相同 ID 和原文沿用原因，加入 API 测试。只重查修改过的编辑器依赖及该测试文件类型。
Vite 自动发现全站首页缺 Firebase 依赖，限定优化入口为实际测试页面 b2.html，仅启动录单组件，不安装无关依赖。

## 交接

* backend Maven 3.9.9 离线运行 `-Dtest=MerchantDraftSubmissionIntegrationTest#readOnlyCapability test` 通过。合成三行查询前后草稿一致，过期版本、无行程、越权、冻结、包装代规格、待价与准入关闭未放行。
* 定向 tsc 入口 Orders.tsx 及 multiDraftApi.test.ts 通过。Vitest multiDraftApi.test.ts 12/12 通过，包括超时原号查回执、404 后显式原号原内容重试、403 和 409 无重放、三行映射不完整或重复时保留待核。操作号、原因和原文仅在编辑会话内存中保存，断线时须保留当前页面。
* Playwright 复用 Chromium 1255，隔离挂载 MerchantDraftPanel、应用样式与合成接口。准入关闭不展示提交。原包装误入规格可补正，换商品确认后手动价 680 保持。三行中仅未关联的 Hello 要求原因，空原因禁用，409 原因保留，重读 v4 后相同 ID 和文字复用原因，提交显示 v5、订单号、业务号、三项映射、待办。未测试实体设备、真实 PostgreSQL、端到端联调或生产。
* [四语 390×844 与英文 1280×800 实拍和计算样式](../reports/evidence/admin-v1-b2-submit/) 截取弹窗和抽屉，未发现横向溢出，测量按钮与文本框高度至少 44px。临时页面和缓存已移出工作区，测试服务已停，共享依赖链接已移除。
* 未增加生产 PieceAdmission、开关或写入路径，生产仍默认关闭。PM 跟踪 CI、合并与上线。

## PM 回派的单位修正

依据 95cf 工作区 docs/plans/ADMIN-V1-AB-QA.md 第 29 行。仅改多行录单选品及其四语提示。首次关联目录无单位时保留原请购单位，显示来源并请核对；更换商品且新单位未知时必须显式核对单位后才更新。已知异单位复用 B1 新旧预览，不换算数量。只验首次关联 2 盒、换品确认与取消、规格补正、手动价保留和 390px 关键状态。复用已通过的 #284 其余证据。回退仅撤本次增量，保留已存草稿。

首次关联用例和定向类型检查通过。换品用例触发 jsdom 不支持的 Ant Select CSS 选择器，沿用 MerchantCustomers.test.tsx 的局部替身隔离无关计价选择框，仅补跑换品用例。真实控件由小屏浏览器验证。

换品定向用例通过，首次关联小屏保留 2 盒并显示来源。换品确认框实测 32px，Ant ConfirmDialog 仅转发 className。修正样式入口，仅重测确认框、后续预览和保存，并核对更新的测试替身与弹窗类型。

补测通过。MultiDraftLines.test.tsx 两例分批通过，定向 tsc 通过。Chromium 390×844 模拟接口复演[首次关联](../reports/evidence/admin-v1-b2-submit/zh-CN-390-unit-link.png)保留 2 盒和原文引用，[换品确认](../reports/evidence/admin-v1-b2-submit/zh-CN-390-unit-change.png)允许改单位，取消保留原商品。已知单位预览 4 瓶与 4 袋，保存载荷保留数量 4、人工价 680，另一行目录规格补正通过。[计算样式](../reports/evidence/admin-v1-b2-submit/unit-styles.json)确认控件至少 44px，无横向溢出。未重复真实后端复演，未改商品标准单位和后端数据契约。已关闭临时服务并移出测试页面和缓存。
