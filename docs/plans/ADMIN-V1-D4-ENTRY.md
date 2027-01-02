# D4 按人选货入单

本机授权，独立工作树 853d，sunshaoxuan/bobuy origin/main d9b0ee43，codex-admin-v1-d4-entry。依据 §3.3、4.1、6、7。仅后端、直接定向测试与本文档。PM 独占 CI 和发布。无生产准入，不改前端、商城、钱包或二期。

## #296 抽屉契约

沿用 AGENT，前缀 `/api/merchant/stock`。列表和两类件数沿用 GET 根路径及 /counts。按人选择专属和公用件，可混选商品和称重包。只传已勾选件。响应取 data。

1. POST `/entry/preview` 无写入。传 `{"tripId":21,"profileId":"00000000-0000-4000-8000-000000000001","units":[{"stockUnitId":"00000000-0000-4000-8000-000000000002","revision":1}]}`。响应 `{selection,matchedCount,addedCount,createOrder,rows}`。rows 每项 `{unit,productId,spec,saleUnit,grams,target,price}`。target 为原待买行版本或 null（新增），price 为新增行目录单价或 null，称重为百克价。createOrder 表示将创建代录单。展示抵用和新增件数，用户确认前不写入。
2. POST `/entry/confirm` 用原样 preview 的 data 作整个请求体，头 X-Operation-Id 为新 UUID。一次事务，成功 data 为 `{orderIds,units,matchedCount,addedCount}`，units 为最新版本。刷新成员件数、留货、订单。超时 GET `/operations/entry/{key}` 或同号同内容重试。409 整批回滚，保留选择刷新预览。禁止自动重选、自动确认或调用 /receive。禁用时不降级旧流程。

## 范围与停用

* 验证已加入无单代录、已有待买优先和超出新增、部分选择、计件及称重、并发争抢和回执。
* 验证最后一件移出留存原单、取消原因及请购，保护复核与交付冻结。只运行 MerchantStockEntryTest 及直接改变的原订单用例。
* 停用撤下入口与准入，保留原单、V88、实物、请购及操作历史。禁止生成空单或重复采购。

实际测试复用 MerchantStockOrdersTest 已有合成准入、真实 V88/V89 和 B2 夹具，不另建同配置的 MerchantStockEntryTest。仅执行新增 entry 方法、改动的末件撤回与 KEEP_FOR_CUSTOMER、处置和失败回滚。V88 WITHDRAW 末行写 after_qty=0，订单标记 CANCELLED 并停用行引用，原行 JSON、来源和原因保留。V88 已能保存全部取消证据，不新增 V92。RETURN_PUBLIC 恢复误选前的待买缺口。未匹配部分合并为一张独立 B2 代录单，确认前预览 createOrder=true，不自动改任意旧单。

首轮 MerchantStockOrdersTest 选择 entry*、protectLastAndSpecial、pickUndoReleaseAndPricing、cancellation、transferConflictRollsBackRequestAndAllocation，共 11/11 通过。核对发现同品未完成待价或赠送行被过滤后可能被视为无需求，重复新建付费行。让该类未满足行阻断同品超出部分。仅补运行 entrySpecialNeeds 和入口 HTTP 的 entryHttp，验证同品拒绝、可用待买抵扣、预览不写、一次确认与回执。

2027-01-02 08:16 JST，Maven 离线 H2 PostgreSQL 模式补测 3/3，累计 14 个不同用例通过，零失败、错误或跳过。MockMvc 检查预览不建单、一次确认和回执一致。拒绝非成员、过期选择、跨客户专属件和篡改预览。按原订单与行 ID 顺序匹配，兼容性按商品、规格、销售单位、币种及计价模式。每次 1 至 99 件。超出普通待买且遇到同品待价或赠送时返回 STOCK_PRICE_REVIEW。预览失效返回 ENTRY_CHANGED 或 ENTRY_STALE。计价和准入用合成证据，未验证 PostgreSQL 锁、生产或实际抽屉。git diff --cached --check 通过。

## #296 宿主授权快照

同步 b55e7ae6。限商家端只读 GET /api/merchant/stock/trips/{tripId}/access，按 StockAccess 返回登录商家、行程成员含无单、有效订单行和分配版本、可用动作、目标与可移请购量。沿用 TripAdmission 准入，停用返回空集合，越权拒绝。快照不替代写时锁和复核。仅新增并执行 MerchantStockOrdersTest#stockAccess*，覆盖字段和归属、停用、跨商家、可移数量、保护和更正。停用沿用行程开关，无迁移。

#308 的 purchaseAdmission 对行程使用 FOR UPDATE，PostgreSQL 只读事务无法使用。快照与 entry/preview 复用 TripAdmission.allowed 的无锁检查，确认仍走写方准入。预览的准入输入改变，追加 entry* 直接用例，使用 V85 和合成许可；不合入 #308 候选。

首轮 9 例均在合成准入记录处因 H2 ACTIVATED_AT 非空失败。夹具改为和真实激活相同的显式 current_timestamp，仅重跑上述 9 例。

