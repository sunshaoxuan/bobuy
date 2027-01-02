# C2 商家售价供给

本地授权仅限 sunshaoxuan/bobuy 的 codex-admin-v1-c2-rate，基线 b81c9e50。按定稿 §6、§7 和 R5 补齐 V79 真实供给中的 C。只读参考 #317，不改商城、二期、订单写方、迁移、准入及生产数据。CI、合入及发布由 PM 跟踪。

## 修改与最小验证

1. MerchantPriceSupply 读取同商家的有效商品售价，核对规格、单位、计价方式、币种和价格凭据。用合成 H2 订单验证缺 A/B 时取 C、无价及不匹配待价，排除成本和基础价回退。
2. MerchantPriceRevisions 限定 C 变化影响。用同一真实供给验证 B 与 C 异价、C 改价刷新、实付、人工、已确认和已出账保护。仅运行 MerchantPriceSupplyTest 新增直接用例。
3. 复用 ADMIN-V1-C2-PRICE、ADMIN-V1-C2-SUPPLY 已通过的纯计算、票据和数量证据，以及独立 priceqa 的 ADMIN-V1-PRICE-QA 混合库存算例。仅检查本批差异格式。

## 停用

保持现有准入关闭。可回退本次应用改动，保留已写修订与凭据，无数据库变更。

## 结果和边界

* V74 的显式待价在未分配时保留。分配后，V79 从 ProductSaleService.quote 读取有效售价和 priceToken，包含生效调价。要求商品公开可购、商家和审核人一致、审核时间和版本齐全、规格命中商品规格、币种和单位一致。沿用 V91 单位判断，旧按件商品允许缺少私有计价档案，百克必须有匹配档案。参考成本不参与取价。
* 读取 prices(orderId).items() 的 evidence.merchantRate、detail.defaultPrice、finalPrice 和 difference。C 凭据变化仅使依赖 C 的未保护估价需要刷新。写入仍由原 revise、confirm 和 bill 完成。未改 D2 或旧结算路径。
* backend 离线 Maven 3.9.9 执行 `mvn -o -B -ntp '-Dtest=MerchantPriceSupplyTest#catalogChanges+snapshotBeforeCatalog+missingCatalog' test`，3/3 通过，40.28 秒。隔离 H2、合成订单和票据，模拟准入，真实 D1、D2、C2 供给。C 从 950 调至 990 时旧估价确认被拒，刷新差额 40。再调至 1000 后，新确认 990、手工 850、已出账 950 和实付 700 共 3490。已出账差额 50，历史仍为三条。另验 B 980 优先于 C 950，C 再变仍可确认。无售价、过期、审核人错误、单位、币种、规格、模式或商家不符时四份均待价，已知金额为空。
* 未叠加 #317，未运行全套、CI 或生产验证。复用的 priceqa 算例仅证明 A 和手工分支，C 证据来自以上新增测试。

## 同步 #317 的接口联验

162ba195 与 origin/main e279ec5d 在 MerchantPriceSupplyTest 的赠送方法声明处冲突。原三项供给测试未经过新合入的商家 HTTP，#317 的 priceDeskHttp 也未接入真实 C。合并保留双方用例、赠送方法的 throws Exception 和 V79 自动合入的 result 查询。只验 priceDeskHttp 的称重口径不匹配及新增 catalogReceiptHttp 的 C 估价、手调确认、D2 迟到实付、HTTP 刷新和历史。复用以上三项与 ADMIN-V1-C2-MOBILE 的赠送及抽屉证据。无业务或准入改动，停用沿用本计划。

2027-01-02 13:28 JST，backend Maven 3.9.9 离线执行 `mvn -o -B -ntp '-Dtest=MerchantPriceSupplyTest#priceDeskHttp+catalogReceiptHttp' test`，2/2 通过，零跳过，46.29 秒。隔离 H2、MockMvc 和模拟准入，使用真实 D1、D2 与 C2。HTTP 返回 C 980，手调 850 后确认。迟到票据 700 触发刷新，刷新前后人工价均为 850。历史保留原商家价及确认记录，刷新后仍为 CONFIRMED，差额负 150。称重口径不符仍待价，原按包改价、确认、重放及越权检查通过。未接入生产或外部数据库。
