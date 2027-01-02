# E2 采购统计与未结明细

基线 502018e9ff0283b5eb9c23b0dd6c655e62f21185，独立分支 codex-admin-v1-e2-summary。按设计 §4.3、§5 #7 #10、§6、§7 只读接入现有分配、小票和 V86 账单。保留商家授权，行程或客户范围在同一读快照返回汇总与来源明细。跨行程无归属的费用、收款不摊派，余额按客户取最新。候选按 #307 Candidates 契约，缺可信资格一律关闭。无写入、迁移、顾客商城、钱包、二期、合并或生产操作。

最小验证为合成 H2 采购与客户账单定向测试，覆盖跨次结转、未结、收款去重、反查、未知、隔离、资格缺失及候选响应。CI 与上线由 PM 负责。停用时关闭专用查询开关，保留所有业务记录和原出账接口。

首轮 3 项中候选和跨次部分查询通过。结转用例按下标 1 取第二张单，实际 Statements.list 按版本倒序，读到第一张的 0。改按 ID 核对。补齐未买、留单、未出账分配和实付反查，涉及摘要公共投影，定向运行 summary 开头用例，含新增小票和冲正。

## 接口与金额解释

两个 GET 共用独立开关 `bobbuy.procurement.summary.enabled=true`，默认不注册。未更改 V86 写接口开关。均使用当前 AGENT 和 MerchantWorkScope，响应为 ApiResponse.success，禁止缓存。服务以只读 REPEATABLE_READ 读取，不调用物流、附件、分成、识别或资格写锁。

* `/api/merchant/statements/{profile}/candidates` 对应 #307 的 Candidates。按档案跨行程，每个当前分配一行，orderId、allocationId、name、purchaseDate（东京日期）、finalYen、eligible。未确认或非整日元返回空金额。可选 reason 省略，使用手机端四语禁选提示。已出账和无资格行保留禁选。通过 #315 的 StatementCandidateEvidence 只读核验当前版本、准入、收据、拣货和交付，缺适配时禁选，写入仍由 StatementEligibility.lock 独立复核。
* `/api/merchant/procurement/summary?tripIds=1,2&profileId=UUID` 至少指定一类范围，同时指定取交集。响应保留 tripIds、profileId、merchantId、asOf。recordings 按状态和币种汇总 lines，known 仅加已知行，pendingLines 为待核行。drafts 单列。quantities 按单位，不明单位只列行。shortage 为明确缺货，pendingRequests 为目前待买的逐件请购，行程仅纳入有来源单的请购。reserved 取当前留货，delivered 缺逐件交付证据为空。
* purchases 按购买批次原行程归属，各实物一次。客户过滤只取当前分配或专属留货，按 V82 已确认份额净额统计。纯行程取 tickets 已对平票头，含 personal 私人部分，不叠加实物净额。storePaid 按币种，缺票或未对平保留待核，不以原成本冒充实付。
* statements 是 V86 日元账单范围。按 bills 的 shares、fees、payments 反查，ledgerId 唯一，occurredAt 供实际到账日期分组，退款和冲正保留 originalLedgerId。应收见每单 due，旧欠 debtAdded、抵扣 creditUsed 只作解释，商品和费用只入账一次。unsettled 为当前有未收的账单 ID，历史已结转单未收归零。客户跨次查询只取一次最新余额，余款和负债分别返回。行程不展示客户全局余额。跨次账单只选部分行程时标 CROSS_TRIP，保留所选商品额，费用、收款与未收汇总为空。ordersWithoutStatement 和 unbilledAllocations 供核对未出账范围，未认领旧流水不并入 V86。

## 定向实测

backend 下 Maven 3.9.9 离线执行 `mvn -o -Dtest='StatementsTest#summary*' test`，H2 PostgreSQL 模式 4/4 通过，无跳过。首次断言修正后按 ID 验得第二次带入旧欠 400，合计商品 1000、费用 100、实收 1100，退回 50 后净收 1050、未收 50、期末负 50。跨次合账单查一趟仅归商品 500，两趟合看实收 1000。小票 400 含私人 20，客户已核实付 380。未核票为空，缺交付资格禁选。验证了无身份、未知档案和行程拒绝，以及响应封装和东京日期。

未测真实 PostgreSQL、线上账号、现场交付、整页联调和大行程性能。现有明细按订单行、实物和账单分别读取，未做批量性能承诺。未新增迁移或写入接口。交 PM 跟踪 CI 和发布。

## PR #309 缺货回派

审阅 5119136443 的失效输入是版本化行订购 2 件，无分配且已确认缺货 2 件，原逻辑因分配数量不足仍标待定。按 §4.4 仅在当前有效快照数量一致且有效分配加确认缺货恰好覆盖订购量时计算，未购且全缺货为已知零，混合行只加已确认分配金额。仅改行金额完整性，验证无决定、部分缺货、全缺货、混合已确认、混合缺价以及原全购行，复用其余结果。停用方式不变。

