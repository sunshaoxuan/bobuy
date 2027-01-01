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

## #305 回派 V88 与 V86

已合入 origin/main 11df2df0，含 #301、#298、V85、V87。范围为替换订单减量与出账替身，额外占用排除已经 V88 扣过的请购，显式选择目标订单、版本和报价后才允许通过 V88 新增交付行。验证无匹配选入、同号重试、末行、赠送、待价、实际减量与出账冻结，仅运行改用真实适配的 MerchantStockOrdersTest。沿用 D4 原停用策略，缺少 #303 配送证据禁止写入。

### 最新接入约定

上方初版未接入清单以本节为准。StockOrderAdapters 通过 MerchantAmendments.state、amend、removeUnbought 走统一写方，V88 的 after_qty 已含本次差量，D4 不再改 JSON 或 V74。V75 来源请购按 WITHDRAW 事件、操作号、原行和件序号核对 V88 已扣区间，只将未抵扣的有效来源件计入额外占用。V86 按商家、stock_id 查询 bb_statement_share 并保留 V79 BILLED 保护。

POST /api/merchant/stock/move 原有 target 方式不变。仅在操作员明确选定已确认的新型订单并确认新交付行时，省略 target，传 deliveryLine。两字段必须二选一。示例中的实物来自已有库存，不能重发 /receive。

```json
{"tripId":21,"profileId":"00000000-0000-4000-8000-000000000001","action":"ADD","deliveryLine":{"orderId":31,"orderRevision":2,"price":980},"units":[{"stockUnitId":"00000000-0000-4000-8000-000000000002","revision":1}],"reason":"已确认用现货增加交付行"}
```

价格为本次确认的目录日元单价，实物身份决定商品、规格和销售单位，数量取所选件数。仅支持 V88 可写计件单，最多 99 件。相同订单有匹配待买量时返回 STOCK_SELECT_EXISTING_LINE；目标字段缺失或冲突拒绝。末行清空交整单取消，赠送和待价不得按普通付费行增减。缺 #303 Delivery 时订单准入关闭，独立囤货入口不受影响。

首次合并后 13 项均在合成草稿提交时返回 DRAFT_SUBMISSION_DISABLED。移除旧减量替身时误删相邻测试准入设定。恢复仅限当前合成商家、行程和商品的测试授权，不动生产准入。仅重跑未进入订单流程的 MerchantStockOrdersTest。

2027-01-02 07:30 JST，backend Maven 3.9.9 离线执行 `-Dtest=MerchantStockOrdersTest test`，13/13 通过，零跳过，Surefire 32.93 秒。独立 H2 PostgreSQL 模式执行 V86、V87（跳过 PG 专用 SET LOCAL）、V88 实际建表与 V90。真实 B2、V88 减量及追加、D1 和 C2 当前数量、B4、D3、V86 表查询，V86 用合成账单份额，未执行 E 正式出账。#303 仍未接，测试提供配送、准入及供货证据。未验证真实 PostgreSQL 或生产。git diff --cached --check 通过。

## #305 回派 V89

已合入 origin/main 36544d3f。用 DeliveryLedger.frozen 替代配送替身，沿用 move 与 dispose 的行程、订单和实物锁。验证通过 DeliveryWork.record 实际写入的送达、自取、未送达，成功只能更正，失败须先撤销复核。核对 V88 已扣与未扣来源，补未扣来源阻断例。仅执行 MerchantStockOrdersTest 的 deliveryOutcome、frozenCorrectionOnly 与 unmatchedReservation。沿用既有末行、赠送待价和显式选行证据。生产无 SyntheticPermit，保持关闭。

V89 首轮 5/5 通过。核对 V88 发现额外来源只保护撤回，ADD 会按 D1 pending 用尽尚未从 V88 扣除的来源件。补 D4 选入同事务校验，剩余待买不得小于未扣占用，不再重复扣除已匹配 V88 的件。仅执行新增 reservationBlocksStockAndRollsBack 与明确新增交付行的正向分支。

### 当前状态（取代前文 #303 未接入说明）

MerchantStockOrders 构造注入真实 DeliveryLedger。MerchantStock.move 和 StockDispositions.dispose 先锁订单与实物，再读商家范围的 bb_delivery_final，锁持有至事务提交。送达、自取均禁止移回或取消，允许追加更正依据，保留原交付与分配。FAILED 保留尝试历史，撤销 D3 复核后可按规则处置。未改配送写方或 V89。V88 仍有原适用边界，禁止清空末行，赠送和待价不能套用普通付费行，不能自动选择订单。没有放开生产 SyntheticPermit、D3 准入或 C2 供货证据。

2027-01-02 07:44 JST，Maven 离线第二轮 2/2 通过，合计 7 项，零失败、错误或跳过。真实 DeliveryWork、DeliveryLedger、V88、D3 与独立 H2 PostgreSQL 模式，合成准入、供货和 D3 价格事实。未验证实际 PostgreSQL 或生产。JaCoCo 提示旧 Counts/Count 执行数据不匹配，不引用覆盖率。git diff --cached --check 通过。

## #305 共享测试修复

PM 指定 #305 唯一修复，受影响 #297、#304、#305、#313、#315。[后端 job 164780664398](https://github.com/sunshaoxuan/bobuy/actions/jobs/164780664398) 显示 StatementsTest 5 例均在上下文启动时报错，NoSuchBeanDefinitionException 缺 DeliveryLedger。V89 的 DeliveryLedger 实现 DeliveryFacts，接口级 mock 替换该实现后无法注入 DeliveryWork 和 MerchantStockOrders。只把 StatementsTest 的 mock 改成具体 DeliveryLedger，保留 DeliveryFacts 证据类型、桩行为和全部断言。仅运行 StatementsTest，生产代码和准入无变化。回退只需还原该测试改动。

独立修复提交 ad1aa27a5eb30ea278007f39d93c5d0f35969af9，只涉及 StatementsTest.java。2027-01-02 07:56 JST，backend Maven 3.9.9 离线运行 `mvn -o -B -ntp -Dtest=StatementsTest test`，5/5 通过，零失败、错误或跳过，Surefire 25.12 秒。其他分支等待主线同步。
