# B2 订单行引用

授权本机独立工作树 22f4，sunshaoxuan/bobuy，origin/main f0eb4746ab546b4e2d65c061d52e3b1a345a4ef9，分支 codex-admin-v1-b2-ref。只交付后端引用及商家订单写入、拆行接点。排除草稿实现、商城、前端、搜索和 A3。PM 在 A3 后合并并独占 CI、发布和验收。

## 范围与最小验证

* V71 留给 A3。V72 仅建 bb_order_line_ref，复合主键、订单外键、来源、停用标志，不复制金额数量。用独立 H2 PostgreSQL 模式验证脚本重放、约束和旧单不回填。
* B2 在提交事务内保存并刷新订单后显式传入行 ID 到草稿行的映射。依赖 K 校验身份、归属、冻结和行程先于订单的锁序。验证无身份、跨商家、缺失或重复行 ID、重试和事务回滚。
* 商家写入只同步已启用订单，验证改量、移除、拆行及原始来源。D 在分配事务中校验完整有效集合并取得复合键，验证旧单、失配与停用拒绝。只运行 OrderLineReferencesIntegrationTest。
* 停用时先停止新提交和分配，保留表及来源，旧应用写入期间不得依赖引用。恢复前按单核验 JSON 与引用，歧义隔离。无默认迁移或批量回填。

首次测试在发现启动类时失败，service 包无法自动找到 api.BobbuyApplication。指定启动类，补取消冻结与缺行拒绝，仅重跑尚无业务结果的同一类。

## 接入契约

* OrderLineReferences 为内部 Spring 服务，两个公开方法均要求已有写事务和已认证商家。B2 先锁并验证本商家草稿、版本和提交回执，按 K 锁定录单范围，逐行保留唯一 ID，订单 saveAndFlush 后调用 registerDraft(orderId, draftId, Map<Long,String> draftLines)。键为持久化订单行 ID，值为非空、最长 128 字符的草稿行 ID。服务核验整单映射、归属与冻结。重复提交应先从草稿回执返回，来源冲突不得覆盖。此批未实现草稿表读取和草稿授权。
* D 单单分配在事务内调用 requireActive(orderId, lineId)，取得 id、origin 两个复合键及可空草稿来源。分配表外键使用 id 对应的 (order_id,line_id)。保留锁直至分配提交。多单场景先统一排序锁所有相关行程再锁订单，按 K 复核锚点，不能交替逐单拿锁。D 负责批次归属和数量守恒。
* 只对已登记订单同步商家新增、移除、取消和拆分。手增行以自身为来源，原草稿字段留空。移除保留停用记录，禁止复用已停用 ID 和物理删除。拆出行延续最早的订单行和草稿来源。商城路径未改，接入前须隔离绕开同步的外部写入，分配发现有效集合不一致时拒绝。

## 本机结果

2027-01-02 00:58 JST，backend 下 Maven 3.9.9 执行 `mvn -o -B -ntp -Dtest=OrderLineReferencesIntegrationTest test`。6 通过，失败、错误、跳过均为 0，Surefire 21.58 秒。独立 H2 PostgreSQL 模式以 V72 替换测试自动建表后重放脚本，覆盖复合主键、订单外键、空表、身份归属、重复登记与冲突、缺失和重复 ID、冻结取消、有效集合失配、改量增删、两次拆分与事务回滚。未验证真实 PostgreSQL 并发、A3 组合迁移、生产环境或后续业务入口。

## PR #274 回派

已登记订单经 BobbuyStore.updateOrder 新增无 ID 行时，checkReplacement 先于 nextOrderIdentity 导致合法请求失败。只调整此处顺序，保留覆盖 headerId 前的归属校验。仅运行新增的 replacementAssignsIdsBeforeValidation，覆盖新增并回读来源、重复 ID 和复用停用 ID 拒绝。registerDraft 未改，历史缺失 ID 拒绝沿用 0160a15c 的 malformedJsonAndUnknownOwnerFailClosed 结果。

2027-01-02 01:11 JST 在 backend 执行 `mvn -o -B -ntp '-Dtest=OrderLineReferencesIntegrationTest#replacementAssignsIdsBeforeValidation' test`，1 通过，0 失败、错误或跳过。新增行和引用持久化成功，原行草稿来源保留，非法替换回滚后新增行引用仍有效。