H2 PostgreSQL 模式定向执行 `mvn -o -Dtest='StatementsTest#summaryConfirmedShortages+summaryMixedShortageRequiresConfirmedPrice+summaryCandidatesAndUnknownEvidence' test`，3/3 通过。订 2 件只确认 1 件缺货仍待核，全部确认缺货为 0 且待定行数为 0。实购 1 件已确认 500 日元并确认另 1 件缺货时为 500，只有暂估价时仍待核。未改候选资格和出账。

## #301 合入后的投影核对

原 566cfdc7 比较 V74 初始数量，订二已购一改一后会把已确认的 500 错标待核。合入 origin/main 11df2df0，复用 D1/C2 的 MerchantAmendments.QUANTITY，最新 after_qty 优先。原行与分配不变。V87 已允许空单价，旧读分支需避免拆箱，明确赠送只按赠送记录识别，候选禁选。仅验证改量后保留已购、全缺货零额、未完成混合行、赠送、空价和既有候选，不改写流程或开关。

H2 PostgreSQL 模式 `StatementsTest#summaryAmendedQuantity+summaryGiftAndUnknownPrice+summaryConfirmedShortages+summaryMixedShortageRequiresConfirmedPrice+summaryCandidatesAndUnknownEvidence` 5/5 通过。V88 用合成改单记录和更新后的订单行验证读投影，未重复执行 B3 写流程。V87 测试装载沿用 B2 的 H2 规则跳过 PostgreSQL 专用 SET LOCAL。原订 2 改 1 保留实购分配和 500 日元，已确认缺货 1 改总量为 1 后已知零额。赠送行即使有确认价也禁选且摘要记零，无价未冒充赠送。无 PostgreSQL、线上或 CI 操作。

## 同步 #305

从 f9e9ecb0 合入 origin/main d9b0ee43ca9d88c41fa1962597d2f4f81ec1311c，无冲突。共享 StatementsTest 自动合并只增加 DeliveryLedger 导入并将 DeliveryFacts mock 改为具体实现，保留 E2 用例、桩和断言。复用 [#305 记录](ADMIN-V1-D4-ORDERS.md) 中独立修复 ad1aa27a5eb30ea278007f39d93c5d0f35969af9 的 5/5 结果，不重复实现或重跑。主线对 MerchantPriceRevisions 的调整仅涉及已释放分配的历史审计，E2 仍按当前有效分配查询，不引入配送写锁或新的资格实现。E2 生产代码未变，沿用前述适用证据，仅核对合并差异和静态检查。PM 跟踪自动门禁。

## 同步 #319 与预备 #315

本地合并 db979b80 带入 origin/main cc5bd6b4。StatementsTest 的两处冲突统一为主线 SqlConfig 及 V87、V88 顺序，保留 #305 的 DeliveryLedger mock、主线赠送案例与 E2 断言。复用 #305 共享上下文、E2 既有金额与 #315 资格判定证据。

#315 25ad4ab3 的 StatementCandidateEvidence 与此前嵌套 CandidateProof 无类型关系，即便适配已注册也会保持关闭。仅改用 #315 的只读接口，保留可选依赖，不调用写锁。直接验证 verified 收到同客、同分配的价格版本和实物版本，delivered 的真、假与未知独立于可结资格，并检查缺适配禁选及合并后的赠送分支。临时使用 #315 原接口声明编译，运行后移除，不提交其文件，不合入候选。等 PM 通知再同步推送。

H2 PostgreSQL 模式定向 `StatementsTest#summaryCandidateEvidence+summaryCandidatesAndUnknownEvidence+summaryGiftAndUnknownPrice` 3/3 通过。临时接口已移除，使用模拟证据验证读端契约，未实接 #315 服务。JaCoCo 历史数据不匹配，未采用覆盖率。预备提交依赖 #315，独立检出需先同步该接口后方可编译。未推送。

## 正式接入 #315

从 19d95ea8 合入 origin/main cfe58d66，合并提交 df0a4684。主线提供 StatementEvidence 实现，复用上述模拟 3/3。仅新增并执行 StatementEvidenceTest#summaryCandidateBeforeAndAfterIssue，复用核票、计价版本及交付夹具，验证真实候选在单份出账前后按分配隔离。停用沿用查询开关，保留出账记录。

H2 PostgreSQL 模式离线定向 1/1 通过，失败、错误、跳过均为 0。真实 MerchantReceipts 上传核票、MerchantPriceRevisions 改价确认、StatementEvidence 核验和 Statements 预览出账。两份商品的价格和实物版本均为 2，按 allocationId 断言出账前均可选，第一份出账后仍在列表且禁选，第二份仍可选。行程许可和核票准入使用桩，拣货和送达记录由夹具写入。JaCoCo 历史数据不匹配，未采用覆盖率。未运行全量或 CI，未开启生产。
