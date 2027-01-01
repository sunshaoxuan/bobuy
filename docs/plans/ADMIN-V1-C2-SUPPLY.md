# C2 实物证据接入

用户授权本机独立工作树 28e1，sunshaoxuan/bobuy，origin/main 3d0bcb7aaec62fc39836987dd9ac320d5ef578bc，codex-admin-v1-c2-supply。按设计 §3、4、6、7。PM 独占 CI、合并及发布。

* V79 EvidenceProvider 复用 V77 allocations，独立汇总已确认缺货。逐件保留分配、实物版本和包重，验证部分分配、多件同次缺货、全部缺货及跨商家拒绝。
* 只读参考 #291 的 ADMIN-V1-D2-RECEIPTS.md。定义服务端已核净额接口，无实现或未核返回未知，原始成本不入售价。验证迟到票、手价保护、逐份确认、过期拒绝与同单隔离。
* 仅运行 MerchantPriceSupplyTest，使用合成 B2、D1 及真实 V79，票据端为模拟输入。排除 MerchantPurchases 修改、D2 实现、其他分支、前端、二期、生产准入和真实数据。无需 V85。
* 停用先暂停依赖新证据的确认和出账，保留 V77、V79 与回执。已生成修订须保留兼容证据读取，禁止切回旧结算或用原始成本填补实付。

## D3、E 与 D2 交接

* 商家上下文调用 MerchantPriceRevisions.prices(orderId)。按 item.target().allocationId() 定位份额，item.evidence().unit().stockUnitId() 对应 D1 实物和称重包 ID。grams 为实际净重。未分配预览没有 target，缺货另计。knownAmount 含暂估、已出账金额，禁止直接收款。
* 先锁订单再锁目标实物。使用当前 target 调用 revise(op, new Edit(target, null, false, reason)) 保存默认值或传人工单价，重读目标后 confirm(op, target, reason)。D3 取售价确认状态与 needsRefresh，履约复核独立。E 逐份核对 billable() 和其他结算条件，同事务 bill(op, target, statementRef)。不要将整单 amountComplete 设为逐份出账前提。
* target.evidenceVersion 为不透明版本，V77 实物 revision 乘二，已收到不可变核票结果再加一。首次补票使旧目标失效，未核时未知，保留 B 和手价。D3 取库存版本应读 D1 的 Selection，不能直接复用计价证据版本。
* #291 合入后由适配器实现 MerchantPriceSupply.ReceiptNet.verified(stockUnitId)，从授权的 MerchantReceipts.verified 逐字段映射 receiptId、lineId、revision、purchaseLineId、stockUnitId、currency、net。未核返回 Optional.empty()。票据引用保留票、行和核对版本，净额已扣折扣。零净额、来源不符或精度不合法只挂起对应件，receiptIssue 为 RECEIPT_REVIEW，不能按赠送自动确认。未引入新的商家报价来源。

## 定向结果

2027-01-02 04:57:53 JST，backend Maven 3.9.9 离线执行 `mvn -o -B -ntp -Dtest=MerchantPriceSupplyTest test`，4/4 通过，无跳过。合成订单走真实 B2 和 D1 服务。两件分配加一件缺货剩一件待买，原成本 400 未当实付，三件预计 2940。全缺货为零。318 和 407 克逐包手价确认共 3625。手价 1200 补票 980 后差额为负 220，旧版本拒绝。零净额挂起，同单另一份 700 可确认并调用 bill。跨商家查询拒绝。

仅 H2 PostgreSQL 模式，B2 仅按件准入，测试夹具将 V74 模式改为称重。模拟 D2，未验证真实 PostgreSQL 锁、D2、D3、E 账单落库或生产。

## #297 接入已合并的 D2

原分支合并 origin/main 9977455e，新增 MerchantReceipts.verified 到 ReceiptNet 的逐份只读映射，不改 D2 或新增迁移、入口、准入。将原模拟补票用例替换为 V82 实际上传与人工核对，覆盖未核未知、折扣净额、版本失效、人工与已确认及已出账保护、零净额隔离。只执行 MerchantPriceSupplyTest#lateReceiptAndIsolatedReview，其他未变场景复用前述结果。停用时保留已核证据读取，暂停相关确认和出账，禁止将已有实付降级为未知。

