# D4 按人选货入单

本机授权，独立工作树 853d，sunshaoxuan/bobuy origin/main d9b0ee43，codex-admin-v1-d4-entry。依据 §3.3、4.1、6、7。仅后端、直接定向测试与本文档。PM 独占 CI 和发布。无生产准入，不改前端、商城、钱包或二期。

## #296 抽屉契约

沿用 AGENT，前缀 `/api/merchant/stock`。列表和两类件数沿用 GET 根路径及 /counts。按人选择专属和公用件，可混选商品和称重包。只传已勾选件。响应取 data。

1. POST `/entry/preview` 无写入。传 `{"tripId":21,"profileId":"00000000-0000-4000-8000-000000000001","units":[{"stockUnitId":"00000000-0000-4000-8000-000000000002","revision":1}]}`。响应 `{selection,matchedCount,addedCount,createOrder,rows}`。rows 每项 `{unit,productId,spec,saleUnit,grams,target,price}`。target 为原待买行版本或 null（新增），price 为新增行目录单价或 null，称重为百克价。createOrder 表示将创建代录单。展示抵用和新增件数，用户确认前不写入。
2. POST `/entry/confirm` 用原样 preview 的 data 作整个请求体，头 X-Operation-Id 为新 UUID。一次事务，成功 data 为 `{orderIds,units,matchedCount,addedCount}`，units 为最新版本。刷新成员件数、留货、订单。超时 GET `/operations/entry/{key}` 或同号同内容重试。409 整批回滚，保留选择刷新预览。禁止自动重选、自动确认或调用 /receive。禁用时不降级旧流程。

## 范围与停用

* 验证已加入无单代录、已有待买优先和超出新增、部分选择、计件及称重、并发争抢和回执。
* 验证最后一件移出留存原单、取消原因及请购，保护复核与交付冻结。只运行 MerchantStockEntryTest 及直接改变的原订单用例。
* 停用撤下入口与准入，保留原单、V88、实物、请购及操作历史。禁止生成空单或重复采购。
