# 后台视觉整改与第二轮验收

以 ccb6462c 为基线，覆盖全部 23 个后台页面。共保留 64 张组合版本截图，包含后台角色差异、旧路径、行程作业、正常与异常状态。所有样本均无整页横向溢出、脚本异常或预置的内部标识泄露。

使用 Chromium 加载本地组合版，拦截业务接口，使用合成客户、订单和账号。按各组证据复用四语、窄屏断点、交互与定向单测。仅在涉及的界面补拍。旧版链接检查跳转目标。未以真实客户写入、收款或发送邮件，未覆盖实体手机及真实商户账户。生产试点开关保持原状。

## 页面及证据

|后台页面|手机|桌面|专项记录|
|---|---|---|---|
|概览|[390](../reports/evidence/visual-round2/390-dashboard.png)|[1280](../reports/evidence/visual-round2/1280-dashboard.png)|[1. 概览](ADMIN-V1-VISUAL-HOME.md)|
|行程管理|[390](../reports/evidence/visual-round2/390-trips.png)|[1280](../reports/evidence/visual-round2/1280-trips.png)|[2. 行程管理](ADMIN-V1-VISUAL-HOME.md)|
|订单管理|[390](../reports/evidence/visual-round2/390-orders.png)|[1280](../reports/evidence/visual-round2/1280-orders.png)|[3. 订单管理](ADMIN-V1-VISUAL-ORDERS.md)|
|AI分拣台|[390](../reports/evidence/visual-round2/390-order-desk.png)|[1280](../reports/evidence/visual-round2/1280-order-desk.png)|[4. AI分拣台](ADMIN-V1-VISUAL-CLIENTS.md)|
|采购执行|[390](../reports/evidence/visual-round2/390-procurement.png)|[1280](../reports/evidence/visual-round2/1280-procurement.png)|[5. 采购执行](ADMIN-V1-VISUAL-LABELS.md)|
|文字请购|[390](../reports/evidence/visual-round2/390-live-carts.png)|[1280](../reports/evidence/visual-round2/1280-live-carts.png)|[6. 文字请购](ADMIN-V1-VISUAL-CLIENTS.md)|
|客服消息|[390](../reports/evidence/visual-round2/390-support.png)|[1280](../reports/evidence/visual-round2/1280-support.png)|[7. 客服消息](ADMIN-V1-VISUAL-ADMIN.md)|
|拣货复核|[390](../reports/evidence/visual-round2/390-picking.png)|[1280](../reports/evidence/visual-round2/1280-picking.png)|[8. 拣货复核](ADMIN-V1-VISUAL-PICK.md)|
|商品档案|[390](../reports/evidence/visual-round2/390-products.png)|[1280](../reports/evidence/visual-round2/1280-products.png)|[9. 商品档案](ADMIN-V1-VISUAL-CATALOG.md)|
|商品标记|[390](../reports/evidence/visual-round2/390-product-markers.png)|[1280](../reports/evidence/visual-round2/1280-product-markers.png)|[10. 商品标记](ADMIN-V1-VISUAL-CATALOG.md)|
|分类路径导入|[390](../reports/evidence/visual-round2/390-category-path-import.png)|[1280](../reports/evidence/visual-round2/1280-category-path-import.png)|[11. 分类路径导入](ADMIN-V1-VISUAL-CONTENT.md)|
|分类树|[390](../reports/evidence/visual-round2/390-category-tree.png)|[1280](../reports/evidence/visual-round2/1280-category-tree.png)|[12. 分类树](ADMIN-V1-VISUAL-CONTENT.md)|
|活动邮报|[390](../reports/evidence/visual-round2/390-recommendations.png)|[1280](../reports/evidence/visual-round2/1280-recommendations.png)|[13. 活动邮报](ADMIN-V1-VISUAL-CONTENT.md)|
|供应商|[390](../reports/evidence/visual-round2/390-suppliers.png)|[1280](../reports/evidence/visual-round2/1280-suppliers.png)|[14. 供应商](ADMIN-V1-VISUAL-REFERENCE.md)|
|地区货架|[390](../reports/evidence/visual-round2/390-regional-shelves.png)|[1280](../reports/evidence/visual-round2/1280-regional-shelves.png)|[15. 地区货架](ADMIN-V1-VISUAL-REFERENCE.md)|
|客户管理|[390](../reports/evidence/visual-round2/390-customers.png)|[1280](../reports/evidence/visual-round2/1280-customers.png)|[16. 客户管理](ADMIN-V1-VISUAL-CLIENTS.md)|
|币种|[390](../reports/evidence/visual-round2/390-basic-data_currencies.png)|[1280](../reports/evidence/visual-round2/1280-basic-data_currencies.png)|[17. 币种](ADMIN-V1-VISUAL-REFERENCE.md)|
|地域|[390](../reports/evidence/visual-round2/390-basic-data_geographic-areas.png)|[1280](../reports/evidence/visual-round2/1280-basic-data_geographic-areas.png)|[18. 地域](ADMIN-V1-VISUAL-REFERENCE.md)|
|行程详情|[390](../reports/evidence/visual-round2/390-trips_71.png)|[1280](../reports/evidence/visual-round2/1280-trips_71.png)|[19. 行程详情](ADMIN-V1-VISUAL-HOME.md)|
|财务审核|[390](../reports/evidence/visual-round2/390-audit_71.png)|[1280](../reports/evidence/visual-round2/1280-audit_71.png)|[20. 财务审核](ADMIN-V1-VISUAL-HOME.md)|
|用户管理|[390](../reports/evidence/visual-round2/390-users.png)|[1280](../reports/evidence/visual-round2/1280-users.png)|[21. 用户管理](ADMIN-V1-VISUAL-ADMIN.md)|
|系统设置|[390](../reports/evidence/visual-round2/390-settings.png)|[1280](../reports/evidence/visual-round2/1280-settings.png)|[22. 系统设置](ADMIN-V1-VISUAL-ADMIN.md)|
|买家记忆|[390](../reports/evidence/visual-round2/390-support-memory.png)|[1280](../reports/evidence/visual-round2/1280-support-memory.png)|[23. 买家记忆](ADMIN-V1-VISUAL-ADMIN.md)|

