# C2 份额计价

用户授权本机独立工作树 28e1，sunshaoxuan/bobuy，分支 codex-admin-v1-c2-price，基线 origin/main c164cde27c5c3b24e69682e3f902af852d20c6c9。按设计 §3.1、R5、§4.1、§4.2、§7 和 #275 的 ADMIN-V1-B2-DRAFT.md（7267b5ac）交付纯 Java 计算与不可变契约。排除订单写入、数据库、前端、HTTP、费用和财务。PM 独占 CI、合并、生产核实与发布。

## 接口和最小验证

* B2 按 content.currency 分单，用订单行 ID 与稳定份额或包件 ID 定位。保留 draftLineId 映射，传 spec、unit、quantity，另取可信计价方式。MANUAL 的 unitPrice 为人工单价，DEFAULT 与 PENDING 均无人工单价。B 仅取下单快照，C 仅取适用商家价。验证 §7 各分支、缺规格、币种和单位不符、空价与零价。
* D 按批次拆份，传已核实的分配净额和来源引用，未匹配票据、参考成本和价签不传入 A。按件乘份额件数，称重每包一份。验证异批、318 和 407 克、缺重、逐包日元四舍五入和重复份额。
* E 读取默认值、最终来源、确认状态、补票差额和汇总。验证暂估更新、手动保护、确认与出账冻结、部分待价和旧结算禁用。仅执行 backend 的 MerchantSharePricingTest。
* 本批无调用方。回退可撤销本次提交。后续接入后停用相关新写入，保留版本与来源，禁止把不完整金额回填旧字段或切换旧结算。

## 定向验证

2027-01-02 01:42 JST，backend 下 Maven 3.9.9 执行 `mvn -o -B -ntp -Dtest=MerchantSharePricingTest test`，9/9 通过。静态审查发现汇总入口按完整键去重时仍可能混入另一订单的同名份额。补充同单校验，仅运行新增的 mixedOrdersCannotShareSummary，复用原有同单用例。

01:43 JST，新增 mixedOrdersCannotShareSummary 单独执行 1/1 通过，累计 10 例分批通过。

## B2、D、E 调用示例

使用 com.bobbuy.service.MerchantSharePricing 及其嵌套类型。下例为已分配两盒共 1400 日元，操作员核对后再提交确认快照。

```java
var yen = Currency.getInstance("JPY");
var basis = new Basis(yen, "大盒", "盒", Mode.PIECE);
var key = new Key(101, 2, "allocation-7");
var b = new Rate(basis, BigDecimal.valueOf(1000), "snapshot-2");
var a = new Allocation(key, basis, BigDecimal.valueOf(1400), "receipt-line-8");
var share = new Share(key, basis, 2, null, a, b, null, null, null);
var preview = MerchantSharePricing.calculate(yen, List.of(share));
var confirmed = new Previous(key, basis, preview.details().get(0).finalPrice(), true, null);
var locked = new Share(key, basis, 2, null, a, b, null, null, confirmed);
var result = MerchantSharePricing.calculate(yen, List.of(locked));
```

* 一次传同单、同币种的非空选择。未分配部分另传估价份额。每包 quantity 为 1，grams 单独传。按包手动覆盖传 Manual(rate, true, reason)，rate 的金额为有凭据的整包总额。零价赠送权限未接入，零价不可作为有效报价。
* Previous 由服务端读取，未确认传 false，已出账另带 statementRef。原人工总额无新手动输入时保留。改变数量或克重时由调用方校验版本、撤销相关复核并重传手动费率，已确认需走更正。difference 为新默认减保护金额，自动估价更新时为新默认减旧估价，无可比金额返回 null。1200 手动价补票 980 得到 -220。
* knownAmount 含暂估和冻结值，全缺返回 null。pendingCount 按无金额份额计，estimatedCount 另计未确认份额。amountComplete 仅在全部确认或已出账时为 true。E 只对 eligibleForStatement 为真的明细继续检查有效分配、差异待核与履约条件，不能直接用汇总出账。C2_V1 始终禁用旧结算，拦截由后续 C3 落实。
* 调用方负责商品和商家归属、实付证据、快照版本、改价权限与审计、选择完整性和持久化。本次未验证真实票据舍入口径或接入链路。
