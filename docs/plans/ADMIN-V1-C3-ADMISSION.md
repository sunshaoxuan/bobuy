# C3 按行程准入

用户授权本地独立工作树 545f，sunshaoxuan/bobuy origin/main 42b45b0c29a10b430331e25a71774f3701f6dca8，codex-admin-v1-c3-admission。按设计 §3、4、6、7 和发布技能。PM 独占 CI、合并、生产。仅 V85、后端准入与直接旧写保护，不修改 MerchantDraftSubmission、MerchantPurchases、前端、钱包或历史数据。

* V85 每趟一行，缺行走旧流程。单独注入合成许可，仅测试提供。商家与行程锁内复核，只有空的已发布新行程可切换。只读列出订单、行、已购数量、小票及审核、收款和分账证据，异常行和混合证据隔离，禁止相加、回填和自动导入。验证迁移重放、跨商家、历史拒绝、重复切换。
* B2 PieceAdmission 和 D1 Admission 共用判定，保留真实草稿、下单、确认、实购和分配校验。检验默认拒绝、合成准入及停用只读、原回执读取。D2/D3/E/F 需在业务事务中先锁行程复核准入，再核各自来源及版本。V79 经 V74、V72 外键保护，验证待价修订不能绕过旧写。
* 按行程封锁旧新增、改派目标、订单和采购对账，覆盖商城后端下单、旧小票、分账及取消。确认仅活跃时可写，停用拦截订单锁下新写及行程修改。验证旧单不受其他行程影响、同趟禁止混写、停用不退回旧流程。
* 仅运行本批合成集成用例和直接依赖的默认关闭用例，不开生产。停用在原行程锁内持久化只读，撤销许可同样只读。保留记录、快照与回执，已有转换行程不可回退到缺少保护的应用。

D1 allocate 只对目标调用 Admission，lockStock 可选同商家其他批次。失效输入为 A 停用后 B 用 A 的空闲件。仅保护目标不足。沿用 MerchantOperations 首次执行分支，在 D1 Change 的实物来源跨趟时按 ID 锁定来源和目标，避免动 D1 内部及回执重放。补一个停用来源跨趟拒绝用例及 D1 原有跨趟用例。

首轮 Maven 离线 -Dtest=TripAdmissionTest,LegacyPricingGuardIntegrationTest#pendingRevisionWithoutTripConversionStillBlocksLegacyPayment,MerchantPurchasesTest#noTripPackagesAndIsolation 共 6 项通过。检查发现仅有 V66 草稿无订单时原核对会误判空行程，且已停用空行程的 review.eligible 可能仍为 true。将 V66 旧草稿及 V85 原状态纳入核对，补一例验证这两个边界，复测直接依赖空行程准入和历史隔离的两例。其余不变。

## 交付

补测 TripAdmissionTest 的 oldDraftAndStoppedEmptyTripCannotConvert、mixedHistoryIsReadOnlyAndNeverSummed、realSubmissionAllocationStopAndReplay，3/3 通过。两批共 7 个不同用例通过。H2 PostgreSQL 模式先在独立内存库替换空的 Hibernate 测试表，实际执行并重复应用 V85。覆盖默认拒绝、跨商家、许可撤销、历史订单及审核票不相加、旧草稿、B2/D1 真实提交确认采购分配、旧写拒绝、停用重放和跨趟来源、V79 待价关联拒绝旧收款与冻结。D1 既有用例使用模拟准入验证无行程及权限隔离，实际新门对空行程关闭。

TripAdmission.review 用于授权只读核对，eligible 表示历史条件，仍需 SyntheticPermit。activate 和 stop 仅包内调用，未注册生产许可。后续服务在原写事务按编号排序调用 TripAdmission.requireActive(tripId)，再查订单行、版本、冻结与动作权限。B2、D1 的原签名不变。读取和同号查回执不需要重新放行。

未实测 PostgreSQL 并发及生产。基线迁移截至 V79，PM 排序 V80 至 V84 和 V85，避免较低版本后到。无历史导入、无二期功能。商城只增加后端下单旧写检查，未改前端。未逐项执行商城、改派、物流、费用、付款和分账历史样本。PM 负责 CI 及发布。
