# C2 商家逐份售价抽屉

用户授权本机独立工作树 28e1，sunshaoxuan/bobuy，origin/main b55e7ae625bb544ea34850fa780d6c6d3b59b4cc，codex-admin-v1-c2-mobile。设计 §4.1、4.2、5 #5 #6、6、7。只读参考 #310、#311。PM 独占 CI、合并和发布。

* 只从商家订单展开区域进入。按商家、行程准入及订单验证查询、历史、补价、按包覆盖和确认，复用 V79 与 A3。明确赠送拒绝写入。用定向 MockMvc 验证准入、待价、按包修订、确认、重放、历史和保护。
* 四语抽屉逐件展示价格来源、默认差额、确认与失败重试。仅定向类型检查、合成接口浏览器在四语手机和桌面核交互、布局与截图。
* 无新迁移、生产许可、全局导航、商城或二期改动。停用撤销行程准入，关闭入口并保留历史、版本及回执，禁止降级旧结算。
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

浏览器首次启动缺缓存版本 1217，未进入页面。复用现有 Chromium 1255 执行原定视口。

首轮中文手机已覆盖冲突输入保留和按包保存，随后确认因新操作尚无原因被禁用。改进分操作提示、区分收起与关闭、修正有效输入焦点颜色。测试确认前填写原因。仅重新检查受影响的抽屉交互和布局及定向类型，其他视口尚无结果。

历史视图原只显示最终金额，无法区分百克费率和包价覆盖。补显示修订中的人工依据，并将读取等待从保存结果提示改为加载提示。仅补测中文手机加载和历史，重查抽屉类型。其他视口复用已通过的编辑态。

## 接入

商家订单页展开已有订单，GET /api/merchant/share-prices/{order}/enabled 核当前商家、行程与下单快照。准入为真才显示核对售价。以下相对路径基于 /api/merchant/share-prices。

* GET /{order} 返回 currency、rows，按 target 定位已分配份额，未分配只展示。明确赠送隐藏价格及操作目标。GET /{order}/{line}/{allocation} 返回按版本排列的历史。
* POST 基址，X-Operation-Id 传 UUID。原样回传 target，action 取 MANUAL、REFRESH 或 CONFIRM，每次传 reason。仅 MANUAL 带正数 rate，按重时可带 packageTotal=true。先保存或刷新，重读最新版本再确认。超时按 GET /api/merchant/operations/price-revision/{id} 查回执。授权与 V79 独立重验，过期返回 409。
* #310 负责行程及订单原始统计，#311 负责赠送下游保护。本批仅在本 HTTP 边界按 V87 拒绝赠送行改价，不推断旧零价。无新商家报价来源，自动取价沿用 V79。

## 验证

* 2027-01-02 08:29 JST，backend Maven 3.9.9 离线 MerchantPriceSupplyTest#priceDeskHttp 1/1 通过。MockMvc、H2 PostgreSQL 模式、合成准入和重量夹具，覆盖缺准入、跨商家、待价、包价、重放与回执、确认、历史、版本冲突及赠送拒绝。
* 仅对 Orders.tsx 和 PriceDesk.tsx 及其导入做 TypeScript noEmit 检查，通过。Chromium 在实际 Orders 组件和模拟 HTTP 上验证四语 390×844、英文 1280×800，控件至少 44px、无抽屉横溢。中文验证冲突保留输入、按包保存、确认、锁定、加载态与历史。见[截图和计算样式](../reports/evidence/admin-v1-c2-mobile/)。
* 未连接真实生产账号、实机键盘或 PostgreSQL。未启动全栈、开放生产或运行全量测试。已清理临时页面、测试脚本、类型配置、依赖软链接并停用本次 Vite。

## #317 P2 已确认份额补票

537655e2 的失败输入为已确认人工价 1200，迟到核票 980，refresh=true 且 review=false。抽屉统一锁定 CONFIRMED 与 BILLED，重新读取不会保存新证据，导致 billable 持续为假。仅在已确认、证据变化、无待核异常的份额开放原因与 REFRESH，不传人工价或包价。已出账、待核与已刷新保持只读。复用原后端和普通改价验证，定向核类型与抽屉手机四语、桌面新增状态、请求及刷新回读。停用沿用原准入。

定向 TypeScript noEmit 通过。Chromium 模拟接口实拍四语 390×844、英文 1280×800，控件至少 44px，无抽屉横溢。中文验证空原因禁用，仅发一次 REFRESH，rate=null、packageTotal=false，回读保留 1200 与差额负 220 并恢复锁定，已出账和待核无编辑或提交控件。[手机](../reports/evidence/admin-v1-c2-mobile/refresh-zh-CN390.png) · [桌面](../reports/evidence/admin-v1-c2-mobile/refresh-en-US1280.png)。未改后端或生产准入，未进行真实出账。

## 同步 #319 后的 V87、V88 交叉验证

80dd7f12 合入 origin/main cc5bd6b4。唯一冲突为 MerchantPriceSupplyTest 中同一组 V82、V87、V88 脚本的换行。保留主线顺序、V87 定价许可模拟、V88 夹具、全部原用例和本批 MockMvc。主线 V79 现在识别真实赠送，原 HTTP 用例在已确认行上手工追加赠送记录不能代表实际提交。将其赠送查询与拒写断言移入真实 B2 赠送、D2 核票和 V88 同单改量流程，核对无可写目标且无计价修订。只执行 MerchantPriceSupplyTest 的 verifiedGiftStaysFreeWhenOrdinaryQuantityChanges 和 priceDeskHttp。未改量用例和其他既有保护复用 [#311 交叉验证](ADMIN-V1-B2-GIFT.md) 的 6/6 记录。抽屉无变化，复用 P2 证据。不改生产代码或准入。

2027-01-02 09:29:24 JST，backend Maven 3.9.9 离线执行 `mvn -o -B -ntp -Dtest=MerchantPriceSupplyTest#verifiedGiftStaysFreeWhenOrdinaryQuantityChanges+priceDeskHttp test`，2/2 通过，零跳过。V87 草稿提交的赠品核票 600 仍无售价，V88 普通行由 2 减至 1 后 C2 已知金额为 700。HTTP 赠送行不返回操作目标或计价明细，手工构造改价返回 403，历史为空。H2 PostgreSQL 模式和测试准入，未经 PostgreSQL 实库或生产验证。
