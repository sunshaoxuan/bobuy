# 商家默认运费批量接口

本地授权范围为 codex-freight-batch-api，基线 227b1370。仅实现 /api/fees/freight 按都道府县读取全部三级区域、管理员按预期版本批量更新本店市区默认运费及定向测试。复用现有表，集合查询，保留未设与零元差异。不改客户约定、计费、商城、生产或数据库结构。只提交本地，PM 统一集成发布。停用可回退本批接口提交，已保存的默认规则保留。

最小验收使用合成数据，验证整县读取、几十行一次更新、返回完整列表、未设和零元、商家隔离和越权拒绝。验证非法县区、跨县、重复、非整数与无效金额拒绝，过期版本及并发写冲突返回 INVALID_STATUS 且整批无部分写入。仅运行本接口相关测试。

## 接口与实测

GET /api/fees/freight?prefecture=JP-13 及 PUT /api/fees/freight 返回 ApiResponse.data 的 prefecture 和 rows，每行含 areaCode、version、yen。未设返回 0 版本和 null 金额。PUT 只提交修改行，金额须为非负整日元，版本相符且金额相同则跳过。沿用现有异常映射，冲突为 HTTP 400、errorCode INVALID_STATUS。一次整县查询核对，按区码排序后一次 JDBC 批写，再整县读取。

在 backend 使用 Maven 3.9.9 离线运行 mvn -o -Dtest=FreightBatchTest test，3 项通过，0 失败或跳过。MockMvc、Spring 事务代理和 H2 PostgreSQL 模式配合 V78 表，62 区一次写入 60 行，返回全部 62 行，零元与未设分开。确认客户约定不混入、商家隔离、非管理员写入拒绝及非法参数拒绝。校验后独立连接先写第二区 700 日元，批写冲突后第一区仍未设置，第二区保留 700，旧版本重试未进批写。未连接实际 PostgreSQL、完整登录过滤链、前端或生产。
