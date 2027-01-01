# B3 人工确认

PM 授权本机独立工作区，sunshaoxuan/bobuy main 09264199，设计 §1.3、3.2、4、7。基线 CD 53180257478 进行中，PM 跟踪生产和门禁。只读参考 #287、#286、#283，未合入候选。

* V80 排在 V76 至 V79 后。只追加确认、原文、逐片段来源和差异。验证重复应用、消息与片段重放、跨操作号并发及回滚。
* 商家专属确认通过 K、A3 重新读取来源和候选，校验人工确认和版本。新单只建 B2 草稿，验证手改不被重放覆盖、跨客户、候选被改拒绝。
* 已有单复用 TripCustomers.change，限定旧计价、未购、未出账、可编辑。验证实际改量、版本冲突、冻结、原订 2 已买 1 改共 1 时保留实购并待核。C3 保护范围及缺少 D1、C2 证据时不得调用旧写。只运行新增确认测试及受预览复用改动直接影响的方法。
* 不改其他写方、顾客权限、前端或生产数据。停用确认入口，保留 V80 和已写草稿、订单及审计，兼容应用前向修复，禁止清表及旧快照覆盖。

## 商家接口

1. 商家主动发起一次粘贴录入时生成 UUID 作为登记请求头 X-Operation-Id。POST `/api/merchant/order-preview/paste-events`，例如 `{"profileId":"437aa280-dcde-4508-a56e-f87e752a1af1","text":"合成草莓两盒，再加一盒"}`，指定订单时同时带 orderId 和当前 tripId。返回 `data.pasteEventId`。A3 记录商家、客户、行程、订单和原文的摘要，未确认时不保存原文。网络重试沿用登记号，原文或目标变更须主动重新登记。每次独立购买即使同文也用新登记号。
   * POST `/api/merchant/order-preview` 传原登记请求体并加 pasteEventId。刷新、重算、版本冲突和确认重试都保留同一 ID。禁止因 SOURCE_USED 自动换号。旧版不带 ID 的粘贴请求仍支持只读预览，不能直接确认。
   * 真实聊天直接预览，传 profileId、可选目标和 `"messageIds":[5,6]`，不传 text 或 pasteEventId。
2. 展示原话、目标及差异，操作员确认后 POST `/api/merchant/order-preview/confirm`，请求头 X-Operation-Id 为本次 UUID。请求体用 `JSON.stringify({confirmed:true,expected:preview.data})`。不要提交编辑后的商品或数量。服务端按来源重新解析，不在锁内调用 AI。冲突 409 读 code 和 current，重新核对；OPERATION_CONFLICT 表示同号异载。权限、冻结及旧写约束沿用原有拒绝。
3. 成功 data 示例 `{"operationId":"c28adbdc-13d9-4489-88a0-eb38826c79e2","draftId":null,"orderId":8,"revision":12}`。相同操作重试原号原载，GET `/api/merchant/order-preview/operations/{operationId}` 返回 receipt 和 evidence。历史版本不能替代当前版本，草稿手改通过 B2 GET 后带 revision 编辑。
4. 新单从空需求合成，保留全部片段和待价行，未映射原话保留在草稿供手工处理。已有单整批确认，冲突整笔回滚。粘贴按商家、客户和已登记事件去重，消息按商家及消息号去重，片段按原预览稳定 UUID 去重。重复来源不自动解释为独立第二次购买。

V80 直接引用档案与 V73，写入依赖 V71、V72、V74、V75。按 PM 顺序等待 V76、V77、V78、V79 合入，禁止跳号上线。无 C2/D1 适配时，已有新计价单、已关联请购、已购或已出账等仅待核。原订 2 已买 1 改总 1 的待买 0 仅为差异预览，未修改实购、价格或应收。保留 C3 的旧写保护。

首轮 Maven 3.9.9 离线 MerchantPreviewConfirmationTest 和 MerchantPreviewTest#modelCannotOverrideUnitOrQuantity 共 8/8 通过。发现历史读取仅核档案，聊天解绑后需复验消息授权。旧行缺失价格或单位依据时也要待核，重复来源应在调用旧写前识别。补解绑、无价、V73 保护，重跑受确认和历史路径影响的新增集成类。预览模型用例复用。

2027-01-02 03:29 JST，backend 使用 Maven 3.9.9 `mvn -o -B -ntp -Dtest=MerchantPreviewConfirmationTest test`，8/8 通过，另复用预览模型 1 项。合成档案、消息、目录和订单，MockMvc 确认、H2 PostgreSQL 模式重复执行 V80，模拟模型，不含真实 PostgreSQL 并发等待、V76 至 V79 组合升级、真实模型或生产验收。git diff --check 通过。确认使用确定性解析，模型候选与重算不一致时拒绝覆盖，需核对 current 后重新确认。

## #288 粘贴事件修复

1dcfeaa9 按全文永久去重，导致主动再次购买同文也被拦截。限定调整粘贴事件登记、预览与确认来源校验，不动 V80、商品匹配及其他写方。复用 A3，验证跨次同文、同事件重算及并发、篡改来源和候选、旧预览和消息兼容。重跑受输入契约变化影响的 MerchantPreviewConfirmationTest 和 MerchantPreviewTest#noCartAndOffline，复用其他通过记录。

2027-01-02 03:42 JST，backend Maven 3.9.9 离线 `-Dtest=MerchantPreviewConfirmationTest,MerchantPreviewTest#noCartAndOffline`，11/11 通过。含登记 HTTP 契约、相同文字两次独立建稿、同事件同号及异号重放、重算、并发、无登记只读兼容、伪造事件号、篡改原文或目标、商品和版本冲突、真实消息路径去重。沿用合成 H2 环境，未连接生产。git diff --check 通过。
