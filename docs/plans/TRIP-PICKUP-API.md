# 旧行程按商品登记拿货

本地授权分支 codex-trip-pickup-api，基线 39995583。仅增加商家旧行程 GET、PUT /api/procurement/{tripId}/pickup，按商品与规格分组读取所需、已拿、剩余，提交累计目标，复用订单行数量和审计。只允许本人可写、未冻结活动旧行程。新作业继续 D1，不改商城、库存、金额、核票、结算或前端。仅本地提交交 PM。停用回退接口，保留已记录数量。

最小验证用合成订单覆盖 23 分次拿 8 再 15、先下单先分配、完成可见、规格隔离、过滤不可写行、跨行程商家权限、冻结和 D1 禁写。验证旧版本重放、超量、并发与依赖风险，不跑无关测试。

## 定向验证记录

首次 TripPickupTest 运行 5 项，4 项通过。规格用例得到 28、3、2，预期 23、4、3、2、1。合成订单使用 spec=large、saleUnit=box 或 bag，与 OrderLineIdentity.apply 的 spec 等于 saleUnit 快照复原约束不符，读回时单位和结构化规格丢失。按旧订单存储约定修正合成工厂，使分组与分次样例的 spec 与单位一致，验证同一单位不同结构化规格、不同销售单位及旧 spec。工厂也用于拿货后重读版本，其他三个用例仍使用原输入。仅重跑规格和分次写入两例，复用权限、并发、核票通过结果。

## 接口与风险

GET 返回 tripId、legacy、writable、rows，PUT 接收 key、version、purchased，后者为严格整数累计目标，必须增加且不超过所需。行程状态按现有 MobilePurchases 允许 PUBLISHED 和 IN_PROGRESS。非旧流程返回 legacy=false、writable=false 和空行。行程与全趟订单依序加锁，按下单时间、订单号、原行顺序分配。版本含商家和行程范围、规格身份、订单修订、行号与位置、数量和拣货状态。过期或超量返回 HTTP 400 INVALID_STATUS。成功按原工作流刷新行程并记录 TRIP_PICKUP 财务审计。复用原表。

旧账本 ProcurementHudService.buildLedgerEntry 和 calculateReceivable 在已拿为零时用下单数，非零时按已拿数计算，因此部分登记会影响未确认应收展示。触及 OrderReassignment.bound 认定的付款、账单确认、已核票等绑定订单，或已拣货行，整批拒绝，不跳过前单。writable 是行程级标志，受保护需求仍可见。版本定价由 requireLegacyOrder 保护，D1 库存分配依赖预订单快照和新流程准入，本接口不写实物、不生成重量、不调用 AI、结算或改价。只依赖订单中可恢复的历史规格，不从当前商品猜测缺失规格。

## 结果

Maven 3.9.9 离线 -Dtest=TripPickupTest，修正样例后定向选择 separatesSpecificationsUnitsAndSkusAndExcludesInactiveOrders 与 partialAndCompleteUseOriginalOrderAndReturnLatestVersions，2 项均通过。合计 5 个有效通过项。Spring Boot、H2 PostgreSQL 模式与合成订单实测 23 件先拿 8（6+2），再提交累计 23，余量为零、仍可见，原单价和订单状态保留，两次审计。验证同版并发累计 8/15 只成功一次、旧版与超量拒绝、跨趟隔离、权限、冻结、D1 禁写、已核票和付款保护。MockMvc 验证读取和非整数提交，成功写入经事务服务验证。未连接生产、实际 PostgreSQL 或前端。
