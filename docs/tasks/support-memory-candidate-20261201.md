# 站内客服消息与 Mem0 用户偏好候选（云端边界）

基线：`63de59740b709e574fdcbb8964ce336d767bca3e`。云端候选不访问 CCNODE2、不注入真实密钥、不部署、不合并 main；只允许合成数据和模拟 Mem0。

## 本批范围与最小验证

* V61 添加买家唯一主会话、文本/订单引用消息、双方独立未读游标与计数，以及只保存消息引用和稳定批次键的持久 outbox。验证：Flyway SQL 静态契约及后端定点测试。
* 增加可复用 `MemoryService`、Mem0 HTTP 契约及出站最小化过滤。验证：过滤器单元测试、编译。
* 配置只从服务端环境读取，示例只含无效域名和占位密钥。验证：前端源码中不存在 Mem0 地址/密钥。

功能与美观同时验收，须符合 `docs/ui-ux-guidelines.md` 第 8 节。此提交没有挂载 UI，双视口浏览器截图、实际页面交互、真实 PostgreSQL 竞态、完整消息 API/outbox worker/清空注销闭环仍是候选缺项，不能声称八项验收完成。

## 数据与回退

V61 仅新增表和索引，旧应用不会读写这些表，既有 `bb_chat_message` 历史聊天继续工作。应用回退到基线无需回退 schema；保留新表最安全。如必须删除且已确认无新应用写入，逆序删除 `bb_memory_audit`、`bb_memory_user_control`、`bb_memory_outbox`、`bb_support_message`、`bb_support_conversation`。禁止用旧数据库快照覆盖恢复写入。

合成夹具统一使用买家 `bobuy_test_memory_a` / `bobuy_test_memory_b` 与唯一批次前缀 `synthetic_mem0_20261201_`；限定清理由本地 PM 在隔离数据库按此前缀和两个明确测试用户 ID 执行，不按时间范围或模糊条件删除，禁止真实订单测试写入。

## 运维边界

`GET /docs` 只表示 Mem0 实例存活，不等同于 Bobuy 私有转发或授权健康。应用日志不得记录消息正文、过滤后的偏好、请求体或 `X-API-Key`。读超时 1.5 秒、写超时 10 秒、租约 worker、三次退避、五分钟熔断和删除恢复已接线；指标告警与真实 PostgreSQL/Mem0 验收仍由本地 PM 完成，因此本候选不得部署。

## 后端可运行接口约定（下一云端前端接入）

所有接口沿用现有 Bearer/cookie 认证和 `ApiResponse` 包装。买家只能访问自己的唯一主会话；`AGENT` 可处理客服收件箱；记忆管理员操作另要求 `PLATFORM_ADMIN`。消息写入必须走 REST，STOMP 仅订阅 `/topic/support/{conversationId}`，事件只有 `type`、`conversationId`、`messageId`/`throughId`，断线后用 `afterId` 补取正文。

* `GET /api/support/me`：取得或创建当前买家的唯一会话。
* `GET /api/support/conversations?search=`：客服按买家 ID/用户名、订单 ID/业务号搜索，按最后活动倒序。
* `GET /api/support/conversations/{id}?afterId=`：最多 100 条增量消息，并返回 `cursor`/`hasMore`；订单卡只含 ID、业务号、状态、金额、币种。
* `POST /api/support/conversations/{id}/messages`：`{"text":"...","orderId":123}`；订单可省略，存在时服务端核验归属。
* `POST /api/support/conversations/{id}/read`：`{"throughId":456}`，事务内单调推进本方游标并重算未读。
* `GET /api/support/conversations/{id}/memories?query=`：仅客服且限该会话买家。
* `GET /api/memories/me`、`DELETE /api/memories/me`：本人列表与清空；清空 body 为 `{"confirmation":"当前用户名"}`，成功受理返回 `PENDING`。
* `DELETE /api/memories/me/account`：相同二次确认，先隔离/清空记忆，远端确认空后禁用账号并撤销 refresh 会话；订单等交易记录保留。
* `GET|DELETE /api/memories/admin/buyers/{buyerId}`：独立管理员查删并审计；删除确认文字为 `DELETE {buyerId}`。

Mem0 默认明确禁用；仅服务端同时设置 `MEM0_ENABLED=true`、`MEM0_BASE_URL`、`MEM0_API_KEY` 后启用。读超时 1.5 秒、写超时 10 秒；outbox 每会话稳定游标最多 10 条或静默 30 分钟，租约崩溃恢复、三次指数退避与五分钟熔断均保留任务。删除先提升账号 generation 并取消待处理/租约任务，网络调用期间不持有数据库锁。
