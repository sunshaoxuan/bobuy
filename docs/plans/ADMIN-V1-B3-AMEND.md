# B3 新计价单商家改单

用户授权本机独立开发，sunshaoxuan/bobuy main b9d34eb0，设计 §3.1、4.1、6、7。基线 CD 53194780207 进行中。只读参考 #300 和 D4 接口，PM 独占门禁、合并和生产，V88 等待 V81 至 V87。

* K 锁和 A3 事务内统一手工及 V80 对话，复用 D1 Admission，缺省关闭。验证商家、客户、版本、停用、重复及并发。
* V88 仅追加差量、来源与版本。V72 保留身份，V74 原快照不可改。未购增减、换品保留来源，验证原订二已购一改总一、分配与冻结保护、重放和刷新。涉及已购实物处置拒绝，交 D4 按件处理。
* 直接依赖证据：D1 snapshots 与 C2 placement 均只读 V74 初始 quantity，改 JSON 后 D1.matches 会过滤该行且 C2 错计份额。仅在两处读投影应用 V88 差量，不改 C/D/E 写逻辑。新增行另有来源，D1 原文回读与 B2 原提交重放须区分。定向执行新增集成测试及直接影响的 D1、C2、B2 和 B3 用例。
* 不动旧单路径、商城、前端或生产数据。停用撤销准入，保留审计和新版读投影，已有改单不降级到未识别差量的应用，前向修复。

## 手机挂接

* GET `/api/merchant/order-amendments/{orderId}` 返回 data 即 expected。rows 含 lineId、规格、销售单位、数量、已分配、缺货、分配版本及价格记录数。待买为 quantity 减 allocated 减 shortage，禁止拿旧 purchasedQuantity 叠加。数量调整为目标总量。
* POST `/api/merchant/order-amendments` 带 X-Operation-Id UUID。例如 `JSON.stringify({expected,reason:"客户改共一盒",edits:[{lineId:23,quantity:1}]})`。未购换品同批传 `[{"lineId":23,"quantity":0},{"productId":"sku","spec":"大盒","quantity":2,"price":980}]`。仅用目录当前可核验的 JPY 按件报价，价格不同重新核对，不手动改价。不允许清空整单。
* 手工成功返回 orderId、revision。断线 GET `/api/merchant/order-amendments/operations/{key}` 或原号原载重试。成功后重读 state、按人、D1 demand 和 C2 prices，金额以逐份计价为准。409 AMENDMENT_CHANGED 重新拉取并人工核对，AMENDMENT_DISABLED 禁写，D4_DISPOSITION_REQUIRED 转已购物品逐件处置，SHORTAGE_PROTECTED 需先核对缺货。撤销准入仍可读取原操作。
* 对话沿用 B3 登记、预览、确认和历史接口，预览新增 amendment，原样回传。服务端重新核验 V77/V79 与差异，过期返回 PREVIEW_CHANGED 和最新预览。V88 的 PREVIEW 事件按 merchant_id、operation_id 连接 V80，原始 V73 片段、V74 下单规格与数量不改。新增行用独立 UUID 和新增事件追溯，不把旧原话归给新品。

## D4 接口边界

只读参考 #292 的 MerchantStock.OrderPort。生产不注册适配器。D4 的 move 在同一事务先锁行程和订单，按件锁实物。已有行从本服务 state.rows 组装 MerchantPurchases.Target(orderId,lineId,revision,purchaseRevision)。createDeliveryLine 缺明确目标时不可猜单，须先创建并确认可用需求。protection 必须联查 D3 复核、交付和 E 出账及冻结，无证据拒绝。refresh 在实物变更事务内重读分配、复核 C2 售价及失效修订，失败回滚。不得由本服务删除 V77、V79 或代写实物状态。

第一轮 Maven 离线 MerchantAmendmentsTest 三例、MerchantPriceRevisionsTest#pendingReplayAndScope、MerchantPurchasesTest#partialMultipleAndShortage、MerchantDraftSubmissionIntegrationTest#threeLinesAndLostResponse、MerchantPreviewConfirmationTest#legacyAmendAndStale 和 MerchantPreviewTest#changesAgainstOriginal 共 8/8 通过。Hibernate 自动建了 V88 同名空表，缺实际 DDL 证据。第二轮仅在隔离 H2 的测试类初始化时移除自动空表，执行真实 V88 并重放。补充 D4 未购移回同事务和冻结测试、报价边界及已分配保护，重跑受影响的 MerchantAmendmentsTest，复用其他五例。

D4 的 OrderPort.removeUnbought 在 bridge.withdraw 已持有锁的 A3 事务内调 `amendments.removeUnbought(operationId, input)`，透传外层 UUID。必须保留外层操作号，当前 #292 适配器创建时需绑定该值。此方法仅减少未购量并登记 WITHDRAW，B4 在同事务创建请购件。#292 已加 purchases.committed，additionalReserved 只计未包含的额外占用，不得重复扣减。无此适配器不注册 Bean，不放行实物移动。确认后重读 state，若数量越过已分配或缺货下限，整笔回滚。

兼容范围为主线已有的按件有效价订单。V87 候选的未知单价、赠送与称重混合订单未验证，金额依据不足返回 PRICE_REVIEW，不代填零。订单头只刷新行单价合计兼容值，不代表应收、已付、结清或 C2 实付。C2 证据由独立提供方维护。#300 通过 MerchantPurchases.Admission 在已锁行程上判定，未注入时禁写。V88 依赖 V74 外键，应用必须在迁移完成后上线。旧写保护不降级。V88 记录操作号、商家、人员、渠道、改前改后版本、数量、已分配和缺货、分配版本和价格记录数、原因和时间。

2027-01-02 05:31 JST，backend Maven 3.9.9 `mvn -o -B -ntp -Dtest=MerchantAmendmentsTest test`，4/4 通过，加复用 5 项共 9 个不同用例。隔离 H2 PostgreSQL 模式实际建表和重复执行 V88，真实 B2 提交、D1 实购分配、V79 修订和确认、V80 人工确认及回读、D1 需求与 C2 份额刷新。准入、C2 EvidenceProvider 和模型为模拟，冻结实物状态为测试夹具。原订 2 改 1 后仍为原行、原分配、原价史、原片段、冻结件不变，待买 0。跨商家客户、停用、旧版本、并发单胜、重复及异载、换品、B2 重放、移回请购和冻结行程均通过。git diff --check 通过。未验证实际 PostgreSQL、其他候选组合、手机或生产。无生产操作。

## #301 规格本地化评审

57df3695 把同一商品 ja-JP「2個」、zh-CN「2件」、en-US「2 pieces」计为三个规格，唯一匹配的对话新增和换入错误返回 SPEC_REQUIRED。仅改 fromPreview 的规格选择，复用商家商品档案的 LocalizedJsonbReaderService，忽略空白，保留候选歧义及锁内目录校验。仅新增并运行 MerchantAmendmentsTest#localizedConversationProducts，验证请求语言、回退、空规格及同名多商品不落单，其他已通过用例复用。

首轮日语加购和缺译换品断言已通过。随后第 211 行准备空规格时用到 seed 保存前的旧版 Product，触发乐观锁异常，负例未执行。仅修正该用例的商品夹具，重新读取当前版本并接收保存返回值，重跑同一方法。

2027-01-02 05:43 JST，Maven 离线 MerchantAmendmentsTest#localizedConversationProducts 1/1 通过。日语加购写入「2個」，缺法语时换品回退「2件」，空白规格 SPEC_REQUIRED、同名不同商品 FRAGMENT_REVIEW 均未改订单。git diff --check 通过。
