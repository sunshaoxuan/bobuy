# B2 整单提交

用户授权独立本地后端分支 codex-admin-v1-b2-submit，sunshaoxuan/bobuy main 94bdaf65，设计 §1、3.1、4、6、7。只读参考 #278 b53990e9 的 ADMIN-V1-C2-PRICE.md，未合入候选。开始时 #275 CD 53169177504 进行中，生产核实、CI 与合并由 PM 独占。

* 新增提交与查回执，A3 事务包住版本锁、K 行程归属冻结、客户验证、B1 商品校验、NEW 创建、V72 整单映射和 V73 状态变更。验证三行同货不合并、断线同号及换号、失效版本、作废竞争和失败回滚。
* V74 仅增加不可变行计价快照和未引用片段的明确处置原因，原文沿用冻结草稿。验证迁移重复执行、来源、手价保护、待价拒绝、规格单位币种和片段完整性。
* 旧 double 单价无法表达待价，旧写入依赖真实行程，C3/D/E 未就绪。服务端无生产准入实现，仅测试库注入指定合成范围的按件准入。验证关闭、无行程、跨商家、冻结和商品失效。排除商城、实际客户写入、前端、C2 计算与其他迁移。只运行 MerchantDraftSubmissionIntegrationTest。
* 回退保持写入关闭并保留草稿、回执、行来源和快照。遇已写订单保留兼容读写保护并前向修复，不清表、不恢复旧快照。

## 前端接口

POST `/api/merchant/multi-drafts/{draftId}/submit`，头 `X-Operation-Id: 0fc891e6-f32e-445d-83d7-a1cab5a14291`，JSON 仅传提交前版本及未引用片段的原因。全部片段已关联时省略 ignoredFragments。一个片段可关联多行。原因必须与未引用片段集合完全对应，非空且不超过 500 字符。

```json
{"revision":1,"ignoredFragments":{"dc19d24f-c8b5-4dc0-ac36-bbc3dedf0899":"仅问候，无商品需求"}}
```

GET `/api/merchant/multi-drafts/operations/submit/0fc891e6-f32e-445d-83d7-a1cab5a14291`，返回与成功提交相同的 data。以下是单行合成示例，lineIds 的键为草稿行 UUID，值为订单行 ID。

```json
{"draftId":"38c16523-8204-438e-986f-b2d0700ba169","revision":2,"orderId":81001,"businessId":"multi-38c16523-8204-438e-986f-b2d0700ba169","lineIds":{"887b8d76-e83a-4389-a94e-00084813d347":81002},"nextActions":["CONFIRM_ORDER"]}
```

断线查回执，404 可原号原请求重试，403 停止。不同号重交同一提交前版本和相同处置原因返回原结果。409 OPERATION_CONFLICT 表示操作内容变化，DRAFT_REVISION、DRAFT_VOIDED 要重新读取草稿，DRAFT_FRAGMENT_REQUIRED 需补录或明确原因。NEW 仅待确认，回执待办代表提交时状态。

## 准入及交接

* 生产无 PieceAdmission 实现，无配置和客户端开关，正常有行程请求返回 409 DRAFT_SUBMISSION_DISABLED。无行程返回 409 DRAFT_TRIP_REQUIRED。归属、版本、冻结仍先检查。无行程后续需接订单自身归属、编辑、支付、收款和冻结保护，不能造行程或直接绕开旧写入。
* 合成准入只覆盖真实行程下的商家客户档案、已匹配的可用商品、JPY 按件、非空规格与目录一致、销售单位及币种一致。关联账号必须通过旧客户验证。缺价或 PENDING 返回 DRAFT_PRICE_PENDING，未匹配返回 DRAFT_UNMATCHED，规格单位不符返回 DRAFT_BASIS_MISMATCH。待价、按重、零价赠送和其他币种不开放。C3/D/E 就绪后仍需服务端核验具体商家、新行程、商品计价方式和手改授权。
* V74 的 bb_draft_order_snapshot 用 (order_id,line_id) 关联 V72，draft_id 与 draft_line_id 对应冻结的 V73 原文和片段引用。C2 Basis 读 currency、spec、sale_unit、price_mode，quantity 为件数。B 的 Rate 只读 snapshot_rate 与 quote_ref，缺失保持 null，人工 Manual 单独读 manual_rate，引用用订单行快照主键，actor_id 和 captured_at 供追溯。不得从后来的商品价重建 B。旧行 spec 保留销售单位兼容语义。未关联片段处置存 bb_draft_fragment_disposition。无 C2 重复建表或对候选分支的编译依赖。

