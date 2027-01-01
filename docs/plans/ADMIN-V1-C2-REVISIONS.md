# C2 售价修订

用户授权本机独立工作树 28e1，sunshaoxuan/bobuy，origin/main 8d8dfbbfa73936913ae65e399e936cdaf71fed9b，codex-admin-v1-c2-revisions。按设计 §3.1、4.1、4.2、7。只增独立服务、V79 和定向测试。无 HTTP、生产准入、订单或支付公共写入、前端和财务变更。PM 独占 CI、合并及发布。

* V79 只追加售价版本，引用 V72、V74，不复制原行单价。验证迁移重放、审计和金额精度。
* K、A3 和有效行锁保护份额写入。验证越权、同号重放、异载、竞争版本和事务回滚。
* 只读参考 #283。D 提供服务端实物及已核净额，禁止请求携带实付。验证缺价、部分分配、手动补价、两包称重、迟到实付、冻结与出账。E 读取逐份版本和整单完整性。仅运行 MerchantPriceRevisionsTest。
* 回退保持新写入关闭，保留 V79、快照和回执，已有新单继续阻断旧写，前向修复。禁止降级为旧金额。

## 交接

迁移顺序为 V75 请购件、V76 现场价签（#281）、V77 实购（#283）、V78 基础费用（#282）、V79 售价。PM 按实际主线串行发布。V79 的直接外键为 V74，间接依赖 V72，回执使用 V71。未合入其他候选。

* D1/D2 实现 EvidenceProvider.current(merchantId, line)，在同一订单锁约定下按行返回完整 Supply。沿用 #283 的 allocationId、stockUnitId、实称克重和已确认缺货件数。version 在分配、重量或核票变化时递增。verifiedPayment 只允许 D2 已核净额和原票引用，Key 的 shareId 是 allocationId.toString()。无票传 null，禁止填 originalCost。可选 merchantRate 只传适用 C。没有适配器时只预览 V74，不能创建修订。
* prices(orderId) 返回整单预览。未分配按剩余件数列暂估或待价，target 为空。缺货不计价，全缺货时商品应收为零。knownAmount 包括暂估与历史出账，全部待价为 null。pendingCount 仅计无金额件，estimatedCount 单列。amountComplete 要求无待价、无暂估、无待刷新。旧结算始终禁用。
* 取已分配 item.target()，调用 revise(operationId, new Edit(target, null, false, reason)) 留存默认值。手动传正单价，按包总价另设 packageTotal，原因必填。再次读取 target 后 confirm(newId, target, reason)。同号同载返回原 Receipt，异载冲突。history(orderId,lineId,allocationId) 按版本读取审计，V74 提供原始规格、计价单位和下单单价，修订保存当时的 D 证据、C 报价、人工覆盖、默认和最终金额、差额、人员与时间。
* E 逐份检查 billable()，另核履约、票差和结算资格，禁止直接拿 knownAmount 收款。写账单同事务调用 bill(newId,target,statementRef)，每份一个操作号。已确认或已出账只允许刷新对比，保留原价。证据变化须先刷新复核。分配被撤回或换绑时拒绝沿用历史修订，需要后续受控更正。
* C3 在旧订单改量、调价、拆合、收款与分账前按 V74 是否存在拦截，包括尚无 V79 的新单。不得仅凭 amountComplete 放行。旧写方与准入由其他负责人处理。

## 验证结果

2027-01-02 03:13 JST，backend Maven 3.9.9 执行 `mvn -o -B -ntp -Dtest=MerchantPriceRevisionsTest test`，4/4 通过。H2 PostgreSQL 模式，V79 重放，模拟 D 证据，覆盖无快照拒绝、越权、待价、手价补票、重放冲突、并发单胜、逐包精度、确认冻结、出账事务回滚和已出账差额。未测试 PostgreSQL 实际锁、V75 至 V78 组合升级、真实 D/E 或生产。未开放写入口。
