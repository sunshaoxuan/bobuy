# 统一创建订单的普通行程兼容

用户授权本地独立分会话，sunshaoxuan/bobuy，codex-admin-v1-order-entry 基于 5b036416。定稿 §6、7。本批仅后端，禁止改 #323、商城、生产数据、准入配置或二期。PM 管理门禁和发布。

## 前端契约

* 已有档案及明确绑定账号继续使用 /api/merchant/multi-drafts 的原 create、edit、submission-capability、submit、operations/submit，正文和回执不变。新线下客户可先 merchantWorkflows.createProfile(稳定 UUID, {alias,...})，使用返回 id，不猜同名。
* V73 强制 profile_id。仅账号客户及旧草稿沿用 merchantWorkflows.createDraft({id,tripId,accountId}) 或已有旧草稿，按下文 V94 契约保存及提交。不可自动建档或绑号。
* 只在商家归属、冻结、可下单、价格、片段等校验通过且服务端明确 LEGACY 时生成普通旧单。ACTIVE 走原准入，READ_ONLY、停用、无授权均禁止回落。保留运营停用保护，旧单不写 V72/V74 及新版记账。用 A3 按草稿记录旧单行映射，避免改单后重试重建。停用时撤回新增分支，保留已提交状态及回执读取。

## 最小验证

TripAdmissionTest 新增普通行程多商品、线下档案、原账号、旧改单、回执重放、错误回滚、冻结与授权。原 offUntilExplicitlyAdmitted 的旧前提为 LEGACY 一律禁提交，改验仅新版记账禁用和停止后禁止回落，保留 D1 等限制。验证实际 ACTIVE 路径及原单行接口相关用例。仅运行受影响方法，不跑全量。

仅账号且进行中的行程不符合普通旧草稿 PUBLISHED 条件。沿用原 /trips/{tripId}/customers/orders 的身份授权及 requestId，使用下文 V94 接口。仅多商品形式增加原子失败和重试用例，原 tripEntry 行为复用 activeTripOrder。旧单行校验保持。

首轮 testCompile 在 TripAdmissionTest:164 的 Conflict 因采购与草稿通配导入冲突，未执行用例。显式限定 MerchantMultiDrafts.Conflict，继续原 7 个方法。

## V94 前端最新契约

PM 补充账号及历史草稿可续录。V94 仅增量。原 GET /api/merchant/order-drafts 列表和 POST 创建返回 Draft 增加 revision:number（旧空为 0）、content:Content|null（与 multi-drafts 的 Content 相同）。先用原稳定 UUID 创建或选中历史草稿，再 PUT /api/merchant/order-drafts/{id}/content，正文 {revision,content}，返回完整 Draft（ApiResponse.data），保存时不要求商品全已定价，按当前版本递增，原版本相同正文重试返回同一结果，冲突 409，不需要新操作头。重新打开直接用 GET 列表对应 id 的 revision 和 content。客户和行程不可改。核对、稍后、关闭均先保存。正式 POST /api/merchant/order-drafts/{id}/submit 用 {revision}（不再传 lines），只按对应已存版本生成单笔订单，仍返回 OrderHeader。只允许 MATCHED 且 MANUAL 正整数日元普通计件，保留旧单行提交仅限无已存内容。不要自动建档或绑号。
手机正在采购的账号创建用 POST /api/merchant/trips/{tripId}/customers/order-drafts，正文 {requestId,accountId}，返回同一 Draft，保存及提交与上文完全一致。依据原行程客户核验身份，普通旧入口不能自行声明正在采购。
最小验证追加 V94 重复加载和旧空记录兼容、仅账号和历史草稿保存重开、版本冲突和同版重试、快照防覆盖、手机在途账号准入与提交。复用其余通过项。

首次 7/7 通过。V94 使旧草稿读取、保存与提交输入变化，保留已验证的 V73 与 V85 结果。旧单接口仅允许空草稿接收直接商品，已保存须传版本。仅补测 MerchantWorkflowIntegrationTest 旧单入口、在途客户、A3 保存回执与 V94，以及 MerchantMultiDraftIntegrationTest 直接读取旧列表的用例。

对照 1d0a/create-order 的 earlierDraftApi.ts 确认使用 PUT content 和 POST revision，故撤去未发布的直接 lines 写法，避免绕过保存版本。原单行仍仅适用无内容旧记录。pieceOnly 选品可处于 PENDING 或 MANUAL，录入中单价及单位可空，必须先允许按原样保存，提交再独立校验。补测保存缺价、恢复、改齐、提交。V94 只对原表新增列，无现有行回填，回退保留列及数据，含内容的旧草稿必须停用老客户端直提。

