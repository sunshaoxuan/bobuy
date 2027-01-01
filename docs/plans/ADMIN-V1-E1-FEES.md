# E1 费用规则与试算

用户授权本机独立开发，sunshaoxuan/bobuy origin/main 7fc2043026a4fdf8ca5746268f2aedf12a33d088，分支 codex-admin-v1-e1-fees。依据设计 §3.4 R3/R4、§4.6、§6、§7。

* V78 排在已分配的 V75、V76、V77 后，仅新增商家基础费用与客户约定历史，无种子。定向验证版本、生效时间、独立继承和恢复、零与未设置。
* 后端手机接口仅验证本商家权限、客户绑定和区域。试算复用 F1，按 §7 合成样本验证去重、换区、未知、临时调整、按件与比例舍入、已计来源排除。
* 不接 C/D、真实出账、收款、前端、商城和财务。停用时撤下费用接口或回退兼容应用，保留新增表及历史。仅提交 PR，PM 独占 CI、合并、发布和生产验收。

## 手机接入

沿用 Bearer 登录和 ApiResponse.data。商家及操作人都取已认证主体 ID，拒绝跨商家档案。ROLE_AGENT 和 ROLE_PLATFORM_ADMIN 可读、写本商家客户约定。全店写入仅 ROLE_PLATFORM_ADMIN。没有委托商家选择。F1 行程查询仍要求 ROLE_AGENT 和行程归属，只有管理权限的账号不能读取行程。

* GET /api/fees/rules?profileId={uuid}&areaCode=JP-13101 读取该区域运费。省略 areaCode 读取服务费，省略 profileId 仅读基础表。返回 base、agreement 和 effective，包含版本、操作人、生效时间与费率。缺项为 null。区域限 V34 日本三级代码。
* PUT /api/fees/base?areaCode=JP-13101 保存区域基础运费。PUT /api/fees/customers/{uuid}?areaCode=JP-13101 保存客户该区约定。服务费均省略 areaCode。请求示例 `{"expectedVersion":0,"rate":{"mode":"FREIGHT","yen":300}}`。版本取对应 base 或 agreement，首次为 0。服务费 rate 可用 `{"mode":"PER_PACKAGE","yen":100}`、`{"mode":"PERCENT","percent":10}` 或 `{"mode":"FREE"}`。日元整数，百分数最多六位小数。示例仅演示。客户单项恢复用 `{"mode":"INHERIT"}`，下次编辑仍传该恢复记录的版本。服务端保存时立即生效，至同范围后继版本生效为止。旧版本写入返回 INVALID_STATUS，刷新后核对。
* POST /api/fees/customers/{uuid}/preview 只读。传入本次选中且可结算的独立销售包装及对应订单引用。下例为两个称重包装，未调整时服务费按约定 10% 得 801 日元。

```json
{
  "items":[{"shareId":"pack-1","finalYen":4004},{"shareId":"pack-2","finalYen":4001}],
  "orders":[{"tripId":21,"businessId":"order-1"}],
  "freightOverrides":{},
  "serviceOverride":null
}
```

freightOverrides 用首次试算返回的 freight[].source 作键，金额可为 0。serviceOverride 为整张预览的服务费，可为 0。移除调整后重算，均不落库。pending 非空时 totalYen 为 null，MISSING_RATE 待补费用，CHECK_AREA 核实区域，CHECK_DELIVERY 核实配送。F1 当前无真实到访来源，不凭订单状态猜测。自取与留货无运费，未结算留货不传 items。订单账号按当前商家档案关联匹配，F1 账号型到访键统一到档案后去重。

## 后续账单服务调用

```java
var quote = feePreview.calculate(profileId,
    new FeePreview.Input(selectedPackages, selectedOrders, freightOverrides, serviceOverride),
    new FeePreview.Charged(alreadyBilledShareIds, alreadyBilledVisitIds));
```

手机输入仅供估算，不能作为入账依据。后续服务需在事务中锁定并重读同商家同客户份额及配送，提供 C/D 已确认的最终日元金额与稳定来源 ID，排除未分配、留单、未结算、已计来源。使用返回的 packages 键与 freight.source 保存唯一归属。拒绝 pending，检查版本差异并冻结原价、调整、操作人与时间。分次付款沿用原账单，不重新调用计费。当前未实现跨请求持久去重、出账和更正，未接钱包。

## 定向验证结果

backend 下 Maven 3.9.9 执行 `mvn -B -Dtest=FeePreviewTest test`，5 通过，0 失败、错误或跳过。V78 在 H2 PostgreSQL 模式的最小依赖表上重复执行通过。合成档案与模拟 F1 概览覆盖 §7 金额、去重、区域、权限和继承。未验证真实 PostgreSQL、HTTP 安全链、真机、真实配送或账单。
