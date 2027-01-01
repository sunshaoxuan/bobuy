# B2 手机计价

授权独立本地工作树，sunshaoxuan/bobuy main d3027a5c，依据设计 §3、4、5 #5 #6、6、7 及 #299。#295 仅读，避开粘贴与对话入口。PM 独占 CI、合并及发布。

* 草稿沿用现有保存、回读与准入，核对 GIFT 原因、PENDING 空价、百克人工价与包数、模式切换确认、原文保留及提交核对。C1 前不推断商品模式或单位。
* 行程与订单按 #299 只读接口呈现待价、待称重与赠送份数。验证切换行程隔离、失败不填零、旧零价和未知金额。仅做相关单测、定向类型检查与合成四语手机及桌面实拍。
* 不改后端、权限、商城、钱包、二期。停用撤销新录入控件，保留兼容读和空金额保护、已存草稿与回执。不得启用生产准入。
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

## 契约与交接

* 沿用 POST /api/merchant/multi-drafts 和 PUT /{id}。priceMode 缺省按 #299 的 PIECE 兼容读取，操作员明确选择 PER_100G 后 quantity 表示包数，MANUAL 的 unitPrice 为百克费率。切换人工计价方式需核对原值，不自动换算。PENDING 与 GIFT 单价为空，仅 GIFT 填写非空 giftReason，最多 500 字。商品单位保持独立。原文、片段和原行 ID 随内容保存。
* 草稿份数按赠送、待价、待称重互斥展示。行程和订单只读 GET /api/merchant/multi-drafts/trips/{tripId}/pricing，按返回的订单 ID 展示 pendingCount、missingWeightCount、giftCount，仅覆盖该接口范围。统计不作为应收。未知单价、小计和总额不填零。仍由 submission-capability 与提交事务验证授权。
* 定向 tsc 入口 Orders.tsx 与 draftPricing.test.ts 通过。Vitest draftPricing.test.ts 和 MultiDraftLines.test.tsx 5/5，通过份数、原因、费率校验、原单位保留与换品核对。
* Playwright Chromium 1255 隔离挂载真实 Orders 页面及合成接口。验证取消切换、确认保留原人工价、改为每百克 500 日元、赠送空白原因禁用、三行保存重开、原文引用、关闭准入、合成准入核对弹窗、行程和订单 2 待价 3 待称重 1 赠送、历史零与未知金额、切换行程 403 清除旧统计。未提交真实订单。[四语 390×844 和英文 1280×800 截图及样式](../reports/evidence/admin-v1-b2-price/) 抽样控件高至少 44px，改动区域无横向溢出。临时服务已停，测试入口和缓存移出工作区，依赖软链接已移除。
* 未实测真实后端、实体手机或生产，未合入 #295。C1 商品主档方式、真实 D1 证据和生产计价准入均不在本批。PM 负责 CI、合并和发布。
