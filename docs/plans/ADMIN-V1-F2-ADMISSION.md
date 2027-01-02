# F2 自送写入准入

独立本机授权分支 codex-admin-v1-f2-admission，sunshaoxuan/bobuy origin/main 37f6cbc7c1575504a35c399c162f3e83ccc381fe。依据定稿 §6、7、#308 和 #304、#315 只读契约。保留 #306。

* DeliveryWork 仅首次补址、排序、送达、自取、失败在子锁前调用真实 TripAdmission.requireActive。按行程编号锁来源及当前行程，来源仅证明归属，按现有 MerchantWorkScope 以当前行程为准。旧单不因来源迁移获得写权。
* V85 已有父行写锁时复用，仍查商家、状态和许可。无现有锁时保留数据库父锁。无反向依赖、D3/E 适配器、迁移或生产配置变动。仅验证 TripAdmissionTest 的已停来源路径和 F2 多份路径。
* DeliveryWorkTest 合成验证旧行程、停用、撤权、新写拒绝、同号回执与只读历史，复用原本的合送分送、18 户、失效复核用例。MerchantStockOrdersTest.deliveryOutcome 直接调用自送，适配真实 V85 许可后仅验证该参数化方法。
* 停用沿用 V85 stop 或撤销行程许可，保留回执及事实，禁止回退到无准入写入。PM 独占 CI、合并和发布。

首轮 DeliveryWorkTest 5/5、TripAdmissionTest#stoppedSourceCannotFeedDifferentActiveTrip 1/1 通过。MerchantStockOrdersTest#deliveryOutcome 的 3 个输入在 add → stock.receive → TripAdmission.requireCustody 因 #308 独立库存商家默认空而拒绝，尚未执行 F2。沿用 MerchantStockTest 测试属性，仅在该合成测试类添加 1000 库存许可，重跑该参数化方法。#316 未合入，其同一测试类另有 SyntheticPermit permit 字段，集成须保留一份。

复测 MerchantStockOrdersTest#deliveryOutcome 3/3 通过。共 9 个不同用例通过。命令为 backend 目录下 Maven 3.9.9 执行 mvn -B '-Dtest=DeliveryWorkTest,MerchantStockOrdersTest#deliveryOutcome,TripAdmissionTest#stoppedSourceCannotFeedDifferentActiveTrip' test，补齐测试许可后只运行 mvn -B '-Dtest=MerchantStockOrdersTest#deliveryOutcome' test。H2 PostgreSQL 兼容模式、真实 V85 激活停用及 MerchantOperations，合成名单许可，D3 证据与外部准入模拟。未测真实 PostgreSQL 并发与锁等待，未合并其他候选或执行生产操作。

#304 逐份调用和 #315 资格检查沿用 requireActive(long)。仅当当前事务持有对应 JPA PESSIMISTIC_WRITE 时省略重复 FOR UPDATE，仍读取数据库归属、开放状态、有效许可和 ACTIVE。DeliveryLedger 未增加依赖，历史和同号回执只读路径仍按原商家校验。
