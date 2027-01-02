# C3 商家试点隔离

基线 797637d8。按定稿第 6、7 节，仅授权本地补齐服务端价签、主档计价试点和生产覆盖文件的空参数接线。现有价签 capture、retry、listing 和正面补图仅校验身份及资源，重放可能重新查图。主档手工创建与档案批改经 apply，仅有总开关及资源归属。禁止使用库存、行程、礼品授权代替试点。无 UI、商城、安全策略、真实配置或生产操作。

|修改点|最小验证|
|---|---|
|价签独立名单，覆盖拍摄、重试、补档、补图、异步查图及手机能力。历史保留按归属查询|FieldLabelIntegrationTest 的实际拍摄重放、停用及跨商家、上架、补图。MobilePurchasesTest 的分类准入及停用|
|商品计价独立名单，覆盖选项、建改、价签带入和成单许可，礼品另验|MerchantProductPricingTest 空名单、异商家、停用只读及礼品隔离。ManualProductCreationTest 的 merchantBasis、MobilePickingTest 的 giftDelivery、MobilePurchasesTest 的 weightedAndFrozen 复用原合成场景|
|生产覆盖文件仅 core 透传|隔离假值与未设置的 Compose config 静态验证，不启栈|

停用时撤销对应商家名单并替换所有 core 实例，必要时关闭相应总开关。保留历史，不恢复旧写入口。仅 PM 负责 CI、合入和发布。

## 参数与停用

每项写入同时要求总开关和对应名单。名单默认空，值用英文逗号分隔商家正整数 ID。仅在 core-service 的 Compose 输入设置，按 Spring 环境名去除连字符。两份名单互不授权，也不新增行程或库存权限。

* BOBBUY_FIELDLABEL_ENABLED 配合 BOBBUY_FIELDLABEL_MERCHANTS（bobbuy.field-label.merchants）。控制商家级价签识别、自动调价、建档、补图及查图，手机采购还须满足原有行程条件。独立价签操作按商家授权，不限制为某一个行程。
* BOBBUY_PRODUCTBASIS_ENABLED 配合 BOBBUY_PRODUCTBASIS_MERCHANTS（bobbuy.product-basis.merchants）。控制计价选项、创建、手机修改、目录批改和成单时已有的计价许可。赠品仍需 BOBBUY_PRODUCTBASIS_GIFTMERCHANTS。只有价签权限时不自动带入主档计价基础。
* 原先仅开总开关的部署在名单为空时将拒绝新写。按商家撤权后，重放价签 POST 也拒绝，使用原操作号 GET 按归属读取。总开关关闭后价签 POST 路由不注册，GET 保留。计价历史仅返回所属商家，已保存基础不清除。停用不撤销已完成的调价，配置替换不取消旧实例已开始的事务。

Compose config 用隔离 HOME、临时假值文件与空进程环境验证。未配置及两份不同名单均通过，只有 core-service 收到显式值。沿用原有 H2 测试和模拟识别，不访问真实 AI 或生产。

backend 目录 Maven 3.9.9 离线执行以下定向选择，共 12 项通过，0 失败、错误及跳过。撤权通过替换测试中的名单判定模拟，未实测多实例滚动、生产数据库或总开关切换后的容器重启。

```sh
mvn -o '-Dtest=MerchantProductPricingTest,FieldLabelIntegrationTest#pilotRevokedKeepsReceiptAndRejectsAllWrites+activeReductionReplayOwnershipAndTokyoExpiry+listingConcurrentPrivatePromotionAndFailedLookup+listingIndependentFrontOnly+listingRequiresCompleteIdentityAndAllowsOriginalOperationSupplement,ManualProductCreationTest#merchantBasis,MobilePurchasesTest#listingCategoriesRequireTripAdmission+weightedAndFrozen+partialReplayAndStop,MobilePickingTest#giftDelivery' test
```

## #334 评审回修

3c577a83 的 apply 在比对前检查名单，已有计价的商家撤权后，StockMaster 原样回传计价的手机 PATCH /api/mobile/products/{id} 和目录 PUT /api/merchant/product-catalog 均可误报 403。原单测也将相同回传当成越权，证据失效。仅修共用判定，先校验归属，版本、模式、单位、币种和成本一致才按未改处理，数值等价的小数不改存储。省略或 null 沿用原有不更新语义，不能清空历史。

最小重跑 MerchantProductPricingTest 两项及 ManualProductCreationTest 的 merchantBasis 和新增撤权后两接口用例。覆盖普通编辑确实保存、版本不变、禁止新增、变更、过期覆盖、跨商家和清空。复用前次价签、采购、拣货及 Compose 通过项。

回修实测 Maven 3.9.9 离线 `-Dtest=MerchantProductPricingTest,ManualProductCreationTest#ordinaryEditsAfterPricingRevocation+merchantBasis` 4 项通过，0 失败、错误及跳过。名单外合成商家已有历史计价，PATCH 保存冷藏条件，PUT 保存品牌。PATCH 修改成本、清空成本、回传旧版均返回 403，整个字段为 null 时仍保留版本 3 和成本 398。未访问生产。
