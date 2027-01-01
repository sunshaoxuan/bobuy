# D1 实购与分配

授权本机 853d 独立开发，sunshaoxuan/bobuy，origin/main 7fc20430，codex-admin-v1-d1-purchase。设计 §3.1 至 3.3、4.4、5 至 7，#8、9。只新增 V77、后端内部服务和定向测试。V75/76 待其他负责人合入。只读参考 #279、#278。PM 独占 CI、合并与生产。

* K、A3、V72 和 V74 约束有效需求与按品分户查询。验证未确认、同品异行、版本、冻结与商家隔离。
* 批次逐件建档，验证原成本、无行程、独立称重包件、超购余量及重试。
* 指定实物分配和确认缺货，验证分次部分购入、剩余待办、单位商品不符、并发守恒与事务回滚。仅运行 MerchantPurchasesTest，含 V77 重放。
* 不改前端、订单主干、商城、计价、旧行程。无生产准入实现和 HTTP 入口。停用时移除接入方，保留表、历史与回执，已转换行程只读，禁止旧流程混写。

## 同事务接点

* MerchantPurchases.buy 接受实际购买时间、可空行程、多条 PurchaseLine 和逐件 Piece。手输和拍照复用同一操作号。原始成本空值表示未知，重量按克传入。batchResult 返回原始件号和初始版本，最新值查 stock。称重件 packageId 等于 stockUnitId。
* demand(trip) 仅聚合本行程已提交草稿对应的 CONFIRMED 有效行。按商品、规格、销售单位、币种和模式分组，保留每户每行及其关联原文。Target 带订单版本和独立 D1 行版本。未处理量由 Balance.pending() 计算。
* apply 每次指定一条 Target，显式选件，可同时确认缺货并给出原因。库存和缺货共享该行剩余量。调用方按预览结果只传实际要分的件，超购余量保持 AVAILABLE。decisionResult 以原操作号返回原回执，allocations 从件号映射到分配号。多次分配取最新版本。登记和分配可独立提交；需原子组合时由接入服务开启外层事务，先按序锁行程、订单和请购，再锁商品和实物。
* D2 按 purchaseLineId 和件号匹配，禁止重复购入。D3 按分配号、包件号、实物版本复核。D4 在 B4 Inventory.apply 内调用 lockStock，复用同一实物表。该方法要求已有事务，按 UUID 排序锁件并校验商家和版本，调用方还须校验可用状态与保留归属。保管、移回和解除分配的历史扩展留给 D4。
* C2/E 每个 allocationId 对应一份，原始成本不等于已核实的分配净额。D2 核实前不向 C2 传 A。D1 不更新订单 JSON、售价、应收或结算。实际启用前仍需 C3/D/E 保护和订单写方接入。

## 定向验证

02:28:59 JST，backend Maven 3.9.9 离线运行 MerchantPurchasesTest，4/4 通过，零跳过。H2 PostgreSQL 模式每例重放 V77。现有单件查询要求调用者已知件号，D2、D3、C2/E 仅持批次或订单行时无法枚举实物。补批次与订单行反查，仅追加并运行 lookupByBatchAndLine，复用前四例。

02:30:08 JST，新增 lookupByBatchAndLine 单独执行 1/1 通过。batchUnits(batchId) 可回查整批，allocations(orderId,lineId) 返回对应份额，两者与 stock 共用映射。B2 当前只提交计件订单，称重用例在确认前模拟 V74 PER_100G 快照，验证 318 克及 407 克的逐包分配和越权隔离。未验真实 PostgreSQL 锁、现场称重成单、下游联调或生产。单批上限暂取 500 件，与 B4 对齐。实购要求当前商品有匹配规格和销售单位。

## PR #283 时间绑定回派

P1 指出 pgJDBC 无法推断 Instant 类型，既有 H2 用例不能证明兼容。D1 仅批次 purchased_at 直接绑定时间，决策时间由数据库生成。保留 Instant 接口，只修改 JDBC 写入为 UTC OffsetDateTime。仅运行新增跨时区购入回读用例，并尝试临时独立 PostgreSQL 18.6 与项目 pgJDBC 42.7.11 验证该路径。其余检查沿用原证据。

2027-01-02 02:43 JST，Maven 离线定向 MerchantPurchasesTest#purchaseTimeAcrossZones 1/1 通过，H2 检查 UTC 偏移及跨日微秒回读。JaCoCo 提示旧执行数据与部分重编译类不匹配，不引用覆盖率。

独立临时 PostgreSQL 18.6、项目 pgJDBC 42.7.11 实测通过。执行 V71、V77，行程和快照只建外键目标，模拟商品、权限与准入，在同一 JDBC 事务内调用实际 MerchantPurchases.buy 和 stock。Asia/Tokyo 写入 2027-01-02T00:15:30.123456+09:00，America/Los_Angeles 读取 2027-01-01 07:15:30.123456-08，服务回读 2027-01-01T15:15:30.123456Z。已回滚、停库并清理临时目录。未验证完整迁移链、并发锁或生产环境。

## PR #283 同步共享测试库修复

PM 报告 [CI 53175138344](https://github.com/sunshaoxuan/bobuy/actions/runs/53175138344) 后端唯一失败为 CategoryMappingTransactionTest.setup:32 缺 BB_CATEGORY_TREE_NODE。合入 origin/main 6422d82c，无冲突。#279 已复现共享 H2 默认库在上下文淘汰时丢表，并验证按上下文隔离后通过，见 [B4 定向记录](ADMIN-V1-B4-REQUESTS.md)。该分类测试使用默认数据源，D1 显式指定 mem:d1_purchase，未受默认库名调整影响。

合并带入 #277 和 #279，V75 已在 main，V76 仍待合入。相对 main 仅 D1 四个文件，采购服务、V77 与定向测试沿用 45a75282，未改前端或订单逻辑。复用已有通过结果，不重复运行。PM 跟踪原 PR 新 CI 与合并。
