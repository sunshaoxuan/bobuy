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
