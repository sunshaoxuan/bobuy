# D3 逐份拣货复核

本机授权，独立工作树 9ec3，sunshaoxuan/bobuy 从 origin/main c46e3fad 建 codex-admin-v1-d3-pick。按设计 §3、5 #9、6、7，仅后端 V83、内部接口和定向测试。PM 独占 CI、合并和生产验收。不改 MerchantPurchases、商城、前端、钱包、二期或其他模块。

* V77 当前分配按人、类、单品共用复核事件。验证同品异行、不同客户、部分实购、确认缺货、无票、称重和单包变化。
* 写入复用操作号与订单和库存锁。验证越权、错客、旧版本、冻结、重试与撤销。
* 配送资格和 D4 移出守卫验证待价隔离、未复核禁送、已拣禁移、解除分配后保留历史。归档和释放由 D4 执行。
* 仅运行 MerchantPickingTest，含 V83 重放。默认关闭写准入。停用时撤销准入，保留复核历史与回执，已转换行程只读，禁止回落旧写路径。

## 后端接点

* MerchantPicking.board(tripId) 复用 D1 的有效行和 Balance，pending() 是待采购数，shortage 是确认缺货数。byPerson()、byCategory()、byItem() 返回相同 Row 的不同索引，类目来自当前商品，空串表示未分类。每行 portions 只包含实际分配，单份 deliverable 不能作为整单备送标记。
* 例如从 board.byPerson().get(profileId) 选定行、份，调用 picking.review(operationId, new MerchantPicking.Change(portion.token(), true))。使用返回的新 token 撤销时传 false。超时用 picking.result(operationId)，冲突按分配号重读。状态差异依据同一分配的库存版本和克重判定，单件改重须同步提升库存版本。订单或行版本变化要求刷新提交令牌，不清除其他包件的复核。
* 在同一事务内，F 调用 picking.requireDeliverable(token) 后才可交付该份。D4 调用 picking.requireRemovable(token) 后才可归档并删除该当前分配、更改库存并递增版本。多件事务由上层先按项目顺序锁定行程、订单、需求和实物。已拣即使改重也须先撤销才能移出。V83 历史保留分配号，无当前分配外键，按商家和操作号关联 V71 操作者与回执。
* 未提供生产 Admission 和 Evidence 实现。准入按商家和行程判断。Evidence 由服务端在当前事务按份返回票据、售价确认和冻结结论，需接入 C、D2、E。未接时票据 UNKNOWN，售价未确认，禁止配送。无票及票据金额争议本身不阻断已确认售价的实物配送。没有 HTTP 和生产入口。按 D1 有效行范围展示，已出账等不再符合 D1 条件的订单不可操作。逐份写入复用 D1 行程需求读取，未测大行程性能。

## 定向验证

首次测试编译因草稿与复核的 Receipt 同名而失败，未执行用例。显式导入复核枚举，仅重跑 MerchantPickingTest。

2027-01-02 04:01 JST，backend Maven 3.9.9 离线 mvn -o -Dtest=MerchantPickingTest test，3/3 通过，零跳过。H2 PostgreSQL 模式逐例重放 V83，合成两户同品异行、部分缺货、无票、越权与错配、操作号重试、版本、准入与冻结、单包改重和 D4 删除当前分配后的历史读取通过。称重模拟 V74 模式，票据和售价等由测试适配器提供。未验真实 PostgreSQL 锁、D4 归档实现、跨模块或线上行为。
