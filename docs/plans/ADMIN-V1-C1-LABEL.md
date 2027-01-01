# C1 现场价签第一批

本地授权，sunshaoxuan/bobuy main 94bdaf65。按设计 §3.5、R1、§5 至 §7，仅接商家后端私有照片、单次识别、已有商品比对和商城调价回读。未匹配保留任务交快速上架和补图。保留旧入口，不写采购事实、订单、图库或前端。

最小验证用合成照片和模拟 AI 检查字段、私有归属和未匹配，定向验证货号规格与单位保护、同价与异价、折扣计算、草稿复用、并发去重、重叠与迟到、东京日界及后续报价。新增结构仅用 V76。停用新入口，保留证据及调价历史，已生效价格通过原调价机制更正。禁止真实调价、生产写入和对外发布。交 PR 后由 PM 独占 CI、合并和线上验收。

## 接口交接

默认关闭。设置 bobbuy.field-label.enabled=true 才注册新入口，改回 false 并重启停用。旧照片流程不触发自动调价。V76 仅加私有任务表，依赖 V30 证据表。PM 需协调 V74、V75 顺序。

商家 POST /api/product-photo-intake/labels/{operation}，operation 是客户端稳定 UUID。multipart 的 file 是 PNG 或 JPEG，capture 是 application/json，合成示例如下。

```json
{"supplierId":"label-test","market":"JP","expectedItem":"00777-1","observedAt":"2035-01-04T00:00:00Z"}
```

observedAt 用实际拍摄时间。指定商品时同时传 productId、productVersion，已绑定清单行再传 lineId、lineRevision 和 expectedItem。清单引用仅作来源，不修改清单。无基础价需同时绑定已有商品版本及 expectedUnit。仅自动处理日本、含税日元、全店无条件价、已公开预购商品，包装、规格和销售单位需一致。称重仅接受明确的百克或公斤基准。限制条件、净重与总价不完整或不一致、其他市场及无法表达的价格留待核对。

GET 同路径读取私有任务。返回 data.operation、capture、facts、result。READY 的 current 是当次商城报价快照，含 priceToken、adjustmentId、priceChange 和 validUntil。promotion 是在优惠适用时回读的报价，结束时刻取 priceChange.endsAt。采购只使用 current，跨有效期重新取商城价。重放返回原成功回执。RECOGNIZING 表示识别中，RETRY 可 POST 同路径加 /retry。识别成功后重试沿用 facts。NEEDS_LISTING 将 operation、capture、facts 交后续快速上架，原图通过服务端商家与操作号关联，仅作证据。后续上架完成后同号重试比对。补图须独立无价图。本批无上架、补图或购买写入。

首次运行 FieldLabelIntegrationTest 共 7 项。3 项通过，覆盖固定价、称重、无价和拒绝路径。4 个促销场景返回 PRICE_CONFLICT。批准前修改受版本控制的证据会使后续查单遇到版本变化。将证据写入移至批准后并在回读前刷新，区分批准冲突与回读失败。仅重跑上述 4 个促销场景，补无草稿并发和迟到手改重试。

定向结果共 9 项通过。backend 目录 Maven 3.9.9 离线执行 `mvn -o -Dtest=FieldLabelIntegrationTest test` 复用前述 3 项，修正后执行 `mvn -o -Dtest=FieldLabelIntegrationTest#activeReductionReplayOwnershipAndTokyoExpiry+futureAndSuccessor+listAlreadyShowsOfferButNoDocument+concurrentRetakesAndDraft+concurrentCreation+lateEditAndRetry test`，6 项通过，0 跳过。仅合成 PNG、模拟 AI、H2 PostgreSQL 模式，私有证据写入用替身，读取走原校验。实际 PostgreSQL 锁和迁移、真实图片识别、生产回读未验。PM 负责后续门禁及上线验收。

## PR #281 同步主线

[后端 CI](https://github.com/sunshaoxuan/bobuy/actions/runs/53169989954/job/164649787553) 的 ChatServiceTest 三例在 setUp 第 41 行缺少 BB_CHAT_MESSAGE。合入 origin/main 的 [#280](https://github.com/sunshaoxuan/bobuy/pull/280)（7fc20430），沿用独立 H2 库 mem:chat_service_test，避免共享库被其他 Spring 上下文关闭时删表。[B2 复现与修复记录](ADMIN-V1-B2-SUBMIT.md) 中同条件聊天测试由 3 项失败变为 3 项通过。本次合并无冲突，未重跑已通过测试，交原生 CI 验证，PM 负责跟踪、合并和发布。

[后端 CI 53172950649](https://github.com/sunshaoxuan/bobuy/actions/runs/53172950649) 唯一失败为 CategoryMappingTransactionTest.setup 第 32 行缺少 BB_CATEGORY_TREE_NODE。合入 [#279](https://github.com/sunshaoxuan/bobuy/pull/279)（6422d82c），默认 H2 库名由 ContextTestDatabase 按 Spring 测试上下文生成，避免其他上下文退出时删除共享表。FieldLabelIntegrationTest 沿用默认配置，显式指定库名的 ChatServiceTest 不受影响。合并无冲突，主线已有 V75，C1 仍用 V76。相对主线仅保留原 7 个 C1 文件，未改价签业务逻辑。按 PM 要求不重复本地检查，交原生 CI 验证。