## 证据

Maven 3.9.9 离线 H2 PostgreSQL 模式。V94 前 7/7 中 TripAdmissionTest 的 legacyMultiProductOrderKeepsOriginalReceiptAfterEdit、legacyRejectsNewPricingAndFrozenTrip、offUntilExplicitlyAdmitted、realSubmissionAllocationStopAndReplay 四项继续适用。核对两种商品合计 3460，旧接口移除一行后 1960，新旧操作号重试均返回原映射，同一订单，无 V72/V74 记录。V94 后 MerchantWorkflowIntegrationTest 的 accountOnlyMultiLineAndTripEntry、oldEmptyProfileDraftResumesAfterMigration、offlineDraftCanBecomeAFormalOrderWithoutAUserOrPublicAlias、activeTripOrder、operationReceipts 及 MerchantMultiDraftIntegrationTest.restoreEditVoidAndReplay 共 6/6 通过。账号两行提交合计 2050，缺价可存不可提交，版本冲突 409，重复保存和提交各保留原结果，历史档案空草稿重复执行 V94 后可续录。未运行全量、真实 PostgreSQL 锁及浏览器联调。上线前先应用 V94，避免旧版服务同时处理新内容。

## #329 e5816521 审阅退回

stop-trips 指定的商家行程从未激活时，stop 仅更新 ACTIVE，V85 空行导致 mode 返回 LEGACY，旧写保护也只查行存在性。授权修正实际准入、档案草稿和账号旧草稿。按真实行程归属匹配部署停用配置，覆盖能力、旧草稿可提交提示及写锁下重检，不补造激活历史，不改变回执与旧记录。未激活行程撤销配置后恢复原判定，已激活行程仍持久停用。上线前若退回旧代码，停用行程需继续阻断写入口。
最小验证仅新增 TripAdmissionTest 停用前后场景，核对异商家同号不误拦、V85 无行时停用生效、两路径拒绝新增和提交、旧回执仍可查且订单不增加。另因配置检查改变，核 MerchantRolloutTest.configuredSwitchAndHistoryIsolation 已激活停用持久性。复用其余通过项。
首次命令停在 backend/src，缺少 pom.xml，未运行用例。改从 backend 执行上述两项。

Maven 离线 H2 定向 2/2 通过，0 跳过。TripAdmissionTest.configuredStopWithoutActivationBlocksBothDraftPathsAndKeepsReceipts 验证无激活行停用、异商家隔离、档案与账号草稿拒写、历史回执和同键重试、订单数量不变。MerchantRolloutTest.configuredSwitchAndHistoryIsolation 直接查 V85 已激活行持久化为 READ_ONLY。未接触生产或真实数据。

## #329 普通成单后计价统计 500

95cf/createqa 的 ADMIN-V1-CREATE-QA.md 第 28 行及 .qa/trace 记录普通行程 9095 一行和三行订单分别提交后，GET /api/merchant/multi-drafts/trips/9095/pricing 触发 MerchantPriceRevisions.load:144 No active placement。原查询按已提交草稿选择，普通订单无 V74，不能调用 V79。仅在 MerchantDraftPricing.trip 按订单及草稿匹配 V74 快照，保留权限、原行程、取消过滤及 V79 明细校验。普通订单按原订单读取金额，不生成份额，纯普通行程返回空 orders。无新增迁移或写入。停用时撤回统计读取变更，保留原数据和停用门禁。
直接调用检查发现 MerchantPriceDesk 启用依赖准入和快照，库存和出账按分配目标读取。MerchantPreviewConfirmation.protectedOrder 对多行草稿来源限制预览改单，属于写保护，本次不放宽。仅新增 TripAdmissionTest 真实普通成单一行、三行后 GET 统计和回读金额；因统计选单变化，仅再验 MerchantDraftSubmissionIntegrationTest.tripPricing 的 V74 待价、未知金额、称重、赠送及越权。复用原停用测试。

离线 Maven、Spring H2 和 MockMvc 上述 2/2 通过，零跳过。真实 LEGACY 准入下依次提交一行及三种商品各一件，两次 GET 均 200 且 orders 为空，订单回读分别 100、600 日元，行程两单。既有合成准入的 V74 用例 GET 200，待价 2、缺重 3、赠送 1，五份未知金额均为 null，异商家 403。未重复浏览器流程，未触及生产。
