# 顾客商品卡片参考售价

范围仅含共享商品卡片售价文案、四语和布局。金额存在时，在售价左侧显示对应短标签。来源参考价继续用原有来源状态。售价取值、金额、货币、单位、折扣、详情与结算沿用原逻辑。定向验证覆盖卡片、金额格式及商城目录与推荐入口的浏览器尺寸。

功能与美观同时验收，须符合 docs/ui-ux-guidelines.md §8。核对既有组件与样式、交互焦点与触区、四语文案、390px 与 1280px 的截图、767px 移动断点与最窄支持宽度，以及 GitHub 原生门禁。

隔离 Chromium 使用合成报价和商品数据，覆盖首页跳转、公开商品目录和推荐首页，四语各测 360、390、1280px，共 36 组。标签 12px，在原货币和金额左边，无截断、重叠或水平溢出。零售价有标签，未报价和已有来源状态的卡片无新增标签。键盘打开目录详情后，详情不出现新标签。Console 只有既有 React Router 升级提示。请求记录未见非预期失败，验证未接触生产。App 范围为复用网页的路由，独立原生壳留给 PM 本机验收。定向 Vitest 5 个文件，55 项通过。

截图 [360px 日文目录](../reports/evidence/customer-card-reference-price/catalog-ja-JP-360.png)、[390px 英文目录](../reports/evidence/customer-card-reference-price/catalog-en-US-390.png)、[1280px 日文推荐首页](../reports/evidence/customer-card-reference-price/recommendations-ja-JP-1280.png)。

## 顾客报价与账单金额语义追加（2026-12-05）

授权范围仅扩展到现有顾客页面：商品详情、数量底部面板、普通/共享购物车、顾客订单和客服订单卡将官网报价及订单快照明确标为参考售价/参考小计/参考总价。保留 #242 卡片报价优先级，不改变价格取值、结账、调价单、#243 或执行日期。简中精确使用「参考售价」「常规售价」，相同常规价不重复展示，四语增加参考小计与参考总价。

`OrderHeader.totalAmount` 记录下单金额，并随获授权的订单修改更新。顾客订单页面在支付、采购、交付及账单确认后仍标为参考总价。账单页继续使用 ledger GET 的 `amountDueThisTrip ?? totalReceivable` 作为应付金额。合成样本中，订单参考总价为 ¥24，已确认账单应付 ¥18，两处分别显示各自的金额。

本批的检查范围包含 `SellingPrice`、`StorefrontCommerce`、`ClientOrders`、`ClientBilling`、`SupportThread`、前端 TypeScript 与 i18n。未接入运行路由的 `ClientHomeV2` 保持在本批范围之外。依据 `docs/ui-ux-guidelines.md` §8 检查四语长文案及 390px、1280px 布局。
