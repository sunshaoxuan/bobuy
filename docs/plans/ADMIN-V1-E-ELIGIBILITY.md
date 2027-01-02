# E1 与 E2 逐份结算资格

本机授权，sunshaoxuan/bobuy 基线 36544d3fac78732c726d0d5446a5baa5e3791fe2，独立分支 codex-admin-v1-e-eligibility。依据定稿 §4、§6、§7。保留 #307。
* 只增加 E 资格适配和 V85 同条件只读查询。锁定路径在账单事务的行程与订单锁内复核实物和不可变 D2 票份额。只读路径不加写锁。定向验证商家客户、准入、分配、重量和复核版本、已入账及票据不一致。
* 复用 V89 DeliveryLedger.completed 和 F1 同一事实，合成验证成功到访、自取、失败、错误身份及相邻异常隔离。已送写保护不能拒绝正确结算。只读参考 #309、#304、#297，不复制写方，不注册 MerchantPicking.Evidence。
* 无迁移、前端、商城、钱包、二期或生产开关。停用撤下本适配，缺证明保持拒绝，历史账单和配送事实保留。仅定向测试，PM 独占 CI 及交付。

## 交接契约

StatementEvidence 实现 StatementEligibility 与 StatementCandidateEvidence。E1 在 V86 StatementSelection 已取得行程与订单锁的事务中调用 lock，复核 V85 后遵循 D2 的票头、实物锁序。V83 读取该分配最新记录并核身份、版本及重量。V89 从 DeliveryLedger.completed 取已交付或自取事件，核对终态表和 F1 访问记录。已送的写保护用于防止撤销，不能据此禁止首次结算。E1 保留按客户、到访标识去重及 V79 bill。未开启准入。

#309 f9e9ecb0 未在基线。候选查询应在同一只读快照使用 StatementCandidateEvidence.verified(merchant,profile,target,stockId)，target.revision 传 V79 当前售价修订，target.evidenceVersion 传 V77 实物版本。E1 锁定路径接收 C2 真实 evidenceVersion，不能等同 V77 版本。delivered(merchant,profile,stock) 只反映交付事实，已出账仍计已送，无商家归属或证据矛盾保留未知。#309 的嵌套 CandidateProof 需在依赖合入时改为注入该公共接口或委托这两个方法，不在 GET 中调用 lock。

#297 cea79028 的 D2 已核来源为 receiptId/lineId/revision。按实物核对净额、来源、币种、票行、折扣及小票差额。成本与售价分别核实。未核实物、失效复核、失败到访均不作为成功证明。#304 ac063e01 的拣货可写状态不作为结算资格。

首轮 StatementEvidenceTest 三例均在合成 V85 直接插入时缺 activated_at，未进入断言。改用现有 TripAdmission.activate/stop 和事务内 insertDraftOrder，遵守新旧入口边界。依 F2 交接将 Proof.revision 取实际 attempt，补失败后第二次成功的版本断言。只复验此类。

第二轮两项通过。pickupScopeAndAdmission 第 198 行对停用后的拒绝类型预期错误。实际在 MerchantWorkScope.lockForEdit 经 TripAdmission.requireWritable 提前抛出 ApiException(error.order.versioned_pricing)，符合 V85。仅校正该断言并复验该方法，其余两项复用。

## 有效证据

backend Maven 3.9.9 离线执行 `mvn -o -B -Dtest=StatementEvidenceTest test` 的两项通过结果和 `mvn -o -B -Dtest=StatementEvidenceTest#pickupScopeAndAdmission test` 的单项通过结果合计 3 项，无遗留失败。静态差异检查通过。

* 同单两份，票面净额每份 400，人工售价 500。首次失败不可结，重送第 2 次成功，Proof.revision 为 2，首次出账 600，同号重试返回原回执，已出账份额不可重选且仍计已送，另一份同到访不再加运费。
* 未送不可结，自取无运费。错客、错商家、过期价格、移除准入与停用均拒绝。单份票面差 1 或复核失效阻断该份，另一份仍可试算。
* H2 PostgreSQL 模式。真实调用 V85 准入服务、V77 锁、D2 上传确认、V79 修订及 bill、V89 DeliveryLedger、F1 概览、E1 费用和 V86 出账。合成 V77 分配、V83 复核和 V89 尝试及终态记录，模拟测试许可、D2 准入与 #297 供给。未执行真实 PostgreSQL、写方全流程、#309 HTTP 或生产验证。未注册拣货证据、未添加迁移或生产许可。

## #315 P2 同行分批分配

失效输入为第一份在采购决策 1 复核，第二份按决策 2 追加，第一份实物、订单、复核均未变且已交付冻结。原先按整行最大决策判断，E2 和锁定试算均会拒绝第一份。改按选中分配来源和复核时实际存在的同行决策核验。只运行 StatementEvidenceTest#incrementalAllocationKeepsEarlierPick，验证两条路径接受第一份、拒绝早于自身分配的复核，允许在后续真实决策复核。复用其余三项既有证据。job 164781722394 的 StatementsTest 缺 DeliveryLedger 由 #305 单独修复，本分支不修改或重跑该项。

Maven 3.9.9 离线执行 `mvn -o -B -Dtest=StatementEvidenceTest#incrementalAllocationKeepsEarlierPick test`，1 项通过，无失败、错误或跳过。第一份仍可试算 600，第二份复核早于分配时两条路径均拒绝。第一份引用决策 2 可入候选，引用不存在的决策 3 被拒绝。

## 同步主线 d9b0ee43

带入 [#305 的共享测试修复及 5/5 证据](ADMIN-V1-D4-ORDERS.md#305-共享测试修复)，不重复修改或运行 StatementsTest。主线价格修订变化仅处理已移除分配的历史证据，本批样例两份分配均在，复用上述测试。只核对合并差异、冲突标记和共享测试文件与主线一致性。

## #315 同步 cc5bd6b4 后的真实供给验证

#311 在查价和出账时读取 V87 赠送表，原 H2 缺表。#297 的真实 C2 由实物版本乘二加核票标志派生版本，原模拟供给固定为 5，无法验证实际转换。加入 V87 并删除供给替身，沿用 V85 合成许可、D2 准入和 V89 合成交付记录。仅运行 StatementEvidenceTest#frozenDeliveryStillBillsExactlyOnce，核实 V77 版本 2 用于候选，核票后版本 5 用于锁定试算及出账，重复出账和同访运费保护仍有效。沿用 #319 准入锁和 #311 赠送限制，不改写方或共享测试。

首次加载 V87 在第 1 条 SET LOCAL lock_timeout 触发 H2 语法错误，未进入业务断言。按 MerchantPriceSupplyTest 的 SqlConfig 只略过该 PostgreSQL 设置，保留建表和约束，复验原单项。

复验 mvn -o -B -Dtest=StatementEvidenceTest#frozenDeliveryStillBillsExactlyOnce test 通过 1/1，23.94 秒。真实 MerchantPriceSupply、MerchantReceiptNet 和 D2 确认生成版本 5，候选接受 2 拒绝 5，锁定试算目标为 5，首次出账 600、重放和同访第二份免重复运费通过。仅验证普通商品链，未另测赠送、V85 停用或实际配送写入。