接口按 ApiResponse.data 返回 {tripId, owner, entryProfiles, lines}。owner 为当前 AGENT 的十进制字符串。可下单时 entryProfiles 为已加入本行程的本商家档案 UUID，独立于订单。lines 每项 {tripId, profileId, target, withdrawable, units, destinations}。target 为 {orderId, lineId, orderRevision, revision}，revision 来自 D1。withdrawable 从确认有效行的当前数量扣有效分配、缺货和未抵减的 B4 占用。destinations 为同品同规格单位币种与计价模式且尚有待买的其他成员 {profileId, target}。

units 每项 {entry, actions}，entry 沿用 D4 Entry，保留 stock.allocationId 和 stock.unit.{stockUnitId, revision}。复核未撤、D3 无准入、赠送或待价保护时不提供普通处置。交付、自取或已出账实物仅 CORRECTION。普通件可 KEEP_FOR_CUSTOMER、PUBLIC、RETURN_STORE，公用来源可 RETURN_PUBLIC，有其他目标可 TRANSFER。任何动作均须经写端重新校验。跨商家拒绝，停用或未获准时 entryProfiles 与 lines 均为空。#308 仅对照源代码，未并入候选。未提供生产 D3 准入。

2027-01-02 JST，离线 Maven MerchantStockOrdersTest#stockAccess*+entry* 9/9 通过，零错误、失败、跳过，Surefire 32.95 秒。MockMvc 检查字段、版本、无单客户、额外占用与异商家 403。停用撤权且拒绝旧预览确认。验证同品转交、复核、自取只准更正。使用 H2 PostgreSQL 模式、真实 V85 行及合成许可、D3 准入与价格证据。未验证真实 PG、浏览器或生产。

## 主线 9d9a02f6 适配

PM 提供 #293 job 164808354416 与 #302 job 164808105416 证据。#308 后 MerchantStockOrdersTest 17 项中 2 失败 12 错，add:170 报 error.merchant.trip_scope，protectLastAndSpecial:332 失败。既有准入夹具证据失效。仅合入主线、协调 #311 的赠送免计与末行取消、入单逻辑，独立修复该类的合成库存与行程许可。只运行该类，保留停用、越权、冻结断言和生产默认关闭。

PM 更新范围。#319 e1500cc2 已修复共享夹具，复用其单商家库存许可、旧例原生 CI 与 SyntheticPermit。合入后仅运行 #316 新增 entry*、stockAccess* 及末行改变的 protectLastAndSpecial、pickUndoReleaseAndPricing、cancellation、transferConflictRollsBackRequestAndAllocation。#311 改变合计逻辑，#308 与 #319 改变库存及交付前置，#316 的 V85 激活改用真实服务。其余旧例不重复。

最终按 PM 补充指示收窄。#319 的旧例复用，取消前列 pickUndoReleaseAndPricing、cancellation、transferConflictRollsBackRequestAndAllocation 重跑。只选 entry*、stockAccess* 和 #316 改写的 protectLastAndSpecial。#311 赠送行价格必须为零、禁止增量的检查均保留，非取消重算先跳过零价赠送，再处理称重未定价；末行取消保留原金额和 JSON。

临时本地组合 4d8b9b08 与 #319 e1500cc2，去除重复 permit，改调 flow.activate(trip) 与 flow.stop(trip)。Maven 3.9.9 离线 MerchantStockOrdersTest#stockAccess*+entry*+protectLastAndSpecial 共 12/12 通过，Surefire 26.30 秒。H2 PostgreSQL 模式，真实 V85 生命周期，合成库存商家 1000 和逐行程许可，D1、D3 门禁及价格证据仍用测试替身。未执行真实 PostgreSQL、全量或生产验证。

## #304 正式 D3 接入

同步 b371b088。PM 指出合并树 8abc48e5 中 MerchantPicking.removable 仍调用 Optional 方法，具体 Admission 已无法编译。95cf 的 QA 方法引用不覆盖正式组合。仅改只读判断复用 D3 admitted 和原逐件状态，核查 Evidence 和剩余 Optional 引用。最小验证为 MerchantStockAccessIntegrationTest，标准 BobbuyApplication 真实 Bean 启动，隔离 H2 仅授权商家 1000 和行程 9095，验证已加入无单选入、移回、已复核与送达拒绝及 V85 停用。无 QA 适配，无生产开关改动。

正式合并后 MerchantPicking.admitted 调用具体 Admission.allowed，依据 TripAdmission.effectiveMode，写入仍调用 requireActive。Evidence 为必需依赖并直接调用 current，未发现遗留 Optional 读取。复核 READY、冻结及已送更正限制保持。

离线 Maven 3.9.9 -Dtest=MerchantStockAccessIntegrationTest test，1/1 通过，Surefire 20.90 秒。标准 BobbuyApplication SpringBootTest 上下文，未用 MockBean、临时适配或直接写 V85。真实 applyConfigured、D1、C2、D3、D4、F2 验证两件无单入单，一件移回 RESERVED，另一件复核拒绝移回，补地址送达后仅 CORRECTION 且写入拒绝。停用后授权为空，旧预览确认拒绝，留货版本不变。H2 PostgreSQL 模式合成数据，未启动外部 HTTP 服务，未测真实 PostgreSQL、手机或生产。
