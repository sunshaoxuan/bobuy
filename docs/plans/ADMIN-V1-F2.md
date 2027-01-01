# F2 自送与 F3 同客历史

独立本地开发，sunshaoxuan/bobuy origin/main 8f36c946c015f58463ad1c19d005b685f7e57776，codex-admin-v1-f2-delivery。依据设计 §3 至 §7 及 #298 的只读约定。

* V89 追加手调顺序、逐份尝试、成功冻结和历史地址。定向验证重复建表、18 户同址分户与待补覆盖、排序版本冲突。
* 复用 V71 回执和 V83 requireDeliverable，同事务逐份复核。验证部分交付、失败重送、重复提交、失效包件整批回滚、跨商家拒绝。
* 只提供 F1 到访、E/D3/D4 只读事实与同档案跨次历史。验证合送分送、原址与跨次隔离。不注册 MerchantPicking.Evidence，不改 D3/E 写方。
* 默认关闭 F2 HTTP 入口，停用撤下入口，保留已送保护、到访和失败记录。无生产准入、商城、钱包和二期操作。PM 负责 CI、合并及发布。

## 接入

HTTP 控制器仅在 bobbuy.delivery.enabled=true 时注册，默认不设。沿用 /api/merchant 下 AGENT 身份，返回 ApiResponse。前缀 /api/merchant/delivery。

* GET /trips/{trip} 返回 V83 看板中已有分配的订单，按区域、时段、地址、档案分组排序。每单独立，缺地址排最后。同档案同送达地点可一次多选多个订单份额。排序只影响展示，不创建到访。
* POST /sort/{operation} 传 tripId、revision、全部有地址的 orderIds，刷新以取得新版本。GET /results/{operation}?sort=true 查回执。
* V74 录单未采集地址。POST /addresses/{operation} 传当前份额 token、address（OrderDeliverySnapshot v1），仅给尚无订单快照且没有尝试的分配补一次，按行程、订单、档案隔离。V89 单独留存，不改原单和档案。已有快照优先。刷新后用 supplementId 核实补址版本。F1 仍按地理档案核区域。
* POST /attempts/{operation} 传 tripId、units（每项含 portion.token 对应的 token、attempt 和站点 supplementId）、outcome 与 reason。FAILED 必填失败原因，重送刷新后用新操作号。DELIVERED 同次选中份额复用一个服务端 UUID。PICKUP 不生成到访，同单不混用自取和配送。GET /results/{operation} 查尝试回执。GET /profiles/{profile} 按档案返回跨行程逐份历史，同一 operationId 为同次操作。
* DeliveryLedger.frozen(stockId) 给 D3 手机 Evidence 与 D4 使用，写方须在实物锁内复查，已交付或已自取禁止撤销。DeliveryLedger.completed(profile,order,line,allocation,stock) 给 #298 适配器在订单与实物锁内查询成功事件，核对 stockRevision 和 reviewRevision，再按 attempt、outcome、visitId 取交付版本、自取和实际到访。票据、价格、当前分配和复核仍需调用方核验。F1 的 DeliveryFacts.read 同源按订单去重。没有注册 D3 Evidence 或 #298 尚未合入的 StatementEligibility。

首轮 DeliveryWorkTest 3 项和 SelfDeliveryServiceTest 4 项通过。发现送达后独立 V83 读模型可能仍返回 deliverable=true，且部分送达无剩余数。调整 F2 路由投影，仅在未成功份额透传可送，列出本批剩余、状态及未完成站数。补验部分送达和失败重送的名单，用例仅重跑 DeliveryWorkTest，F1 输入不变。

## 验证结果与限制

backend 下 Maven 3.9.9 运行 mvn -B -Dtest=DeliveryWorkTest,SelfDeliveryServiceTest test，7 项通过。上述名单修正后 mvn -B -Dtest=DeliveryWorkTest test，3 项通过，无失败或跳过。H2 PostgreSQL 模式重复应用 V89，真实调用 V71、V77、V83，模拟准入和外部票价证据。18 户含同址、17 可排及 1 缺址、倒序及失效版本拒绝、补址旧版本拒绝。另测合送两单、同单分两次、失败后重送、撤销复核整批拒绝、已送冻结、同档案另一行程自取、跨商家拒绝。

remainingStops 按本行程当前有分配的订单站点统计，remaining 和 status 仅反映这些分配，未改旧订单状态。V83 依赖的 V77 目前限定 CONFIRMED、UNPAID 等条件，历史用独立事件查询。跨次历史可查，单次提交限同一行程。未验证真实 PostgreSQL 锁竞争、HTTP、其他候选联调或生产。D3 和 D4 仍须接入冻结读方法，E 仍须适配资格及票据核验。