## 验证记录

首轮 5 例中 4 例通过，missingEvidenceAndProductChanges 更新已分离的商品夹具时沿用旧版本触发乐观锁，改为读取最新实体再停用。首次测试只覆盖串行重交，尚缺异号同时提交和关联客户失效的证据。仅补跑该失败方法及这两个新增方法。

2027-01-02 01:59 JST，backend Maven 3.9.9 执行 `mvn -o -B -ntp -Dtest=MerchantDraftSubmissionIntegrationTest test`，补跑选择器 `#missingEvidenceAndProductChanges+linkedAccountMustRemainApproved+differentKeysRace` 3/3 通过，Surefire 43.41 秒。合计七例分批通过。三行同商品保留不同 ID，手价 1200、下单价 980，总额 6100。快照约束故障后订单、引用、回执均回滚，原号可重试。异号竞态返回同单，仅三条快照。合成 H2 PostgreSQL 模式，未验证实际 PostgreSQL 锁、生产或 C2 运行时组合。

## PM 回派的共享 CI 阻塞

PM 提供三份独立失败日志，#280 CI 53169772952、#279 和 #281 均为 ChatServiceTest 三例在 setUp 第 41 行 deleteAll 时 H2 缺少 BB_CHAT_MESSAGE。授权仅核对 Spring 上下文与 H2 生命周期，参照 #268 最小隔离测试数据库，保留原断言及生产配置。仅验证这三个失败场景，推回 #280，PM 统一跟踪 CI。

已逐份读取 [#279](https://github.com/sunshaoxuan/bobuy/actions/runs/53169740633/job/164649025220)、[#280](https://github.com/sunshaoxuan/bobuy/actions/runs/53169772952/job/164649184453)、[#281](https://github.com/sunshaoxuan/bobuy/actions/runs/53169989954/job/164649787553)，各有三处相同 setUp:41。#280 早期 JSONB 建表警告属于 AiSystemSettingsRepositoryTest，聊天上下文启动后直接报 42102。测试配置第 1、5 行共享 mem:bobbuy 与 create-drop，ChatServiceTest 的 MockBean 和 test profile 产生独立上下文。为验证 #268 同类关闭影响，单跑聊天无法触发前一上下文退出，仅用共用同名库的 PasswordResetDisabledStartupTest 单个启动方法作为前置上下文，不验证其他业务。按反向字母顺序及本次进程缓存容量 1 触发淘汰，若复现，仅修改聊天测试库名后同条件验证。

修改前本机前置启动 1/1 通过，聊天 3/3 均复现 setUp:41 缺 BB_CHAT_MESSAGE，H2 报库为空。CI 具体淘汰的上下文无法从日志确定。仅将 ChatServiceTest 改用独立 mem:chat_service_test，保留原模式、生命周期、断言和生产配置。按原输入仅重跑上述淘汰场景，回退仅撤销这一处测试 URL。

修改后 backend 执行相同命令 `mvn -o -B -ntp -Dtest=PasswordResetDisabledStartupTest,ChatServiceTest -Dsurefire.runOrder=reversealphabetical -Dspring.test.context.cache.maxSize=1 test`，启动 1/1、聊天 3/3 通过，失败、错误、跳过均为 0。未重跑 B2 或全库。新 CI 由 PM 跟踪，合入后供 #279、#281 同步。
