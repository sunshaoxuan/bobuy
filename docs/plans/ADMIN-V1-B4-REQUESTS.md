# B4 后端请购

本机授权，独立工作树 965f，sunshaoxuan/bobuy，origin/main 94bdaf65，codex-admin-v1-b4-requests。仅新增独立请购、逐件历史、事务接点、定向测试与 V75，V74 留给 B2。排除共享订单、草稿、计价、实物实现、前端、钱包与二期。PM 独占 CI、合并与生产验收。

* K 校验商家与可选客户，A3 回执。验证无行程有无客户手录、未知时间、来源追溯、越权、同键重试与冲突。
* 逐件版本与历史。验证跨次部分接续、缺货移回、撤销、取消、并发争抢及数量守恒。
* V72 订单接点和 D4 落实只允许在调用方事务内使用。验证已购及已分配排除、超量拒绝、部分落实和回滚。未接入实际订单和库存写方前关闭相关外部入口。
* 仅运行 MerchantRequestsTest，含 V75 重放。停用时撤下新写入口与接点调用，保留表、回执与历史，未决先查原操作。不得用旧库覆盖新写入。

## 调用示例与接入边界

POST `/api/merchant/requests`，写操作均带固定 UUID 头 `X-Operation-Id`。示例中的商品号换成当前商家实际商品。profileId 可省略。手录 requestedAt 允许为空，消息只传 messageId，由服务端校验会话并沿用 ChatMessage 的本地日期时间。evidence 是手录依据或片段说明。同一商家一条消息同一商品仅一次成组创建，重复内容按原操作号查询，不做 B3 消息拆分。

```json
{"productId":"SKU-1","saleUnit":"盒","quantity":3,"evidence":"手录","requestedAt":"2026-12-21T09:15:00"}
```

POST `/api/merchant/requests/changes`。从回执 units 取 ID 和最新版本。START 接续待买件，操作号作为本次执行标识。SHORTAGE 缺货留单、RETURN 撤销接续均回到待买，CANCEL 终止未落实需求。后三项必填原因。执行标识仅区分请购处理批次，不关联行程或订单。

```json
{"action":"SHORTAGE","units":[{"requestUnitId":"00000000-0000-4000-8000-000000000001","revision":2}],"reason":"缺货"}
```

GET 同一前缀下 `?state=PENDING&offset=0` 可按 profileId 筛选，每页 100 件。另有 `/{id}`、`/{id}/history` 和 `/operations/{create|change|allocate|withdraw}/{key}`。回执只含当时版本和状态，重试保持原键。批量上限 500 件。

* D4 调用 `allocate(key, new Allocation(matches,false,"purchase"), inventory)`，每个 Match 带请购选择、实物 UUID 和版本。先按 ID 锁请购，Inventory.apply 再排序锁实物、校验商家、商品、单位、版本、归属与可用性并同事务落库。只传实际匹配件，超购由 D4 独立处理。reverse=true 要求原绑定匹配，D4 负责撤销资格及解除关联。禁止外部副作用。B4 无库存表、实物创建或 HTTP 落实入口。
* RequestLineBridge.withdraw 仅用于已有 V72 引用且尚无对应请购的未购份额，需真实客户档案和销售单位。B2/D 写方须在同事务锁内提供已购以外的占用数，包含已有请购关联，无法确定时拒绝。扣量、冻结、复核、收款、重算和引用同步由写方负责，B4 复核版本与剩余量。未接生产写方，未开放移入订单或从订单移回的 HTTP 接口。已有请购进入订单后再移回应沿用同一件，须待订单接点就绪后联调。
* V74 尚未出现在本基线，PM 需协调迁移顺序。生产发布、备份、健康检查与线上验收归 PM。

## 定向结果

2027-01-02 01:59 JST，backend 执行 Maven 3.9.9 `mvn -o -B -ntp -Dtest=MerchantRequestsTest test`，5 项通过，0 失败、错误或跳过。独立 H2 PostgreSQL 模式，每例执行 V75。覆盖无客户 HTTP 手录、A3 回执、无行程部分接续与缺货撤销、越权、并发争抢、消息时间及重复来源、三件落实两件与反向恢复、外层回滚、V72 合成订单五件已购三件另占一件仅可移回一件。D4 使用测试回调，订单使用测试写方。未验证实际 PostgreSQL 锁、生产库存、订单计价联动或部署。

## PR #279 回派

PM 报告后端 CI 在 ChatServiceTest.setUp:41 缺表。[PR #280](https://github.com/sunshaoxuan/bobuy/pull/280) 的 7fc20430 将该测试切到独立 H2 内存库 chat_service_test，隔离其他 Spring 上下文的建表和清表。按 PM 指定合入 origin/main 7fc20430，同时带入 V74。合并无冲突，B4 实现未改，沿用上方定向结果，不重复运行。由原 PR 的 GitHub 原生 CI 验证新组合，PM 跟踪合并与发布。
