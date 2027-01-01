# D4 真实订单接点

本地授权，独立工作树 853d，sunshaoxuan/bobuy，origin/main 40535be0，codex-admin-v1-d4-orders。按 §3.3、4.1、6、7，仅修改留货订单接点、商家 API、V90 与定向测试。PM 独占 CI 和交付。排除商城、钱包、旧流程与二期。

* V72、74、77、79、83、84 的真实订单进出，验证逐件选入、D3 已拣阻断及撤销、价格刷新和回执。
* 无货移回透传操作号给 #301，验证缺写方拒绝和原子回滚。未合入的 #301、#303、#298 只读参考，窄接口缺失即关闭相应写入。
* 已购取消分退货、公用和改配，验证来源、原票、交付和出账保护、更正留痕及重试。只运行 MerchantStockOrdersTest 与直接受影响的 MerchantStockTest 方法。
* 不提供生产准入。停用撤下接入实现，保留历史、票据、原分配与更正记录，不降级旧写入。

直接依赖证据：C2 load 在已计价分配移回后因 latest 剩余而报 Missing previously priced allocation。只允许按 V84 同订单、行、实物、分配及原决策核实已归档且未出账的记录退出当前投影，保留 V79 审计。用真实 C2 刷新和移回复验，不改定价算法。

## 商家接入

沿用 AGENT、前缀 `/api/merchant/stock` 和写操作头 `X-Operation-Id`。重试保留相同 UUID 和输入，409 后重读状态再确认。来源与去向的 Target 均取最新 D1 demand 的 orderId、lineId、orderRevision 和 revision。unit 取 stockUnitId 和 revision。

* POST /move 和 /withdraw 沿用 [D4 原接口](ADMIN-V1-D4-STOCK.md)。移回恢复原需求缺口，取消客户需求另走 dispositions。选入已有行由 D1 锁定，复核撤销校验调用 D3 requireRemovable。移回只让已归档的未出账份额退出 C2 当前投影。无货移回使用原操作号调用订单调整，B4 创建请购并检查真实订单版本和余量。
* POST /dispositions 每次一件，传 source、unit、allocationId、action、reason。RETURN_STORE 记录实物已退店并冻结该件，不生成退款。PUBLIC 转公用。TRANSFER 另传另一客户的 destination，目标失败整笔回滚。原专属请购解除后取消，禁止把客户已取消的件重新计为待买。已交付或已出账使用 CORRECTION，只追加更正依据，不解冻、改价、退款或改写交易。GET /operations/disposition/{key} 取回执。
* GET /{stockUnitId}/origin 返回 trace、ticket 和 events。ticket 使用 D2 verified 的原票号、票行、版本及净额，未匹配为空。原始请购时间、来源及历次分配按件追溯。

## 未合入接点

仅参考 #301 f72ef82c、#303 e8017d6c、#298 c02d57af。当前基线不注册下列生产实现。

* MerchantStockOrders.Amendments 对接 #301 MerchantAmendments.removeUnbought，传外层操作号。additionalReserved 只计 V77 之外的占用。无匹配行须由订单方 createDeliveryLine 建立已确认的新型交付行并返回目标，不能猜单。接入前核对 V88 与 V74 数量投影和末行清空限制。
* Delivery.frozen 在实物锁内调 #303 DeliveryLedger.frozen。Statements.billed 在锁内查 #298 冻结引用。V79 的 BILLED 另行阻断。D1 与 D3 准入、C2 EvidenceProvider 仍由各自写方提供。未开放生产订单动作。

首轮 Maven 离线 MerchantStockOrdersTest 7/7 与 MerchantStockTest#withdrawExcludesAllocatedAndShortage 1/1 通过。检查 C2 load 发现 EvidenceProvider 缺失会回退空清单，移回不能从空清单推断当前供货完整。补生产适配器缺失保护，并核对当前行 C2 份额与 D1 实配数。仅复验变动的进出价格分支，补目标失败整笔回滚和 V79 真出账冻结例。

2027-01-02 06:30 JST 第二轮 pickUndoReleaseAndPricing、transferConflictRollsBackRequestAndAllocation、billedRevisionBlocksRelease 3/3 通过，累计十个不同用例通过。git diff --cached --check 通过。H2 PostgreSQL 模式下真实 B2 订单、D1、D3、B4、C2 与 V90。测试替身提供未合入的订单减量、配送和账单查询、准入及 C2 供货映射，不能证明 V88 差量投影、真实跨服务冻结、末行取消或真实 PostgreSQL。原票查询验证未匹配为空，未实测已匹配票据。未发布。
