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

`GET /docs` 只表示 Mem0 实例存活，不等同于 Bobuy 私有转发或授权健康。应用日志不得记录消息正文、过滤后的偏好、请求体或 `X-API-Key`。读超时 1.5 秒、写超时 10 秒、租约 worker、三次退避、五分钟熔断、指标告警和删除恢复尚未接线；因此本候选不得部署。
