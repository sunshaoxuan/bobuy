# E1 出账收款与 E3 结转

本机独立授权，sunshaoxuan/bobuy origin/main 3d0bcb7aaec62fc39836987dd9ac320d5ef578bc，codex-admin-v1-e-statements。保留 #294。依据定稿 §3、§4、§6、§7。

* V86 在 V79 与预留 V80 至 V85 之后追加客户账单、冻结引用、到访与结转事件。定向验证重复迁移、唯一性及事务回滚。
* 按商家、档案和 JPY 聚合。验证 V79 已确认份额同事务 bill，缺 D3/F2 资格或配送证据拒绝，F1 合送分账去重，E1 费用版本变化拒绝。不得改 C/D/F 写方。
* 复用 CustomerPaymentLedger 与操作回执，验证来源去重、分次、并发、退款冲正、R7 结转与 §7 合成跨次样例。商店成本不进入应收，无钱包及旧分账调用。
* 仅后台接口与定向测试。生产准入保持关闭，不改商城、前端或二期。停用撤下写入口并保留账单、冻结与流水，禁止退回旧入口重复结算。PM 独占 CI、合并及生产。

## 手机与 E2/F 契约

默认不注册 StatementController。未设置 bobbuy.statements.enabled，不提供生产资格实现。接口前缀 /api/merchant/statements，仅已认证 AGENT，商家取当前账号。现阶段只支持 V79 有当前行程、稳定商家档案、已确认独立包件的日元订单。先由选货界面取得订单与分配 UUID，服务端补全行号、商品、件价、计价和资格版本。每条 share 对应一个独立包装。

1. POST /{profile}/preview 接收 Draft。items 为 orderId 数字和 allocationId UUID 的数组。freightOverrides 按 E1 返回的配送 source 指定本次日元，serviceOverride 为本次服务费。applyYen 省略自动抵扣或加算，0 为本次不用，正数不超过可用额。payment 可空。返回 snapshot 与 token。金额取 snapshot.amounts，opening 余正欠负，total 本次合计，due 本次应收，net 包含本次认领的已有流水，closing 预计结转。预览只读，改选或改收款须重新预览。
2. POST /issue/{operation} 提交 profile、原 draft 和 token。操作号为 UUID。确认重读证据与余额，冲突时保留输入并刷新，不重用已成功的号提交不同内容。回执含 statementId、operationId 和 balance.version、balance.yen。相同请求同号重试直接读原回执。
3. POST /payments/{operation} 传 profile、statementId、当前 version 和 payment。payment 含稳定交易 UUID sourceId、kind（RECEIVE、REFUND、REVERSAL）、method（CASH、BANK_TRANSFER、OTHER）、整数 tenderYen 和 changeYen。现金才允许找零。首次出账可不找零结转多收，补收限最新账单剩余。退款需 originalLedgerId 和 reason，冲正撤销该原收款尚未退回的全部金额。GET /results/{operation}?payment=true 查补收或更正回执，false 查出账回执。
4. GET /{profile} 倒序列出账单 UUID，GET /{profile}/{id} 按商家与档案返回原快照、收款、退款和冲正。E2/F 也可调用 Statements.list 与 detail。按 snapshot.shares[].target 追溯订单、行和分配，stockId 定位实物，proof.visitId 关联 F1。费用行包含原值、调整和适用版本。按 ledgerId 去重收款，按 occurredAt 归属实际收款日。current 为客户最新余额，只取一次，历史单据不能相加推算客户欠款。

## 证据与停用边界

D3/F2 通过 StatementEligibility.lock 在订单锁下核实实物、票据差异、复核及交付，返回稳定版本与实际到访 UUID 或自取。未接或缺证据阻断所选份额。F1 必须同时证实相应到访或自取，按选中包件过滤同单其他到访。原 FeePreview.calculate 保留订单级行为。V79 的 EvidenceProvider 仍由上游提供。

旧流水只认领本次订单及行程匹配的原 CustomerPaymentLedger ID，已认领的不再计入。无可追溯金额的 PAID、REFUNDED 状态和游离付款要求核对。新增账单流水用 statement 前缀关联业务号，trip_id、customer_id 留空，归属由事件和商家档案解析，不挂靠某一单或旧账号汇总。初始余额取本路径最新事件，无事件从零起，不擅自导入旧历史净额。正式开放前需完成旧余额核对、旧写入口隔离及真实上游接入。

首轮 StatementsTest、StatementAmountsTest 4 项通过。检查发现旧欠转入下一单后，历史 detail.outstanding 仍会给出旧单补收目标，虽然写入会拒绝，E2 仍可能重复展示。分开历史状态与可收金额并补测。另补原收款交易重复导致 V79 冻结后回滚、跨客户及缺资格、§4.2 分次收款。仅运行受影响的 StatementsTest，复用已通过的纯金额检查。

历史 detail.state 为原单按该单实收推导的结果，carriedForward 为真时 outstanding 为 0，表示已结转，禁止旧单再补收。不要把历史状态当成当前余额。客户净余欠只取 current。旧单退款按原引用新增事件，下一次出账带入最新余额。

### 合成调用示意

```json
{
  "items": [
    {"orderId": 41, "allocationId": "00000000-0000-4000-8000-000000000001"},
    {"orderId": 42, "allocationId": "00000000-0000-4000-8000-000000000002"}
  ],
  "freightOverrides": {},
  "serviceOverride": null,
  "applyYen": 200,
  "payment": {
    "sourceId": "00000000-0000-4000-8000-000000000003",
    "kind": "RECEIVE",
    "method": "CASH",
    "tenderYen": 9000,
    "changeYen": 500
  }
}
```

这是有 200 日元可用余额时的预览输入示意。正式调用使用真实来源，禁止复制示意 ID。提交携带原预览输入及 token。409 要求按回执或最新预览核对，禁止自动生成新交易号重记。

V86 新增 bb_statement、bb_statement_share、bb_statement_visit、bb_statement_event、bb_statement_payment。账单 ID 关联所有费用快照，服务费随账单保存一次，运费另按商家、档案和实际到访唯一。事件通过 operation_id 关联付款记录。金额以整日元保存，新流水限制为旧 double 可精确表达的整数范围。账单和流水无删除或历史覆盖操作。

## 验证结果

backend 下 Maven 3.9.9 首次执行 `mvn -B -Dtest=StatementsTest,StatementAmountsTest test`，4 项通过。上述调整后执行 `mvn -B -Dtest=StatementsTest test`，5 项通过。最终有效证据为 5 项事务集成和 1 项纯金额测试，均无失败、错误或跳过。git diff --cached --check 通过。

* H2 PostgreSQL 模式重复应用 V86。Spring 真实 V79 计价及 bill、E1 费率、F1 概览、操作回执和 CustomerPaymentLedger。模拟上游分配、交付事实与资格。两行程 7 件，商品 3500 加运费 100，分次收 1000、2600，退款 400、冲正 600。验证重复来源失败后冻结和余额事务回滚、同号回执、异号并发仅一次占用、跨客户拒绝、费率版本变化、缺证据拒绝。
* 同一配送两份拆账，旧流水 200 一次抵扣，首单欠 400，次单应收 900，收 1000 找零 100 结清。自取 1590 加 2035，先收 2000 后补 1625；仅验证最终包价与收款，不复测 C2 称重。纯金额覆盖 §7 两次分别出账、8700 找零和不找零、正负余额临时使用及多单期初。
* 未做真实 PostgreSQL 锁、HTTP 安全链、真实 D3/F2、旧余额迁移、钱包现场或生产验收。没有生产配置、前端、C/D/F 写方的变更。待 PM 接续。