## 重点复验

组合视觉验收通过。首次发现的商品列表首屏过深、搜索清空区域偏小、图集与翻译预览横滑和订单展开控件分散均已回派并补验。订单状态、支付状态、调整行程与金额说明按字段成组。中文桌面为一行，390px 为两行。保留商品货号、金额、订单列表顺序和标准币种等有业务含义的信息。

* [同名客户及数量](../reports/evidence/visual-round2/390-procurement_trip_71_view_people.png)
* [按人拣货](../reports/evidence/visual-round2/390-picking_trip_71.png)
* [配送统计](../reports/evidence/visual-round2/390-trips_71_section_delivery_legacy_1.png)
* [对账](../reports/evidence/visual-round2/390-trips_71_section_ledger.png)
* [管理员商品回收](../reports/evidence/visual-round2/390-products_pmAdmin_1.png)
* [含模拟计价统计](../reports/evidence/visual-round2/390-orders_counts_1.png)
* [1280px 下车厘子订单展开](../reports/evidence/visual-round2/1280-orders_expanded_1.png)，操作区高 44px。
* [1600px 下车厘子订单展开](../reports/evidence/visual-round2/1600-orders_expanded_1.png)，操作区高 44px。
* [390px 下车厘子订单展开](../reports/evidence/visual-round2/390-orders_expanded_1.png)，操作区高 94px。
* [767px 下车厘子订单展开](../reports/evidence/visual-round2/767-orders_expanded_1.png)，操作区高 44px。

## 整改明细

以下各组交付与组合补正共同进入发布候选。详细操作、测试和限制见各组文档。

* [#335](https://github.com/sunshaoxuan/bobuy/pull/335) [一期商家视觉整改，客户与来源](ADMIN-V1-VISUAL-STOCK.md)
* [#336](https://github.com/sunshaoxuan/bobuy/pull/336) [一期录单与采购的客户显示](ADMIN-V1-VISUAL-LABELS.md)
* [#337](https://github.com/sunshaoxuan/bobuy/pull/337) [行程选择和自送核对视觉修正](ADMIN-V1-VISUAL-TRIP.md)
* [#338](https://github.com/sunshaoxuan/bobuy/pull/338) [订单和桌面采购首屏](ADMIN-V1-VISUAL-ORDERS.md)
* [#339](https://github.com/sunshaoxuan/bobuy/pull/339) [拣货客户名称验收修复](ADMIN-V1-VISUAL-PICK.md)
* [#340](https://github.com/sunshaoxuan/bobuy/pull/340) [平台管理与客服视觉验收](ADMIN-V1-VISUAL-ADMIN.md)
* [#341](https://github.com/sunshaoxuan/bobuy/pull/341) [后台首页组视觉复核](ADMIN-V1-VISUAL-HOME.md)
* [#342](https://github.com/sunshaoxuan/bobuy/pull/342) [后台客户与文字录入视觉整改](ADMIN-V1-VISUAL-CLIENTS.md)
* [#343](https://github.com/sunshaoxuan/bobuy/pull/343) [基础档案视觉验收](ADMIN-V1-VISUAL-REFERENCE.md)
* [#344](https://github.com/sunshaoxuan/bobuy/pull/344) [商品档案与标记视觉复验](ADMIN-V1-VISUAL-CATALOG.md)
* [#345](https://github.com/sunshaoxuan/bobuy/pull/345) [后台视觉整改 · 分类与推荐](ADMIN-V1-VISUAL-CONTENT.md)

另见[同名客户跨列表一致性](ADMIN-V1-VISUAL-NAMES.md)。[组合版本计算样式](../reports/evidence/visual-round2/measurements.json)依次记录控件文字、宽、高、最小宽高、圆角、边框色、边框宽、背景、阴影。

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
