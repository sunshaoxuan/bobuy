# F1 当前行程自送核对

基线 sunshaoxuan/bobuy origin/main d0a41c7164acc83179dcada295bce814b22d81e7，独立本地分支 codex/admin-v1-f1。

* 授权范围为商家自送只读模块、专属接口和测试。行程按 MerchantScope 和 agentId 核权。仅查指定行程，取消单排除，留货、缺址、已送保留。最小验证为越权拒绝、缺址可见和历史快照不变。
* 区域仅按订单地址快照与地理档案核对，文本候选待人确认。验证匹配、冲突、缺码。禁止从行程描述或当前客户档案补写。
* 现有 OrderHeader 无实际配送批次或自取字段。提供服务端事实读契约，合送、分送、自取、留货和未知用合成事实验证。无来源时明确未知，不按单号、日期或地址推算，禁止创建配送、迁移、计费。
* 独立四语组件由 A 接入，不改共享入口。仅测改动区域 390、767、1280 四语及加载、拒绝、空行程。停用时撤下组件及专属读接口，无数据回滚。F2、F3、生产由后续责任人处理。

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


离线 Maven 因 firebase-admin 9.12.0 依赖树尚未缓存而止于解析，改为允许补齐依赖，仅执行 SelfDeliveryServiceTest。

## 接入及限制

A 可按当前行程挂载 frontend/src/selfDelivery/SelfDeliveryOverview.tsx 的具名组件 SelfDeliveryOverview，传 tripId 和 locale。本批不注册路由。GET /api/merchant/trips/{tripId}/self-delivery 使用现有 ROLE_AGENT，响应禁止缓存。仅返回当前行程非取消订单。按 V34 与 SelfProfileService 的 Japan 和市区町村名称精确核对三级区域，其他层级、非标准文本待核。原码保留在 address.snapshotAreaCode，只有 MATCHED 才提供 areaCode。候选仅提示，不直接计价。

E 可调用 SelfDeliveryService.overview(tripId)。orders 按 businessId 关联，customerKey 优先使用订单的商家档案，其次账号，不根据姓名地址合户。DeliveryFacts.read 由后续可信交付来源提供，按商家、行程和订单集合读取，使用同一实际到访的持久 UUID。单次合送跨单复用，单次购买分送提供多个 UUID。deliveryIds 为商家、客户与到访组合的不透明标识，概览已去重，跨行程、分账仍需按标识全局去重。PICKUP、HELD 无运费，UNKNOWN 需核对，空列表不能推断免运。合送区域不一致须人工核对。现阶段未接真实到访或自取来源，旧单 DELIVERED 也不能生成标识。无档案与账号的实际配送暂列 UNKNOWN。未做账单或送达写入。

## 实测

* backend 下 Maven 3.9.9 执行 mvn -B -Dtest=SelfDeliveryServiceTest test，4 通过，0 失败。涵盖合送、分送、同标识跨客隔离、自取、留货、取消、无来源、快照与缺址、拒绝越权及已删除行程。使用模拟仓库与合成事实，未跑真实数据库或 HTTP 安全链。
* 组件定向 tsc 严格检查无诊断。Playwright Chromium 独立加载真实组件与合成接口，390×844、767×800、1280×800 四语无横向溢出。英文重试键盘 Enter 成功，403 无旧单，空行程可读，加载中切换行程取消旧请求。实看英文手机与简中桌面，详见[四语实拍与计算值](../reports/evidence/admin-v1-f1/)。复用工作台列表和 Ant Design 按钮，重试 66.28×44，圆角 8。
* 隔离页面加载资源 SHA256 为 JS 1aeaa9ca4989781bf978655bb13e02877306a5e0fca9b33cfb12c549a1c3c803，CSS 9987e9ce4d3340ab3d3ce3ffc0acef587a9ed008f0663a6832cc0f158d808758。临时打包、检查脚本与依赖软链接已移除。未做真机、共享页面联调或生产操作。合并发布及验收交本机 PM。
