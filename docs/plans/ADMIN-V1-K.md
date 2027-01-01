# 一期 K 商家与作业范围

本机独立工作树 545f，sunshaoxuan/bobuy，origin/main d0a41c7164acc83179dcada295bce814b22d81e7，分支 codex/admin-v1-k。仅新增后端内部范围解析、旧行程适配与定向测试。无新业务入口、UI、活动、钱包、迁移或生产操作。停用时停止调用或回退 K 提交，原入口和数据不变。

## 无行程依赖清单

* V1 订单 trip_id 可空，无订单 merchant_id。V66 的 merchant_profile_id 指向唯一档案，档案 merchant_id 必填。当前行程以 agent_id 校验，held_from_trip_id 是历史来源，不能当当前行程。不同来源商家冲突、引用缺失或仅有账号、日期、businessId 均拒绝。无客户的作业只从已认证 AGENT 取得商家边界，不能据此认领已有对象。
* V66 草稿 trip_id 必填，档案复合外键校验商家。MerchantOrderDrafts 创建、查询内连接、提交和 TripCustomers 成员、选品、录单依赖旧行程。B 开放无车草稿前需调整约束和读写，保留旧录单日期状态规则。
* BobbuyStore.requireOwnedTrip 依赖行程，ensureOrderLinesMutable 遇空直接返回。OrderWriteCoordinator.existing 仅有行程时校验商家。K 写前按 anchor 定位，行程排序锁后锁订单，复核当前与历史引用，调用方在同一事务核版本和具体动作。OrderReassignment 的取消后改派仍走专用路径。
* ProcurementHudService.recordOfflinePayment 先锁行程并校验商家，ensureBillingMutable 拒绝 SETTLED、CANCELLED，普通修改还冻结 COMPLETED。isSettlementRelevantOrder 排除无行程、NEW 和 CANCELLED，流水按行程及 businessId 查询。E 另核客户、币种、份额和结算冻结，不能将范围通过当作收款许可。

## 设计第 7 节映射

1. 两趟买 4 盒沿用一个订单 ID。D 分别关联 3 和 1 的实购来源，E 按独立流水识别两次收款。取消第二趟不删除原需求。
2. 仅采购以登录商家为边界，行程、订单和客户均可空。D 另核实际任务归属、数量和成本，无销售或应收。
3. 跨月计划只沿已有来源追溯。二月新作业独立，一月冻结单可读，二月退款由 E 引用原单另记，保留旧快照。K 不推定计划或创建活动。

## 最小验证

仅运行 MerchantWorkScopeTest。覆盖身份及跨商家隔离、无行程档案与未知归属、旧行程读写与日期、冻结差异、历史来源与锁后变更。上述分配、收款、退款业务留待对应批次。

离线 Maven 缺 firebase-admin 9.12.0，未执行测试。改用联网解析原 POM，仅继续同一测试类。

## 交接

MerchantWorkScope.merchant() 仅定位新作业商家，profile(UUID)、legacyTrip(long)、order(long) 按持久化目标解析。lockForPlacement 适配旧行程录单，lockForEdit 限单笔普通改单，两者要求调用方已有事务。Scope 中 tripId 与 heldFromTripId 分列。E 可读取订单来源，收款须另行核验，禁止用普通改单替代收款校验。未修改旧入口。

2027-01-02 00:11 JST 在 backend 执行 Maven 3.9.9 mvn -B -ntp -Dtest=MerchantWorkScopeTest test，9 通过，0 失败、错误或跳过。H2 PostgreSQL 模式验证档案查询，Mockito 模拟仓库与锁协调器。未实测 PostgreSQL 并发、Spring 事务代理或生产。PM 接手合并发布验收。

## PM 回派，共享测试隔离

[CI 53156836586](https://github.com/sunshaoxuan/bobuy/actions/runs/53156836586/job/164608340191) 于 15:15:34 UTC 在 SeedDisabled 第 31 行查询 bb_user 报 H2 42102，PM 同报 #271 失败、#269 通过。测试 application.properties 第 1、5 行将不同 Spring 上下文指向同名 bobbuy 内存库并启用 create-drop。SeedEnabled 和 SeedDisabled 使用不同 seed 属性，前者在该 job 先运行。日志无法确定被逐出的具体上下文。

只用这两个直接共享库的类，按反向字母顺序并将本次命令的 Spring 测试缓存容量设为 1，强制前一上下文关闭，验证是否删掉后一上下文的表。若复现，仅隔离两类测试数据源后同条件复测。保持全部断言、CI 和生产配置。回退仅撤销这两类的 URL 覆盖。

修改前按上述条件复现。Enabled 通过，Disabled 同一方法第 31 行报 Table "BB_USER" not found (this database is empty)。改为各自专用 H2 名称后仅复测上述两类，保留原 PostgreSQL 模式、数据库生命周期及 create-drop。

修改后在 backend 执行 `mvn -o -B -ntp -Dtest=BobbuyStoreSeedEnabledIntegrationTest,BobbuyStoreSeedDisabledIntegrationTest -Dsurefire.runOrder=reversealphabetical -Dspring.test.context.cache.maxSize=1 test`，2 通过，0 失败、错误或跳过。两次仅数据源名变化。其余 K 单测沿用既有结果，PM 跟踪新 CI。
