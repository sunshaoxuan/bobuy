# F2 跨行程同次到访

本地独立授权，sunshaoxuan/bobuy，codex-admin-v1-f2-visit，origin/main 5dba72cddf7881836e2b690759cf7166bdfb29b3。依据定稿 §6、7 R3 和 VISIT-QA 记录，三趟同档案同地址各一份，原 token 在顶层最后一趟提交时返回 409 DELIVERY_GROUP。

* 仅自送后端。顶层行程必须实际参与，逐单核实际行程、档案、地址含区域和补址版本。各行程按序锁定并校验 V85，逐份复核并按原行程写 V89，同次成功共用 visitId。保持单趟自取。验证三趟一次送达、原单凭据、F1 与 E 读取、重放防重、失败重送。
* 增加同商家同档案同址可送份额只读查询。验证无自动提交、异址、异客、跨商家、停用、错行程拒绝及无部分写入。沿用 DeliveryWorkTest 合成夹具，定向验证变更和直接关联的原有合送、撤销复核、停用重放。复用已有排序与其他独立验证，不运行 VisitQaTest。
* V89 已能逐份记录不同 trip_id，共用 operation_id 和 visit_id，无需 V94。停用沿用 V85 或关闭自送写入口，保留历史。无手机、费用、生产或真实数据改动。QA 接续 300 + 500，PM 独占 CI、合并与发布。

## 手机与 QA 契约

* GET /api/merchant/delivery/trips/{trip}/orders/{order}/companions 以当前站点的数字订单号查询。返回 ApiResponse.data 数组，元素含 tripId、orderId、window、units。只列其他已准入行程中同档案、同国家地区、市区町村、地址行、邮编、区域代码且已复核可送的份额，不按日期或姓名猜测。无候选返回空数组。每件沿用 token、attempt、supplementId，可按 tripId 回读该行程订单显示商品，须由人逐件选择。查询不会合并或创建到访。
* POST /api/merchant/delivery/attempts/{operation} 请求结构不变。tripId 是当前入口，必须实际选择该趟的份额。units 带各自原始行程与分配令牌，不能改写成入口行程。跨趟用于 DELIVERED 和 FAILED，PICKUP 保留单趟。按父行程、订单、实物各自升序加锁，全部参与行程校验 V85。重新核验每个订单的归属与来源、地址及补址版本、每个实物的尝试次数和复核。任何失败均整批回滚。
* 成功回执保留入口 tripId、operationId 及唯一 visitId。逐份 V89 事件保留原行程、订单行、分配、实物、版本与地址。原行程的 F1 各自返回同一到访，E 按同一 UUID 取证。FAILED 只记失败，按各份最新 attempt 与新操作号重送。查询回执和原号重放重新核对所有涉及行程归属，不重做写入。

## 实测与边界

backend 下 Maven 3.9.9 离线执行 `mvn -o -B '-Dtest=DeliveryWorkTest#threeOriginalTripsOneVisit+crossTrip*+splitCombineFailureRetryAndHistory+revokedReviewRejectsWholeVisit+revokedAndStoppedRejectNewWritesButKeepReceipts' test`。6 项通过，0 失败、错误或跳过。

* threeOriginalTripsOneVisit 经 Spring MockMvc 和 JWT 查询另外两趟候选，查询后零事件。三趟原始份额、最后一趟作入口，POST 返回 HTTP 200。三件各自在原单原行程下完成，逐件核实实物与复核版本、地址、同一 visitId、F1 标识、StatementEvidence.delivered 及剩余站数。原号重放、换号重复、停用后查回执和跨商家隔离均符合预期。
* crossTripFailureRetryUsesEachOriginalAttempt 验证两趟失败不生成到访，旧次数拒绝，按各自新次数重送生成单次到访。crossTripRejectsWrongSourceCustomerAddressAndRevokedTrip 验证入口缺席、来源伪造、重复件、不同地址、不同客户、跨商家和停用，拒绝后无交付或冻结。其余三项覆盖原单趟合分送、失效复核回滚及停用回执。
* H2 PostgreSQL 兼容模式，真实 F2 服务、V85 模式及 E 已交付读取，沿用测试夹具的合成许可、D3 准入和复核外部证据模拟。未执行 QA 夹具、账单试算或真实 PostgreSQL 并发，未改 #306。后续由 QA 验证本次运费 300、下次 500 及合并 800。
