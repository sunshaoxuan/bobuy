# 商家行程、订单草稿与客户档案

基线 67e28ec7c04d88471b4089e91072c0875fae477b。取消保留行程、历史订单和承诺记录，锁顺序复用行程后订单。草稿和内部客户资料使用独立持久化，避免进入顾客 API 或结算聚合。沿用商家访问授权。版本 V64 避开两个在途 V62。发布前 PM 须先排定 V62/V63 合并上线顺序，防止较小版本在 Flyway 上被跳过。回滚前如存在取消记录，不得启动不认识 CANCELLED 的旧应用，使用向前修复并保留业务记录。

最小验证覆盖受影响行程变更和并发、商家隔离、草稿幂等、客户与公开读取、既有定向账务。四语、390px 和 1280px 浏览器验收按 UI 指南 §8，检查既有外观、键盘焦点、44px 触区、窄屏无溢出及原生门禁。

候选已同步 328877ede315f000138afc8e0ce4e6e1cb99de62。#243 只读取 PUBLISHED 且交付日期有效的行程，本批不修改其代码。历史离线订单保留原归属，明确绑定用于后续订单。付款或已审核的凭证按原行程保存，候选拒绝直接迁移，需 PM 确认这类历史承诺的处理路径。离线结算按商家档案区分，无账号订单不按空账号汇总。

隔离 Chromium 四语两档视口覆盖取消影响面板、建档与保存草稿，后端响应使用合成数据。保留 [行程 390](../reports/evidence/merchant-trip-order-workflows/trips-ja-JP-390.png)、[订单 390](../reports/evidence/merchant-trip-order-workflows/orders-en-US-390.png)、[客户 1280](../reports/evidence/merchant-trip-order-workflows/customers-zh-TW-1280.png)、[行程 1280](../reports/evidence/merchant-trip-order-workflows/trips-zh-CN-1280.png)。
