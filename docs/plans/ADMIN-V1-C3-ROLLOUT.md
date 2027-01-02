# C3 受控启停和无行程库存

用户批准本地开发，独立工作树 c3-rollout，sunshaoxuan/bobuy origin/main 5c429c765338ac487a442417b55f3d48a8b0f86c，分支 codex-admin-v1-c3-rollout。遵循发布技能与定稿 §3、4、6、7。仅后端配置、V85 准入及共用操作事务内的首次写判断，不改候选写方、商城界面、钱包或生产。PM 负责 CI 合并发布。

* D1 buy 在锁前调用 Admission，allocate 复用该签名。无行程库存只允许显式商家，分配另核订单行程。D4 registerCustody 未调用 Admission，在 MerchantOperations 回执重放之后拦截首次接收入库与改归属，存量件按真实来源核验，不能借库存权限写行程。验证真实 D1 买入、D4 独立入库、请购转留货、跨商家与停用重放。
* 服务端按商家及行程精确配对，启动时处理明确启停列表，默认空。沿用 V85 行程锁、历史核对、不可逆停用，提供只读状态，不新增授权页面或 HTTP 写接口。验证配置拒绝、空行程切换、有历史隔离、停用不退旧、无行程权限不准许订单或行程。
* 仅运行新增定向集成用例、直接受影响的 D4 接收和 V85 兼容用例。停用移除商家库存配置，指定行程加入停用列表后重启。保留全部原始记录与操作回执，禁止删除 V85。

V82 新小票也可单独关联行程，补入历史核对。原 TripAdmissionTest 需引入对应迁移。D4 已有集成夹具仅给合成商家 1000 配库存权限，保留原断言。验证范围为 MerchantRolloutTest、TripAdmissionTest 的默认关闭和真实成单停用、MerchantStockTest 的 HTTP 接收改归属和现货回滚。

首轮 8 项中两项原 D4、两项原 V85 和非法配置通过。三项新增用例的商品未配置 box 销售单位触发 PURCHASE_BASIS，小票缺 currency 与 paid 触发 H2 23502，补齐后仅复测失败用例。启动时不存在的配置目标原日志误报 READ_ONLY，改为 UNMATCHED。D4 Move 通过 moveStock 直接分配，无法复用 D1 Change 的操作分支。补同一来源检查，验证已停用来源拒绝及原 D4 重复分配释放用例。

## 部署交接

三个后端 Spring 属性均默认空，使用逗号分隔十进制正整数或商家与行程的精确配对，禁止通配和同一配对同时启停。以下仅为合成示例，仓库无生产配置。

```properties
bobbuy.rollout.stock-merchants=1000
bobbuy.rollout.active-trips=1000:9001
bobbuy.rollout.stop-trips=1000:9004
```

应用启动时先停后启，每趟独立锁事务。日志 Trip rollout 的 UNMATCHED 表示商家行程不存在或不匹配，LEGACY 表示未转换，ACTIVE 表示已启用，READ_ONLY 表示已转换但不可写。仅显式配对且通过历史核对才首次写入 V85。已有历史不导入，不会改原单。合成库存授权不创建行程，不能代替行程准入。

临时撤销时从所有实例移除对应配置并更新实例，已转换行程即使 V85 仍为 ACTIVE 也按只读处理。持久停用时移出 active-trips 并加入 stop-trips，重启执行后 V85 变为 READ_ONLY，重配启用也不恢复。库存权限仅随部署配置生效，滚动更新中未更新实例仍用旧名单，需在切流时隔离。既有库存与回执保留可查。回退时保留本批写保护，旧版本中 D4 registerCustody 可绕过该配置。

## 服务端接口

* TripAdmission.standaloneStockAllowed() 只返回当前已认证商家的独立库存权限。D1 buy 空行程由专用采购准入调用，D4 receive 和 assign 在首次执行时校验，来源有行程的现货额外检查每个来源。无行程权限不用于 B2、分配或出账。
* TripAdmission.review(tripId) 读取已存模式及历史核对，effectiveMode(tripId) 返回当前商家实际模式，均无写入。D2、D3、E、F 在新写事务取子锁前按行程编号升序调用 requireActive(tripId)，再复核具体商家归属、版本、金额、复核及冻结。保留各自准入和证据依赖，本批未注册这些候选模块的写权限。只读回执继续走原授权。

## 实测

backend Maven 3.9.9 离线 -Dtest 定向两批。第二批补测 MerchantRolloutTest 三项失败夹具及 MerchantStockTest#repeatedAllocationAndProtectedRelease、TripAdmissionTest#stoppedSourceCannotFeedDifferentActiveTrip，5/5 通过。累计 10 个不同用例通过。H2 PostgreSQL 模式，真实 D1 买入、D4 HTTP 入库与改归属、独立囤货、请购落实、库存释放、跨商家和无行程订单拒绝。配置启停在隔离库实调启动处理器，验证历史旧订单及 V82 单独小票均保留 LEGACY、空行程 ACTIVE、停用 READ_ONLY、未匹配 UNMATCHED。库存撤权通过 Spy 改变配置返回值，真实服务同号重放未增加批次。未实测 PostgreSQL 并发、多实例重启、其他候选写方或生产。
