# D4 逐件留货

本机授权工作树 853d，sunshaoxuan/bobuy，origin/main c46e3fad，codex-admin-v1-d4-stock。按 §3.3、R2、R6 和 §7，仅改 D1 实物服务、V84、留货服务、商家 HTTP 与直接测试。排除前端、商城、旧行程与订单主干。PM 独占 CI、合并和发布。

* 无行程实购接 B4，验证少买、超购、公用独立囤货、已有货落实、改归属恢复待买、原时间、重试与越权。
* 按已加入成员批量计数、分页和追溯，验证空户、共用数只算一次和批次来源。
* V77 分配表保持唯一当前关系。V84 归档每次移回的原分配，保留 ID、原决策和时间。验证重复进出、历史、并发争抢、复核/交付/出账阻断及回滚。D2/D3 沿用 stock、allocations、lockStock。
* 仅执行 MerchantStockTest 与受 D1 分配调整直接影响的用例。未接入订单写方、计价结算与复核保护前关闭订单动作。停用时撤下新写入口，保留 V84、V77、请购与回执，禁止在旧路径混写。

## 商家接入

沿用 AGENT 与 X-Operation-Id UUID。前缀 `/api/merchant/stock`。每个新动作使用新操作号，超时原号重试，GET `/operations/{receive|assign|move}/{key}` 回读原版本。业务冲突整次回滚，刷新失效件后重新确认。

* POST `/receive` 接受以下结构，商品、件号和版本换为真实值。purchase 仅允许单品无行程实购，单次最多 500 件。请求时间由 B4 保存，购入时间需包含时区。按数组顺序匹配前 min(件数,请购数) 件。requests 为空时独立囤货。已有空闲货用 existing 数组替代 purchase，传 stockUnitId 和 revision，不重复登记采购。
* POST `/assign` 传 unit、profileId 和 reason。profileId 为空表示公用。原客户失去对应货时，同事务解除 B4 绑定，恢复待买。专属件需显式改归属后才能给其他客户。
* GET `/counts?tripId=...` 仅计已加入成员，reserved 按 profileId 返回含零值的专属件数，shared 为整个商家的公用件数。GET 根路径按 profileId 分页，不传时查公用，tripId 可选，offset 从 0 起，每页最多 100。GET `/{stockUnitId}` 回查原请购、购买批次、单件序号、归属和分配历史。requestedAt 为空显示原请购时间未知，不用 recordedAt 代替。

```json
{"purchase":{"tripId":null,"purchasedAt":"2025-01-01T12:00:00+09:00","lines":[{"item":{"productId":"SKU","spec":"large","unit":"box","currency":"JPY","mode":"PIECE"},"pieces":[{"originalCost":400},{"originalCost":400}]}]},"requests":[{"requestUnitId":"00000000-0000-4000-8000-000000000001","revision":1}]}
```

## 订单和票据边界

* POST `/move` 传 tripId、profileId、target（orderId、lineId、orderRevision、revision）、units（stockUnitId、revision）、action 和 reason。ADD 匹配有效行，target 为空要求订单写方先建立已有实物的交付行。KEEP_FOR_CUSTOMER 留给当前客户，RETURN_PUBLIC 撤销公用件误选。原专属件不能直接移回公用。每次移回归档原分配关联，下一次选入生成新分配。同一件只保留一条 V77 当前关系。
* 订单动作缺少生产 OrderPort 和 D1 Admission，安全关闭。订单写方须在同事务提供 createDeliveryLine 与有效 V74 行，protection 锁定并核验 D3 复核、F 交付、E 出账和冻结，refresh 更新数量与未出账金额。只处理选中件，任何异常回滚。POST `/withdraw` 走 RequestLineBridge，订单写方需提供 V77 分配和确认缺货以外的占用数、校验来源证据、移除未购量并刷新行和金额。回执沿用 `/api/merchant/requests/operations/withdraw/{key}`。
* D2 通过 stockUnitId、purchaseLineId、batchId 关联真实票行，D3 通过 stock、allocations 和 lockStock 核实当前有效分配和版本。历史归档不参与计量。D2 票行读写未在当前基线，D4 不伪造票据。其他模块不得外键依赖可移回的当前分配记录，历史依据使用件号和分配号。

## 定向执行

首轮 MerchantStockTest 4/5，MerchantPurchasesTest 的 partialMultipleAndShortage、frozenAndInvalidBasis、oneUnitTwoLines 3/3。legacyAllocationCanReturnWithoutLosingIdentity 将 D1 分配号复用于 D4 移回，违反 V77 决策唯一约束，未进入预期的金额回滚。保留唯一约束，D4 将重复号转为冲突，移回使用独立操作号并复用该号测试失败恢复。RequestLineBridge 的已占用量 SQL 尚未命中，增补已分配与已确认缺货不可移回待购的用例。只执行上述两例。

2027-01-02 04:01 JST，backend Maven 3.9.9 离线执行 MerchantStockTest#legacyAllocationCanReturnWithoutLosingIdentity+withdrawExcludesAllocatedAndShortage 2/2 通过，零跳过。累计 9 个不同用例分批通过，含独立 H2 PostgreSQL 模式 V84 重放、HTTP 实购及回执、专属与公用计数、归属及原时间、并发抢件、跨商家拒绝、反复进出、保护阻断与事务回滚。git diff --check 通过。未验真实 PostgreSQL V84、实际 D2 票据和 D3/E/F 写方、生产接口或上线。V78 至 V83 由 PM 协调顺序。
