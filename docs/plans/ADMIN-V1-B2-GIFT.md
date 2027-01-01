# B2 赠送下游保护

用户授权本地工作树 52f2，sunshaoxuan/bobuy 最新 origin/main d3027a5c，分支 codex-admin-v1-b2-gift。按定稿 §3、4、5 #5 #6、6、7。只读参考 #297 5c0c06dc 和 #301 f72ef82c，不合入候选。PM 独占 CI、合并及生产。

* 仅 V87 留痕证明赠送，V72、V74 验证归属和有效行。V79 份额显示 GIFT，隔离默认取价、补价、刷新、确认与出账，不将旧零价或待价推为赠送。测试实付和商家价、按包与未分配、无修订写入。
* V86 拒绝选中赠送与对含赠送账单正向补收，保留纠错。验证同单普通份额可计价、单独出账及收款，拒绝不留流水。
* D3 只读判定限定商家、有效行、当前分配和实物，不代替复核或解冻。以实际 V87 草稿及 D1 分配验证，复用已有 B2 混合读数用例。仅定向执行上述测试与待价对照。
* 不改迁移、商城前端、钱包、二期或生产准入，PricingPermission 归 C1。停用保持准入关闭，保留赠送、订单和账单证据，禁止恢复可对赠送计费的旧写方。

## 交接

* C1 继续掌握 PricingPermission。只有同单同行 V87 留痕可决定 GIFT；不依据金额、商品名、草稿建议或历史零价。V79 Item.gift()、evidence.detail.state() 及 B2 行程汇总共用判定。已分配与未分配均无默认或最终售价，不增加 pendingCount 或 estimatedCount，全赠送的 knownAmount 为 0。待价与赠送混合且无其他已知金额时保持 null。V79 不新建赠送版本，既有审计保留。
* D3 在 MerchantPicking.Evidence.current(stock) 的同事务内，用 MerchantGiftEvidence.current(stock.orderId(), stock.lineId(), stock.allocationId(), stock.unit()) 核实际分配。只对当前商家的有效行、当前分配与已分配状态的同版本实物返回 true。仅可满足该份的售价条件，普通份额沿用已确认价格。仍由 D3 守卫实物、复核、冻结与交付，F 使用 requireDeliverable。未注册生产 Evidence。
* 选中赠送时 V86 拒绝整个选择，去掉赠送后可单独出普通份额。不对历史含赠送账单新增正向收款，纠错保留。未更改历史余额、费用或退款逻辑。撤下入口时保留收费保护。
* #297 与 #301 候选未合入。两者均在自有 H2 测试手动加载到 V79 并调用 prices，当前脚本列表缺 V87。整合时 MerchantPriceSupplyTest、MerchantAmendmentsTest 需随其分支加 V87 与对应 H2 设置，参照 MerchantPriceRevisionsTest。本批保留其修改的供给锁、行数量查询和 resolve 内部扩展位置。

首轮 MerchantDraftSubmissionIntegrationTest#weightedGiftIsNotAPriceOrDeliveryApproval+tripPricing、MerchantPriceRevisionsTest#giftNeverAcceptsAutomaticOrManualPricing+pendingReplayAndScope、StatementsTest#onlyNonGiftSharesCanBeChargedOnMixedOrder+historicalGiftLinkBlocksFurtherCollection 合计 6/6 通过。待价对照的旧 JSON 行价为 10，缺少实际零价输入。新增并仅运行 legacyZeroIsNotGift，核对无 V87 证据的零价行。

补测 legacyZeroIsNotGift 1/1 通过。backend Maven 3.9.9 离线 test 按上述方法选择，累计 7 例通过，零跳过。使用隔离 H2 PostgreSQL 模式；未验实际 PostgreSQL 并发、#297/#301 组合、真实交付或生产。

## PM 回派 #311 集成

合并最新 origin/main b55e7ae6，#297、V88 改量及 V84 释放令原独立模拟证据不足。保留真实锁、D2 已核净额和争议、V88 当前数量与释放校验。仅补实际读 V87 的 H2 夹具。验证 MerchantPriceSupplyTest 新增赠送同单 D2 场景和 amendedQuantityKeepsVerifiedNet、MerchantAmendmentsTest.purchasedTwoToOne、MerchantStockOrdersTest.pickUndoReleaseAndPricing 及冲突涉及的 V79、V86 赠送保护，复用未变输入证据。PM 负责 CI 和发布，不开生产。

V88 write 对所有行要求 price>0，导致真实 V87 赠送行阻断同单普通行改量。仅对留痕且价格恰为零的赠送行免计金额，禁止利用改量增加赠送，保留原已购、缺货和计价方式保护。新用例同单两行同时验证 D2 正净额与 V88 减少普通件数，赠送加量拒绝。冲突处保留 V84 释放审计与全赠送零金额。MerchantStockOrdersTest 已加载 V87，无需修改。

本轮 backend Maven 3.9.9 离线 test 仅运行 MerchantPriceSupplyTest#verifiedGiftStaysFreeWhenOrdinaryQuantityChanges+amendedQuantityKeepsVerifiedNet、MerchantAmendmentsTest#purchasedTwoToOne、MerchantStockOrdersTest#pickUndoReleaseAndPricing、MerchantPriceRevisionsTest#giftNeverAcceptsAutomaticOrManualPricing、StatementsTest#onlyNonGiftSharesCanBeChargedOnMixedOrder。6/6 通过，零跳过。合成授权，真实 D2 核净后赠送仍免计，普通行减量保留已核价。H2 PostgreSQL 模式未验证 PostgreSQL 实库并发或生产交付。停用沿用上文保护，保持生产准入关闭。
