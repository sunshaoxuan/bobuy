# 一期 C3 旧写保护

原 K 工作树已移除，在空的 545f 路径从 sunshaoxuan/bobuy origin/main 8d8dfbbfa73936913ae65e399e936cdaf71fed9b 重建独立分支 codex-admin-v1-c3-guard。PM 授权本地后端旧写保护，按设计 §3.1、4、6、7 和发布技能执行。无生产操作、前端、迁移、历史改写、B2 提交或 C2/V79 修改。

## 依赖与最小验证

* V72 也用于旧行引用维护，单独存在不能判新。以当前或来源行的 V74 快照、已提交 V73 订单为依据。锁后读取持久化标识，保留停用行，不按 tripId、金额或请求字段猜测。V74 外键要求 V72。验证有车、无车、历史拆分来源及仅有引用的旧单。
* BobbuyStore 的 upsert、quickOrder 合并、updateOrder 整单替换含价格数量及支付状态、delete、TripCustomers.change、顾客自助 amend、OrderReassignment 整移与拆分、MerchantTripCancellation 取消与处置。验证拒写、回读原值与旧单拆改。
* 单笔和批量状态共用 applyOrderStatusTransition，允许 NEW 转 CONFIRMED，阻止旧采购、交付、结清和取消。TripWorkflowService 自动完成、整趟取消及 ProcurementHudService 分账配置、最终分账冻结按整趟检查。验证混合行程及批量事务回滚。
* ProcurementHudService 自动和手动实购分配、拣货、收货与账单确认、线下收款按目标订单检查。验证拒绝及无流水。旧商城 checkout 新建与重放、读取、独立费用和物流不改。未发现其他写订单支付状态的独立支付入口。
* 仅运行新保护集成用例与直接受影响的 V72 兼容用例。Hibernate 测试库默认未启用 Flyway，引用测试补齐真实 V73、V74 及前置表。保留 B2 准入关闭。停用时先停新写，已有新单须保留保护并前向修复，不降级旧金额或清除来源。

## 后续接口

B3、D 在业务事务中用 MerchantWorkScope.lockForEdit 和 OrderLineReferences.requireActive 核归属、行来源和锁，另验版本并接 C2 计算、修订及分配。E 用 MerchantWorkScope.order 定位，锁定并复核客户、币种、份额、版本、冻结及金额完整性后走新结算。上述是授权与定位前提，当前基线无通用新计价改单、分配或出账写接口。本批不提供跳过检查的开关，不注册准入实现。

首轮 LegacyPricingGuardIntegrationTest 四例中三例通过，OrderLineReferencesIntegrationTest 的 replacementAssignsIdsBeforeValidation、editsAndFailureRollBackTogether、cancellationFreezesAndDeactivates、splitRetainsRootsAcrossTwoMoves 四例通过。拆分来源合成数据未显式填 inactive，Hibernate 建表无 V72 默认值，报 H2 23502。仅补此字段并重跑该例。另缺顾客自助改单与 V73 已提交但缺 V74 的联合证据，补一例。生产代码未变。

补测 snapshotProtectsUnassignedAndSplitOriginsWithoutDraftBacklink 和 submittedDraftBlocksCustomerAmendmentEvenWithoutSnapshot 均通过。Maven 3.9.9 离线 test 使用 -Dtest 精确选择上述类和方法，累计 9 项通过。H2 PostgreSQL 模式合成数据验证整单价格数量支付状态、两种合并、行程改量、拆移删除取消、顾客改单、自动和手动分货、拣货、单笔批量确认、批量回滚、线下收款无流水、收货确认、分账配置、自动完成和最终冻结拒绝，及纯 V72 旧单拆改兼容。

唯一判定点 OrderWriteCoordinator.requireLegacyPricing，错误键 error.order.versioned_pricing。前提为 V72 引用仍在，V74 外键保证快照有引用。若 V72 与 V74 都缺失，无法仅凭 V73 识别，后续新路径须在同事务保留行引用与计价证据。四语后端错误资源已补。未测真实 PostgreSQL 并发、生产、V79 或跨模块新写，未单独执行取消后处置和 BILLING 分支。PM 独占 CI、合并与发布验收。
