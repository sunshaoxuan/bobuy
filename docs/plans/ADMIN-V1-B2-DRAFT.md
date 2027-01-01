# B2 多行草稿

用户授权本地独立后端开发，基线 sunshaoxuan/bobuy main a9582e18，设计 §1、3.1、5 的 #2 #4、6、7。PM 独占跟踪、合并和生产验收，#274 V72 须先合入。开始时 A3 CD 53163741834 进行中，生产版本由 PM 核实。

* V66 旧草稿 trip_id 必填，V73 新建独立草稿聚合，客户复合外键，行与原文以同版本 JSON 一起读写。验证重复迁移、无行程三行恢复、稳定 ID、旧列表隔离。
* K 核验客户、可选行程和冻结，按商家批量核验商品与币种。验证跨商家、冻结及非法输入。
* A3 同事务保存与留痕作废，仅回执引用，验证重放、异载冲突、回滚、过期版本、状态筛选、与提交互斥。内部提交契约只绑定调用方已持久化的订单。仅运行 MerchantMultiDraftIntegrationTest。
* 不动旧流程、商城、B1 检索或其他迁移，不创建订单。后续接 B1 与 registerDraft。回退停用新增写入口并保留 V73、回执及可读版本，必要时回退兼容应用后前向恢复，禁止清表或用旧快照覆盖新写入。

## 前端契约

基址 `/api/merchant/multi-drafts`。所有写请求带 `X-Operation-Id` UUID，每次新动作换号，网络重试原号原内容。POST 基址示例，profileId 换成已验证的本商家客户，tripId 可省略。客户端为新行和片段生成 UUID，续录沿用，同一片段可关联多行。

```json
{
  "profileId":"437aa280-dcde-4508-a56e-f87e752a1af1",
  "tripId":null,
  "content":{
    "source":"PASTE","currency":"JPY",
    "fragments":[{"fragmentId":"3534a6ce-a47e-49b3-86f2-3e7b60006475","text":"大盒两份"}],
    "lines":[{"draftLineId":"576e9396-273e-44d2-a584-9c06d01726a0",
      "fragmentIds":["3534a6ce-a47e-49b3-86f2-3e7b60006475"],"productId":null,
      "spec":"大盒","quantity":2,"unit":"盒","pricing":"PENDING","unitPrice":null,"match":"UNMATCHED"}]
  }
}
```

* 写成功 data 为 `{draftId,revision,state}`，初版 1。GET 基址可选 profileId、state（默认 DRAFT，可选 VOIDED、SUBMITTED），返回摘要数组。GET /{draftId} 取完整 content、版本、客户、行程、updatedAt、作废信息和 orderId。
* PUT /{draftId} 传 `{"revision":1,"content":...}` 全量替换内容，客户与行程固定。POST /{draftId}/void 传 `{"revision":2,"reason":"重复录入"}`。GET /operations/{create|edit|void}/{操作UUID} 查原回执，再 GET 详情获得当前版本。403 停止重放，409 的 OPERATION_CONFLICT 表示同号不同内容，DRAFT_REVISION、DRAFT_VOIDED、DRAFT_SUBMITTED 要重读。
* source 可取 MANUAL、PASTE、CHAT。lines 和 fragments 可为空数组。数量沿用 1 至 99，MANUAL 传正数单价，PENDING 或 DEFAULT 传 null。MATCHED 必须有商品，UNMATCHED 不带商品，REVIEW 可选商品。待价不填零。
* 后续提交由调用方在 A3 写事务中先调 lockForSubmission(id, revision)，核对片段处置及成单条件，订单 saveAndFlush 后按 #274 registerDraft(orderId, id, Map<Long,String>) 登记整单，值用 draftLineId.toString()，最后 markSubmitted(id, revision, orderId)。重复请求先读回执或已提交关联。未开放提交 HTTP 接口。

## 定向检查

首次运行 service 包未自动发现 api.BobbuyApplication，未执行用例。显式指定启动类，并补充请求头缺失、参数解析失败的局部 400 处理以避免全局异常记录请求内容。仅重跑此类。

第二轮 restoreEditVoidAndReplay 通过。随后三例在 seed() 每次清空商家时触发 profile 外键。仅本测试库禁用重复强制重置，首例仍从空库初始化，复用首例结果，仅重跑 concurrentVoidCannotOverwriteLockedSubmission、invalidLinesAndFrozenTrip、rollbackAndEmptyDraft。

第三轮冻结、非法行、事务回滚与空草稿通过。并发用例的合成订单夹具缺少 OrderHeader 手工主键，未进入竞争段。补充独立库夹具 ID，仅重跑 concurrentVoidCannotOverwriteLockedSubmission。

2027-01-02 01:15 JST，第四轮并发用例 PASS，Surefire 1/1，19.08 秒。backend 使用 Maven 3.9.9 `mvn -o -B -ntp -Dtest=MerchantMultiDraftIntegrationTest test`，补跑用 #方法名 选择。累计四例分批通过，覆盖 V73 重复应用、三行及共享片段回读、无行程、旧列表隔离、同号重试与异载冲突、跨商家拒绝、冻结、版本、空草稿、作废审计、事务回滚、提交与作废互斥。仅 H2 PostgreSQL 模式，未实测 PostgreSQL 锁等待、V72 组合升级、生产或真实成单。
