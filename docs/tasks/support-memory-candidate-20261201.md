# 站内客服消息与 Mem0 用户偏好候选（云端边界）

本轮精确基础：`c9877d68c864764a8121cf30823877bd626644d7`。云端候选不访问 CCNODE2、不注入真实密钥、不部署、不合并 main；只允许合成数据和模拟 Mem0。

## 本批范围与最小验证

* V61 添加买家唯一主会话、文本/订单引用消息、双方独立未读游标与计数，以及只保存消息引用和稳定批次键的持久 outbox。验证：Flyway SQL 静态契约及后端定点测试。
* 增加可复用 `MemoryService`、Mem0 HTTP 契约及出站最小化过滤。验证：过滤器单元测试、编译。
* 配置只从服务端环境读取，示例只含无效域名和占位密钥。验证：前端源码中不存在 Mem0 地址/密钥。

功能与美观同时验收，须符合 `docs/ui-ux-guidelines.md` 第 8 节。此提交没有挂载 UI，双视口浏览器截图、实际页面交互、真实 PostgreSQL 竞态、完整消息 API/outbox worker/清空注销闭环仍是候选缺项，不能声称八项验收完成。

## 数据与回退

V61 仅新增表和索引，旧应用不会读写这些表，既有 `bb_chat_message` 历史聊天继续工作。应用回退到基线无需回退 schema；保留新表最安全。如必须删除且已确认无新应用写入，逆序删除 `bb_memory_audit`、`bb_memory_user_control`、`bb_memory_write_attempt`、`bb_memory_outbox`、`bb_support_message`、`bb_support_conversation`。禁止用旧数据库快照覆盖恢复写入。

合成夹具统一使用买家 `bobuy_test_memory_a` / `bobuy_test_memory_b` 与唯一批次前缀 `synthetic_mem0_20261201_`；限定清理由本地 PM 在隔离数据库按此前缀和两个明确测试用户 ID 执行，不按时间范围或模糊条件删除，禁止真实订单测试写入。

## 运维边界

`GET /docs` 只表示 Mem0 实例存活，不等同于 Bobuy 私有转发或授权健康。应用日志不得记录消息正文、过滤后的偏好、请求体或 `X-API-Key`。读超时 1.5 秒、写超时 10 秒、租约 worker、三次退避、五分钟熔断和删除恢复已接线。同步 POST 的客户端超时不会取消服务端执行且没有已知服务端上界，所以每次发送前都持久化 `UNKNOWN` 尝试；只有同一次调用正常返回才变为 `CONFIRMED`。任何历史 `UNKNOWN` 都令用户保持读隐藏、写冻结的 `VERIFY_PENDING`，按至多一小时的确定性退避继续 DELETE 后严格 GET 补偿，不能由响应次数推断完成。指标告警与真实 PostgreSQL/Mem0 验收仍由本地 PM 完成，因此本候选不得部署。

## 后端可运行接口约定（下一云端前端接入）

所有接口沿用现有 Bearer/cookie 认证和 `ApiResponse` 包装。买家只能访问自己的唯一主会话；`AGENT` 可处理客服收件箱；记忆管理员操作另要求 `PLATFORM_ADMIN`。消息写入必须走 REST，STOMP 仅订阅 `/topic/support/{conversationId}`，事件只有 `type`、`conversationId`、`messageId`/`throughId`，断线后用 `afterId` 补取正文。

* `GET /api/support/me`：取得或创建当前买家的唯一会话。
* `GET /api/support/conversations?search=`：客服按买家 ID/用户名、订单 ID/业务号搜索，按最后活动倒序。
* `GET /api/support/conversations/{id}?afterId=`：最多 100 条增量消息，并返回 `cursor`/`hasMore`；订单卡只含 ID、业务号、状态、金额、币种。
* `POST /api/support/conversations/{id}/messages`：`{"text":"...","orderId":123}`；订单可省略，存在时服务端核验归属。
* `POST /api/support/conversations/{id}/read`：`{"throughId":456}`，事务内单调推进本方游标并重算未读。
* `GET /api/support/conversations/{id}/memories?query=`：仅客服且限该会话买家。
* `GET /api/memories/me`、`DELETE /api/memories/me`：本人列表与清空；清空 body 为 `{"confirmation":"当前用户名"}`，成功受理返回 `PENDING`。隔离或核验期间列表固定为空。
* `GET /api/memories/me/deletion-status`：从当前身份返回 `ACTIVE`、`DELETE_PENDING`、`DELETE_RETRY`、`DELETED` 或禁用时的有限结果 `UNAVAILABLE`，不接受 buyerId 参数。
* `DELETE /api/memories/me/account`：相同二次确认，先隔离/清空记忆，远端确认空后禁用账号并撤销 refresh 会话；订单等交易记录保留。
* `GET|DELETE /api/memories/admin/buyers/{buyerId}`：独立管理员查删并审计；删除确认文字为 `DELETE {buyerId}`。

