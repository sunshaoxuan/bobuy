# E 结算停用保护

本地授权，sunshaoxuan/bobuy 的 codex-admin-v1-e-guard 基线 b3a20b85。按定稿 §6、§7 仅检查已出账追加收款和候选只读准入。先用合成同客两行程账单复现停用后仍能补收，记录候选实际 SQL。若复现，首次正向收款仅从授权账单快照取去重升序行程，在客户锁后逐一锁定并验证 V85。保留关联原流水的退款冲正、授权查询及原操作重放。只读路径仅在观测到写锁时改用无锁准入。无迁移、配置、商城或二期改动，不操作生产或真实数据。停用沿用 V85，保留历史流水，异常时关闭补收入口并前向修复。

最小验证为 StatementEvidenceTest 的两个新增方法，覆盖临时撤权、持久停用、不同位置行程、余额流水不变、原号重放、查询、更正和候选 SQL。仅复验实际失败项，不重跑已通过的出账和汇总测试。PM 负责自动门禁和交付。

基线红例。两行程各一份自取，已补收 100 后临时撤销第二行程许可，再用新操作号补收 100，原 post 未抛异常。H2 query_statistics 在单次 verified 内捕获 `select status,deleted_at from bb_trip where id=? and agent_id=? for update`，来自采购写准入。改由结算资格适配调用 requireActive，候选改用 effectiveMode。复验上述两个失败方法，并在同一用例核对撤权后候选不可用。

修复后在 backend 执行 `mvn -o -B -Dtest=StatementEvidenceTest#candidateReadDoesNotLockTrip+stoppedTripsBlockNewCollectionOnly test`，2/2 通过，31.09 秒。第二行程临时撤权和第一行程持久停用分别阻止新补收，余额版本及唯一流水保持，授权回执查询、原号重放和引用原流水的冲正成功。候选有效时可选，撤权后不可选，观测到行程查询且无 FOR UPDATE。使用隔离 H2 合成数据，未做 PostgreSQL 竞争压测或生产验收。退款沿用与冲正相同的负净额分支，此次仅运行冲正实例。
