# B2 待价、赠送与称重

用户授权本地独立后端开发。原工作树已清理，从 sunshaoxuan/bobuy 最新 origin/main 42b45b0c 在 52f2 重建 codex-admin-v1-b2-pricing。依据设计 §3、4、6、7 和 #5 #6。PM 独占 CI、合并与生产。生产准入关闭，不调整 C3、D1、V79 写方、商城、钱包或二期。

* 草稿行补充按件或百克方式、明确赠送原因，沿用 PieceAdmission，扩展模式另需服务端可信授权。验证旧请求兼容、越权、空原因、手价、待价。
* V72 与 V74 保存真实来源、包数和费率。V1 total_amount 非空且订单行单价为基本类型，V87 允许未完整总额为空，增加赠送审计。验证 H2 重放、旧零价与已定价整单、新单空价持久化及结清拦截。旧报表不支持未知金额，不开生产。
* 现有确认接口接 D1 实购分配，按包验证 318、407 克与舍入，补价仅调 V79，检查原快照和分配。限定 MerchantDraftSubmissionIntegrationTest 相关方法，复用隔离库，不运行全库。
* 停用保持准入关闭，保留快照、回执、V79 与赠送证据。有空金额后禁止回退到基本类型读取，使用兼容读版本前向修复。上线前 PM 评估 V87 订单头 DDL 锁与旧读兼容。

首批 backend Maven 3.9.9 离线运行 MerchantDraftSubmissionIntegrationTest 的 pendingToRevision、weightedPackages、packageRounding、explicitGift、threeLinesAndLostResponse、readOnlyCapability、missingEvidenceAndProductChanges，7/7 通过，28.15 秒。D1 真实 buy/apply，测试注入 EvidenceProvider 将 allocations 按件送 V79。V79 对无费率行一律按待价处理，不能直接输出 #5 的赠送区分。补充 B2 行程内订单只读汇总，按 V87 礼赠排除、V79 份额计数。仅运行新增 tripPricing 方法，验证混合单、越权、待称重和赠送分列。

## 手机端与计价交接

原 POST /api/merchant/multi-drafts、PUT /{id} 的 content.lines 增量示例，productId 与规格、销售单位必须匹配已授权目录。

```json
{"draftLineId":"9a920d85-a141-42df-83dd-93143eff5ade","fragmentIds":[],"productId":"synthetic","spec":"large","quantity":2,"unit":"box","pricing":"MANUAL","unitPrice":500,"match":"MATCHED","priceMode":"PER_100G"}
```

* priceMode 缺省 PIECE，PER_100G 时 quantity 为包数，MANUAL 的 unitPrice 是百克费率。DEFAULT 取有效报价，缺价需显式选择 PENDING。PENDING 和 GIFT 均传 null 单价。仅 GIFT 传 giftReason，去空白非空，最长 500 字。旧零价不推断赠送。草稿可存建议，实际提交和 capability 均要求 PieceAdmission 以及新型行的 PricingPermission，后者应验证商品模式、报价口径及赠送权限，本批仅测试注入。无行程沿用原拦截。
* V74 保留实际模式、包数、报价和人工费率，V72 关联稳定行。待价与赠送均不套目录价，赠送以 V87 独立留痕为准。待价、未称重的 JSON 行单价与订单总额为 null。明确赠送可为零。补价不改原单，使用 V79 的 MerchantPriceRevisions.revise，按 allocationId、版本、证据版本、原因追加，禁止从旧 totalAmount 推导应收。V79 尚无 GIFT 状态，正式启用前 V79 和 E 须禁止赠送份额再取价或出账，旧金额报表等基本类型读取方须适配可空金额。
* GET /api/merchant/multi-drafts/trips/{tripId}/pricing 读同商家、同原行程、已提交未取消订单。行程与 orders 各有 pendingCount、missingWeightCount、giftCount，按未缺货份额互斥计数。shares 返回 lineId、allocationId、state、amount、issue。按 V79 输出当前估值，赠送独立显示 GIFT。NO_PRICE 优先计待价，MISSING_WEIGHT 计待称重。仅用于录单预览，不作为应收或出账许可。真实 D1 证据提供方未接入前不可开放。
* NEW 经 updateOrderStatus 确认为 CONFIRMED 后，D1 demand 按快照分组。buy 的 PurchaseLine.item 取分组值，pieces 每包一条，grams 为正克重，originalCost 是独立实际成本，可空。apply 按所选 stockUnitId、版本与 Target 分配。缺克重时保留未购买需求，不能把零克入账。实际 D1 准入和手机端实购入口由对应会话管理。
* D4 只读参考 67fdca84 MerchantStock.OrderPort。后续 createDeliveryLine 在外层事务创建有效订单行，登记 V72 与 V74 后返回 D1 Target。protection 核验复核、交付、出账和冻结。refresh 按选中实物重读数量、分配及 V79 未出账份额，不能修改原始快照。继承的 RequestLineBridge.Writer 另核对占用与未购撤回。未实现该端口，不能用整单 submit 代替单件移动。

2027-01-02 05:15 JST，单独运行 MerchantDraftSubmissionIntegrationTest#tripPricing，1/1 通过，32.21 秒。混合单 2 份待价、1 份赠送、3 包待称重，异商家 403。合计 8 例分批通过。318、407 克按 500 日元每百克合计 3625，100.1 克两包各 501。待价禁止直接确认金额，V79 补至 850 后 V74 仍空。未核真实 PostgreSQL、生产、实际用户或实机。

## PM 回派 V87 发布安全核对