Mem0 默认明确禁用；仅服务端同时设置 `MEM0_ENABLED=true`、`MEM0_BASE_URL`、`MEM0_API_KEY` 后启用。禁用时删除请求同步返回 `UNAVAILABLE`，不会制造永久队列。读超时 1.5 秒、写超时 10 秒；outbox 的条数和静默窗口分别读取 `MEM0_WRITE_BATCH_SIZE`（默认 10）和 `MEM0_WRITE_BATCH_WINDOW_MIN`（默认 30），每条新消息会把静默到期时间后移。一次初始尝试加三次持久退避后单批进入 `FAILED`，五分钟熔断只暂停认领、不丢任务。删除先提升用户 generation，只取消尚未发出的任务；已认领写入保留 token 并须先结束，网络调用期间不持有数据库锁。普通清空完成后解除写隔离，后续消息可重新积累；账户注销标志采用单调 OR，不能被普通清空覆盖。

实时事件通过既有 `ChatRealtimePublisher` 的 Redis/local 路径，并注册在事务提交成功后发布；core 不装配 WebSocket broker，因此 compose 明确让 core 发布 Redis、让 `im-service` 订阅并推送 WebSocket。Redis 没有消费者且本地 broker 不存在时会显式失败，不能静默丢提醒。应用属性的通用默认仍为 `BOBBUY_CHAT_REDIS_PUBSUB_ENABLED=false`，compose 中这两个实际角色默认启用。Mem0 环境变量只注入 `core-service`，它是唯一 outbox/删除 worker；`im-service` 明确 `MEM0_ENABLED=false`。PM 必须提供容器网络可达的 `MEM0_BASE_URL` 和真实密钥；宿主机 `127.0.0.1:18888` 不能作为容器内部地址，本仓库不猜测转发拓扑。本轮没有新增前端 DTO 必填字段；新增的唯一接口为上述 deletion-status。

## 本轮验证边界

云端环境 Maven Central 返回 403，因此实际 Java 17 编译、模块启动和定点测试未能在此环境完成；403 不是 PASS。新增离线可读契约测试覆盖未知尝试先于发送、证据不被取消、注销标志单调 OR、每用户唯一删除认领以及 schema；HTTP 模拟测试覆盖统一 `bobuy_{id}` / `user_id` 命名空间、正常 DELETE 后 GET 空闭环、非空和格式错误拒绝确认；认证单测覆盖禁用后旧 access token 被拒绝。真实 PostgreSQL 的慢写晚于首次删除、并发租约/认领、A/B 数据归属、父对话订单归属、已读重放与购买者范围、30 分钟/十条触发、四次尝试、断路器/回退、注销 refresh 会话以及历史聊天回归仍须由本地 PM 在隔离栈执行。本候选不得据此声称这些项目已通过，也不得部署。

## 前端发布阻塞修复（2026-12-01）

本批授权仅限 `frontend`：修复客服工作台画像跨会话晚响应、消息分页/重连/发送/已读竞态，完善本人记忆清空状态闭环，增加仅 `PLATFORM_ADMIN` 可见的按买家 ID 查删页面，并为登录买家顶栏及客服列表保留有界未读刷新。订单入口仅接受正安全整数，订单金额对无效币种安全降级；保留本文既有接口和 `GET /api/memories/me/deletion-status`。不修改后端、数据库、部署或生产配置。

最小验证集合：受影响的 `SupportThread` 与 `SupportWorkspace` Vitest 定点用例、前端 TypeScript、四语资源一致性检查；UI 仅检查客服/记忆管理改动区域的 390×844 与 1280×800 视口。浏览器检查若本机 Chromium 可用，则使用合成 API，不访问真实客户或生产；否则明确记录浏览器二进制缺失，不把自动测试等同截图。

功能与美观同时验收，须符合 `docs/ui-ux-guidelines.md`：
- 功能按本 issue 需求逐条通过，不改变未授权行为。
- 视觉与所在页面现有 UI 一致：复用已有 token 与组件，禁止原生未样式化控件，新控件与相邻控件齐高、同圆角档、间距统一。
- 具备默认 / hover / focus-visible / 选中或激活态；触控目标 ≥ 44px；键盘可操作；有可见标签或 aria-label；对比度足够。
- 四语文案（含较长的 en-US / ja-JP）在窄屏不溢出、不重叠。
- PR 附 390px 与 1280px 的改动区域截图（含关键状态）。Playwright 可用则用现有脚本或一次性检查生成。
- 主移动断点 767px 及 390px 下布局正常换行，无横向溢出。
- 只运行与本次改动相关的最小测试；PR checks 通过。