2027-01-02 05:57:53 JST，Maven 3.9.9 离线执行 `mvn -o -B -ntp -Dtest=MerchantPriceSupplyTest#lateReceiptAndIsolatedReview test`，1/1 通过。MerchantReceiptNet 现为必需依赖，替代前述可选模拟接口。V82 上传未核时实付为空。核票后 800 减 100 得 700，凭据关联票、行与版本 1。手价 1200 保留，差额负 220。已出账 980 保留原账单，差额负 180。零净额仅挂起对应件，700 份额可确认并标记出账。H2 PostgreSQL 模式，合成票据与测试准入，未跑 OCR、真实 PostgreSQL、E 账单或生产。

## #297 对齐 #301 的 V88 有效数量

原分支合并 origin/main 11df2df0。MerchantPriceRevisions 和 D1 已使用 V88 数量投影，原 H2 夹具未显式加载 V88。仅补计价测试夹具及新增 MerchantPriceSupplyTest#amendedQuantityKeepsVerifiedNet。用 B2 订两件，D1 实购分配一件，D2 核净额并确认售价，V88 改为一件。核对 V74 原量、D1 余额、D2 净额与 C2 确认历史和完整性。无生产代码或新迁移，不处理 #311 的赠送保护。回退仅撤回测试变更，PM 跟踪原生门禁。

2027-01-02 07:29:39 JST，backend Maven 3.9.9 离线仅运行 `mvn -o -B -ntp -Dtest=MerchantPriceSupplyTest#amendedQuantityKeepsVerifiedNet test`，1/1 通过。独立 H2 PostgreSQL 模式，替换 Hibernate 空表并加载 V88。改量前已核 700 加未购暂估 980，共 1680。改量后 V74 原量 2，D1 有效量 1、已分配 1、缺货 0，D2 核票记录未变，C2 只剩同一确认份额 700，金额完整且可出账，版本与修订历史未变。未验证真实 PostgreSQL 或生产。

## #297 修复同库测试图片碰撞

[CI job 164775181704](https://github.com/sunshaoxuan/bobuy/actions/runs/53209580353/job/164775181704) 在 cea79028 同类 5 例中仅 amendedQuantityKeepsVerifiedNet 第 153 行确认报 RECEIPT_DISABLED。此前单例未覆盖同库顺序。lateReceiptAndIsolatedReview 的字节 1、2、3 编码即 AQID，与改量用例相同。两例商家相同、行程不同，先上传的图片按商家和摘要复用，后续确认按原票行程检查，当前行程准入无法覆盖旧票。仅将两例合成图片按行程和票号区分，不调整准入、清库或指定顺序。只在同一进程联跑这两例，复用其他 CI 结果。

2027-01-02 07:42:18 JST，backend Maven 3.9.9 离线执行 `mvn -o -B -ntp -Dtest=MerchantPriceSupplyTest#lateReceiptAndIsolatedReview+amendedQuantityKeepsVerifiedNet test`，2/2 通过，零跳过。Surefire XML 记录先运行补票例，再运行改量例，覆盖原碰撞顺序。未修改生产代码。

## #297 同步 #305

原分支 6403cf2a 合入 origin/main d9b0ee43，无冲突。V89 后 StatementsTest 接口桩替换了 DeliveryLedger，复用 [#305 修复与验证](ADMIN-V1-D4-ORDERS.md) 中 ad1aa27a 的具体类桩及 2027-01-02 07:56 JST Maven StatementsTest 5/5，当前测试文件与主线一致。未重复实现或执行。

直接交集为 MerchantPriceRevisions，保留主线对已释放份额的 V84 审计判断及已出账缺失保护。该分支只在当前分配未消费既有修订时进入，#297 原有用例没有释放份额。保留既有供货、核票、改单和同库验证，未新增业务改动或本地重跑。PM 跟踪自动门禁。