依据：H2 未覆盖 PostgreSQL 实际 ALTER 表锁和 Hibernate 的 PostgreSQL 读写，total_amount 首次允许 null。仅使用本机隔离临时 PostgreSQL 与合成旧行，验证冲突有界退出及事务回滚、成功迁移、旧行不变、空值写读、脚本重放、订单实体映射。仅静态核查直接读取总额的旧路径，不改商城，不访问生产，不重跑已有用例。遇失败只修复相关根因，成功仅本机记录。完成后停止并移除本任务临时实例。

隔离 PostgreSQL 18.6（Darwin amd64，临时本机回环实例）使用 V1 订单头、后续实体字段、V72/V74、关联键简化表和两条合成旧单（0、1234.5，product_identities SQL NULL）。另一事务 SELECT 持锁，迁移事务 SET LOCAL lock_timeout='500ms' 后执行原 V87，504ms 返回 55P03，rollback 后非空约束仍在、赠送表不存在、旧行完整。解除锁后 V87 持有 AccessExclusiveLock，提交后旧行完整。默认 lock_timeout 为 0，V87 自身没有超时，正式执行前 PM 需给迁移会话配置有界 lock_timeout 并确认失败中止，不能将此结果视为默认自动超时。

Hibernate validate 使用项目实体、存储映射和 PostgreSQL 驱动。旧零价与正价读回、新单 SQL NULL 与 JSON null、重放后新会话读取通过。全行比较失败，旧单版本均由 0 变 1，product_identities 从 NULL 变 {}，行 JSON 随 flush 展开。基线已有 PostLoad 给空映射赋值。仅改为加载时局部空映射，保留写入回调。只复验旧单与新单同事务 flush 及重放前后全行比较，不重复锁测试或 H2。

复验使用同一实例、原始对照行的新 ID 副本及重新编译的 OrderHeader。临时探针首次缺少复用参数，在建表时因已有 bb_user 退出，未执行实体测试。指定复用后原零价和正价读取正确，Hibernate 同事务读取两旧行并持久化新待价单后，to_jsonb 全字段对比旧行 2/2 不变。再执行 V87，含新单的对照行 3/3 不变。临时 PostgreSQL 已停止并移除。未执行全部迁移、生产 Flyway 或真实流量锁测试。

### 旧总额读取静态核查与启用前阻塞

* MetricsController.metrics 调 BobbuyStore.calculateGmv，listOrders 中有 null 总额即在 mapToDouble 自动拆箱失败。启用前须显式区分已知金额与未完整数，旧合同无法表达时阻断该指标，不将未知计零。
* CustomerOrderAmendmentService.preview 读归属后调用 view，末尾 BigDecimal.valueOf(order.getTotalAmount()) 会对关联账号的空总额拆箱。启用前应在预览前拒绝不兼容版本或返回明确的未完整只读状态。本批未改商城。
* StorefrontService.result 的 CheckoutResult.total 为 double，入口只查 WEB 前缀订单或本次商城新单，未见 multi 前缀进入该分支。保持入口隔离。SupportService.message 用 getString 读取可空文本，无数值拆箱。OrderHeaderRepository.sumTotalAmount 未见调用，聚合会忽略空值且全空回零，不能作完整应收。
* 以上仅为直接总额读取的代码审查，未执行商城或统计用例。准入保持关闭。迁移锁等待需独立限时，旧应用不可在已产生 NULL 后直接回退。

## PM 回派三项直接保护

前述 18.6 实例默认 lock_timeout=0，H2 不接受 SET LOCAL。仅为 V87 在 PostgreSQL 迁移事务内加锁时限，保留 H2 执行和全局配置。旧 GMV 自动拆箱和改单预览 BigDecimal.valueOf 遇空金额均可能失败。仅保护 calculateGmv 和 preview，验证未知金额明确拒绝、旧零价与正常金额，核对 V87 锁冲突和事务结束后恢复、H2 兼容。排除商城前端、其他计价写方、全库及生产。

V87 增加 SET LOCAL lock_timeout = '3s'，取项目发布脚本已有的 3 秒上限。无需前述人工设置。H2 仅在本测试的 Spring SQL 装载器中过滤该 PostgreSQL 专用行，执行全部表结构语句，不改共享配置。原始脚本面向 PostgreSQL，须按 Flyway 事务执行。

临时回环 PostgreSQL 18.6，项目 Flyway 11.14.1，以最小合成订单头、快照主键表和版本 86 基线仅运行 V87。默认 lock_timeout=0，另一事务持 SELECT 锁时 3196ms 返回 55P03，NOT NULL 仍在、无赠送表、无 V87 历史。解锁后 Flyway 成功执行一条迁移，旧金额 125 不变。另在同一 JDBC 连接事务内回读 3s，提交后恢复 0。无生产访问。

GMV 合同仅支持数字，任一可见订单总额未知则整次指标请求返回 HTTP 400 INVALID_STATUS 和四语 error.metrics.gmv_incomplete 提示，不发布部分总额。预览先鉴权再沿用 requireLegacyOrder 拦截新版计价，另拒绝没有版本证据但总额为空的订单。已知零价与正价旧单沿用原结果。

仅运行 GmvAmountTest、CustomerOrderAmendmentServiceTest#previewRejectsUnknownOrVersionedTotalsAfterOwnershipCheck 和 previewKeepsLegacyZeroAndPricedTotals、MerchantDraftSubmissionIntegrationTest#v87H2Schema，4/4 通过，无跳过。PostgreSQL 临时实例已停止并移除。未测试全量、真实请求或生产。准入仍关闭。
