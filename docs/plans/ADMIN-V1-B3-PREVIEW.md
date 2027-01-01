# B3 对话录单只读预览

用户授权本机独立开发，sunshaoxuan/bobuy main 5dd74bf5，设计 §1.3、3.2、5、7。起始生产 CD 53165580816 进行中，实际生产版本、门禁、合并及发布由 PM 跟踪。只参考 #275 的 7267b5ac 契约。

* 新增商家预览接口，核验客户、可选行程、指定订单与消息来源。定向验证无车、多车不默认、错行程、客户与商家隔离。
* 复用 AI 和 B1，保留原文及来源键。验证模型失败、同名规格、单位、重复消息和片段。
* 按原版本合成增减换，验证再加两盒、一共两盒、原订二买一改共一及换品。仅执行新增预览测试。
* 不修改草稿、订单、消息、前端、商城或数据库结构。B2 接入另行持久去重及确认。停用时撤下新增接口或回退兼容应用，无数据恢复动作。

首次编译使用 release 17，不支持 List.getFirst/getLast，未执行测试。改为索引取值，收紧模糊指代和同单校验，仅重跑 MerchantPreviewTest。

## 接口与接入边界

商家 POST `/api/merchant/order-preview`，二选一传 text 或 messageIds。下例 ID 均为合成数据。

```json
{"profileId":"437aa280-dcde-4508-a56e-f87e752a1af1","text":"车厘子帮我拿两盒，椰子水也来一份。"}
```

```json
{"profileId":"437aa280-dcde-4508-a56e-f87e752a1af1","tripId":7,"orderId":8,"messageIds":[5,6,6]}
```

* 不指定订单就从空数量开始，币种 JPY，不查购物车。指定订单必须带一致的当前行程（无行程时均为空），校验商家、档案及已有账号关联。按现有授权读取该档案关联账号发出的 bb_chat_message TEXT 私聊、行程或订单消息，发送者为数字或 CUST 前缀。排除平台客服、商家回复和媒体。消息 ID 升序去重。最多 20 条消息、20 个片段、合计 4000 字符。
* data 返回 profileId、tripId、orderId、orderRevision、currency、source、aiAvailable、originals、fragments。originals 保留原文和 sourceKey。键按商家、客户和消息 ID 或已登记的 pasteEventId 生成，fragmentId 按来源键和片段序号生成稳定 UUID。旧版省略事件号时仍按全文生成只读键。需确认时按[粘贴事件契约](ADMIN-V1-B3-CONFIRM.md)先登记，重算沿用事件号，再次独立购买登记新事件。B2 接入需重新校验来源、版本、可编辑状态、价格与库存，在写事务内持久去重，人工确认后才可提交。
* AI 只辅助检索原文中的商品名，数量和单位取原文，模型异常仍可核对。中文逗号、句号、分号、换行等分句。ADD、REMOVE、SET、CANCEL、SWAP 为候选动作，换品需明确新数量和单位。每段返回至多 8 项 B1 candidates，含规格与可选原因。review 非空时不预填，不改变后续基数。复杂口语、指代、规格、重复行、缺单位或已购冲突需核对，不自动发问。
* 例「改共一盒」在原订 2 已购 1 的单行上，片段返回 action SET，quantity 1，unit 盒，changes 中为 `{"productId":"a","lineId":23,"original":2,"purchased":1,"before":2,"after":1,"deltaFromOriginal":-1,"remaining":0}`。before 为前段累计值，差量相对订单原版本。换品同时给出原品清零和新品增加，已购冲突则两边都不应用。预览无写回执，迟到结果不得覆盖手改。

2027-01-02 01:29 JST，在 backend 使用 Maven 3.9.9 `mvn -o -B -ntp -Dtest=MerchantPreviewTest test`，6 项通过，无失败、错误或跳过。H2 PostgreSQL 模式合成消息与档案，模拟订单仓库、K、聊天授权服务、B1 和 AI。覆盖上列范围，未实测外部模型、真实 PostgreSQL、HTTP 安全链或线上数据。无前端及生产操作。

## #276 评审修复

29c05cd9 将「减脂牛奶两盒」误读为减量。仅修正商品名与动作解析边界，指令紧邻数量才可减量，名称和动作冲突待核。增加原有 4 盒普通加购、明确减量、歧义及含动作字的商品名验证。保留上次 6 项记录，解析变化影响已有动作与数量用例，仅运行 MerchantPreviewTest 中涉及解析的方法，复用未变的权限拒绝用例。

2027-01-02 01:41 JST，MerchantPreviewTest 排除 rejectWrongScopeBeforeAi，7/7 通过。原订 4 盒时「减脂牛奶两盒」预览为 6 盒，「减脂牛奶减两盒」为 2 盒。冲突指令及完整名称与指令重叠均返回 INTENT，无差异。目录使用合成候选模拟同一商品的子串命中。git diff --check 通过。
