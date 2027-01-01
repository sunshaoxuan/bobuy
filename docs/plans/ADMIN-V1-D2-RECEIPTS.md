# D2 商店小票核对

用户授权本机独立工作树 647f，sunshaoxuan/bobuy，origin/main c46e3fad，codex-admin-v1-d2-receipts。按设计 §3、§4.4、§5 #6 #8 #9、§6、§7，仅后端 V82 与内部服务。PM 独占 CI、合并与生产验收。

* 复用 HUD 识别器，独立保存私有原图、识别候选和人工核对。验证原图复用、票面重复提示、重识别与操作回执。
* V77 逐件确认，验证多票多行、跨实购拆分、折扣、私人项、未分金额和总差额，未核部分不提供净额。只按实购行和实物追溯，解除订单分配不丢原票。
* 仅运行 MerchantReceiptsTest，含 V82 重放、并发超分、版本、商家与行程隔离、冻结和停用。无前端、商城、二期、钱包或 MerchantPurchases 修改。
* 默认无准入。停用时关闭 D2 写准入，保留历史查询、V82 和操作回执，已转换行程只读，禁止旧流程混写。无旧票自动导入。

## 内部接口与分工

* MerchantReceipts.upload(op, new Upload(ticket, fileName, base64)) 接受人工核实的票头 Ticket(tripId, number, store, soldAt, currency, paid)，无行程传 null。原图按商家和解码字节复用，重传不能换行程或金额。票号、门店、时间与币种实付均相同的异图先提示，人工判定为不同票后才把提示的 ID 集合传给 distinctFrom。时间以 UTC 微秒落库。
* recognize(op, receiptId) 在事务外调用 HUD 同一 ProcurementReceiptRecognitionService，不传订单，避免按旧 SKU 聚合。candidates(id) 保留每次原始结果及开始时核对版本，和 detail(id) 的人工版本并列读取。不会自动确认。uploadResult、recognitionResult、reviewResult 按原操作号取回执。
* suggest(id, itemNumber, line, batchIds) 按商家货号和所选批次筛选，传入已解析 Item 时核对商品、规格、单位、模式、币种。按数量与原成本排序，逐包核克重。候选带当前订单行和分配引用。相近价格保留多选，人工逐件决定。漏购必须另行明确调用 D1 buy，D2 不增加库存。
* confirm(op, new Review(id, expectedRevision, lines, distinctFrom)) 提交完整人工快照，首次版本 0。例，票面 1,000 日元，商品行 gross 800、discount 100、quantity 2，另有 personal 私人行 300。每份 Share(purchaseLineId, new Selection(stockUnitId, revision), net, discount) 填 350 和 50，先确认一份则余 350 和折扣 50 待核，第二份可来自同次不同批次。混合私人商品先拆行，称重一包一行。整单券人工分到各行和件，未归属的优惠保留在总差额或待核行，相关件暂不确认。totalDifference 为实付减含私人项的票行净额。已确认份额不可移除或改写。
* C2/E 用 verified(stockUnitId) 获取 Verified(receiptId, lineId, revision, purchaseLineId, stockUnitId, currency, net, discount)。revision 是确认时的票版本，空值代表未核，不能把原成本或零当已核实付。D4 变更当前分配不影响此查询。原分配关系由 D4 管理。D2 不改人工售价、客户账单或原订单。

## 定向结果与边界

2027-01-02 04:01:43 JST，backend Maven 3.9.9 离线执行 `mvn -o -Dtest=MerchantReceiptsTest test`，4/4 通过，无跳过。H2 PostgreSQL 模式每例重放 V82。两张无行程票并发争用同一包仅一笔成功，第二笔回滚。模拟识别先后给出 400、900，已确认值保持 400。多票拆分、私人项、差额、跨商家、版本、冻结和停用见测试。

未跑真实 OCR、PostgreSQL 锁、D4 释放联调、C2/E 联调或生产。没有 HTTP 或生产准入实现。原图留在数据库，接入方需限制图片大小和类型。票头需先录入，确认后的更正流程未开放。基线最高 V77，PM 按迁移顺序协调 V78 至 V81 与 V82。

## PR #291 P2 小数位差异

[评审输入](https://github.com/sunshaoxuan/bobuy/pull/291#discussion_r5118376603) 在 4bb7c88c 续核时，已核净额 350.00、折扣 50.00 回传 350、50，或包重 318.0000 回传 318，旧 containsAll 与 Objects.equals 会误报 RECEIPT_CONFIRMED，后续 contains 还可能将旧件当作新增。只改 additions 对既有份额的识别与数值比较。仅执行新增 MerchantReceiptsTest#completeAcrossDecimalScales，验证等值续核、旧件版本保留、真实改价及改重拒绝。其余沿用原证据。

2027-01-02 04:12 JST，Maven 离线定向 completeAcrossDecimalScales 1/1 通过。等值换小数位并重排份额后，原件继续引用版本 1，仅新增件引用版本 2。净额与折扣变为 351 和 49，或重量变为 319 克时均拒绝。
