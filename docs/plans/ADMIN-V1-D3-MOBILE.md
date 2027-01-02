# D3 手机逐份拣货

本机授权，9ec3 独立工作树，sunshaoxuan/bobuy origin/main 8f36c946，codex-admin-v1-d3-mobile。设计 §3 至 7，#9。只改商家拣货、薄 HTTP、V83 的 V79 和 D2 适配。无迁移，无生产准入，不改商城、钱包或二期，不引入其他候选。PM 独占 CI 与发布。

* 定向后端测试验证授权、逐份价格与凭证、复核撤销及 F2/D4 原守卫。沿用 D3 既有领域用例，接入变动仅验证受影响路径。
* 保留共享导航，四语合成行程验证三视角、部分到货、异常、待价、撤销和错误恢复。390、767、1280 实拍与计算样式。停用撤准入并保留历史，已转换行程只读，不回落旧写。
## 商家逐份拣货

复用商家拣货入口与行程选择器。按人、按类、按单品共用三等列按钮，aria-pressed 表示当前分组。每行显示待购及缺货，每份显示克重、核票、复核和配送资格，异常包件提供重新复核与撤销。选择器和操作按钮至少 44px 高、8px 圆角，窄屏操作组换行。[四语实拍及计算样式](../reports/evidence/d3-mobile/)

## 8. 标准验收条款（每个相关 issue 必须附上）
```text
功能与美观同时验收，须符合 docs/ui-ux-guidelines.md：
- 功能按本 issue 需求逐条通过，不改变未授权行为。
- 视觉与所在页面现有 UI 一致：复用已有 token 与组件，禁止原生未样式化控件，新控件与相邻控件齐高、同圆角档、间距统一。
- 具备默认 / hover / focus-visible / 选中或激活态；触控目标 ≥ 44px；键盘可操作；有可见标签或 aria-label；对比度足够。
- 四语文案（含较长的 en-US / ja-JP）在窄屏不溢出、不重叠。
- PR 附 390px 与 1280px 的改动区域截图（含关键状态）。Playwright 可用则用现有脚本或一次性检查生成。
- 主移动断点 767px 及 390px 下布局正常换行，无横向溢出。
- 只运行与本次改动相关的最小测试；PR checks 通过。
```

浏览器默认的 Chromium 1217 未安装，尚未启动页面。指定已安装的 1255，仅继续该页面检查。

首轮 Chromium 四语及双视口单份复核、切换、撤销、409 刷新已通过。实拍发现原行程选择器高度仅 32px，限定新板选择器 44px，仅更新受影响的截图和几何检查，沿用交互证据。

V79 的 difference 含人工价与默认价差额，不能据此推定票据差异。改用 D2 逐份净额与已有核票证据比较。另将 F2 缺失改为阻断写入和配送资格，保留只读板实际复核状态。因改动事实适配和共同守卫，仅重跑 MobilePickingTest 及 MerchantPickingTest。

## 接入与验收

* 原商家入口 /admin/picking?trip=42 保留导航。GET /api/merchant/picking/trips/42 返回 legacy、writable、rows。V85 未转换使用原清单，已转换行程停用、撤权或关闭后只读，不按草稿推断。切换分组不重复请求或生成份额。保留 D1 有效行边界，不显示整单完成。
* POST /api/merchant/picking/review 带 X-Operation-Id UUID，正文携带原份 token 与 picked 布尔值。true 复核，false 撤销。GET /api/merchant/picking/operations/{key} 查询回执。页面内不确定结果先查再原键重试，刷新页面后需按最新清单核对。沿用 AGENT 路由及服务端商家、行程、订单和实物锁检查。
* PickingEvidence 独占 MerchantPicking.Evidence，读取 V79 history 最新版本，校验实物、分配和克重，已出账冻结。D2 verified 按实物读取，未匹配显示无票，已核份额与原核票净额不一致提示差异。V79 的证据版本可能随核票推进，不能假设等于库存版本。改重仍由 V83 实物版本与克重双重保护。
* D3 同事务按实物读取 DeliveryLedger.frozen(stockId)，终态包含送达和自取。F2 在交付事务使用 MerchantPicking.requireDeliverable(token)，D4 归档释放前使用 requireRemovable(token)。未配置生产许可，无迁移。D4 的 MerchantStockOrders 已在 #305 接入移出保护。
* PickingMaster.test.tsx 3/3 通过，D3 三个 TS 源文件定向语义检查无报错。隔离 Chromium 1255 合成接口，390×844 四语、767×844、1280×800 均无横向溢出，选择器与按钮 44px 起，8px 圆角。按类复核后按单品只计一份，切按人撤销，模拟 409 刷新恢复。[截图与计算样式](../reports/evidence/d3-mobile/)。临时预览与依赖链接已清理。未验完整后台外壳、实机、生产、真实 PostgreSQL 或 F2 联调。
* 06:16 JST 后端 Maven 离线 MobilePickingTest、MerchantPickingTest 4/4 通过，零跳过。H2 PostgreSQL 模式，实际 V79 修订与确认、D2 核票、V83 复核和撤销，MockMvc 独立控制器。模拟准入、C2 供货输入与 F2 送达查询。

## PR #304 前端检查交接（本机记录，不推送触发 CI）

[304 首次失败](https://github.com/sunshaoxuan/bobuy/actions/runs/53200912801/job/164747715652) 检出 d0ff383，候选 ac063e01。与 [293 首次失败](https://github.com/sunshaoxuan/bobuy/actions/runs/53185093390/job/164697491260) 同为 ClientOrders.test.tsx:56:145，打开编辑失败后再次点击 Edit order，等待 Quantity 98e8de5e-2122-451b-89c8-693439d90b60 未找到。两次均仅此用例失败。

[293 原候选第二次运行](https://github.com/sunshaoxuan/bobuy/actions/runs/53185093390/job/164705366165) 检出与首次相同的 eb36487，候选 b5ab7341，ClientOrders 10/10 通过。两候选各自包含对应合并基线。比较 b5ab7341 与 ac063e01，顾客订单测试、页面、改单组件、直接依赖、依赖锁、Vitest 与 PR 工作流无差异。三次均 Node 20.20.2、npm 10.8.2、vitest run。293 通过与 304 失败均为 ubuntu-26.04 镜像 20261220.41.1，293 首次失败镜像 20261214.36.1。测试文件总数由 175 变为 178，运行调度不保证相同。

复用 293 记录作为同用例间歇失败证据，未发现 D3 直接关联，具体时序根因未证实。不能替代 304 必需门禁。未改商城、未触发检查，由 PM 处理。F2 待 DeliveryLedger.frozen(stockId) 合入后对接，当前不合入其他候选。

## #304 同步 #303 与 V85

原分支合入 origin/main 36544d3f，无文本冲突。#303 构造 Portion 缺新增售价字段，按原值传递。D3 仅依赖 DeliveryLedger.frozen(stockId)，不依赖 DeliveryWork。V85 判别旧流程、启用、只读，写入先锁行程核准。保留 #311 可选赠送证据接口，不合入候选、不开放生产准入。

定向运行 MobilePickingTest、MerchantPickingTest、DeliveryWorkTest。验证 Spring 启动、真实 V85 启停及撤权、V89 送达和自取后复核、撤销、移出及配送保护、F2 只读路线兼容。未改 UI，复用此前前端证据。停用仍保留只读及历史。

首轮 8 例中 6 例通过。MerchantPickingTest.projectionsAndRetries 模拟准入时跨商家被提前映射为 PICK_DISABLED，保留 V85 行程前置锁，恢复订单归属检查先于二次准入判断。MobilePickingTest 第二参数复用同一图片，D2 按摘要返回首个行程票据，核票拒绝。按行程隔离合成票号及内容。仅重跑 projectionsAndRetries、admissionAndFreeze 和 MobilePickingTest，两组配送终态重验准入顺序，复用 DeliveryWorkTest 3 例及 packagesAndRemoval。

07:45 JST 修复后 4/4 通过，零跳过。合计 8 个不同定向用例通过。Spring Boot 正常启动，H2 PostgreSQL 模式通过真实 TripAdmission.activate/stop、撤权和 DeliveryWork.record 写入 V89 两类终态，分别断言复核、撤销、移出和再次配送拒绝。仅模拟合成许可、C2 供货和 D2 准入。未验真实 PostgreSQL、生产 D4 OrderPort 或 #311 实现。#311 可提供 PickingEvidence.GiftEvidence.current(orderId,lineId,allocationId,unit) 适配器，仅无 V79 记录的对应件可获赠送计价资格，不绕过冻结和复核。

## #304 同步 #305

从 a406e04d 合入 origin/main d9b0ee43，无文本冲突。共享 UI 规范取主线版本，逐份拣货专属条目和证据移至本文件，已核对第 8 节及相对链接。D3 代码与 UI 未改，复用上轮定向结果。

主线 MerchantStockOrders 通过 requireRemovable 和 DeliveryLedger.frozen 保护移出。V79 的变化仅涉及已释放分配的处理，D3 使用的 history 契约未变。核对 StatementsTest 已用具体 DeliveryLedger 替身，复用 [#305 修复及验证记录](ADMIN-V1-D4-ORDERS.md) 中 ad1aa27a 的 5/5 通过结果。未重复实现或重跑，自动门禁由 PM 跟踪。

## #304 同步 #308、#311

原 0088f1f7 合入 9d9a02f6。TripAdmission.java 冲突保留主线完整版本，D3 读取 effectiveMode，业务锁内继续 requireActive。用 MerchantGiftEvidence.current 替换预留接口，只对无修订的有效赠送份额允许免价交付，复核、准入、交付冻结不变。无配置上线。停用由 #308 生效范围控制。

仅新增 MobilePickingTest#giftDelivery，V87 真实赠送与同品普通份额隔离，验复核前阻断、复核后送达、终态及停用。复用此前普通流证据。不修改共享夹具，不重跑其他用例。PM 调整同步节点为 #319，本地提交等待通知。

新增用例首次在第 140 行重复保存旧 Product 版本触发乐观锁。夹具保留首次 saveAndFlush 返回的最新实体，仅重跑 giftDelivery。

新增用例修正后 1/1 通过，零跳过。H2 PostgreSQL 模式 V87 略过 SET LOCAL，测试配置限定商家 1000，实际商品赠送权限、草稿成单、逐份分配、MerchantGiftEvidence、V83 复核、F2 送达和冻结、V85 停用。使用合成行程许可，未运行真实 PostgreSQL 或生产检查。TripAdmission.java 与 9d9a02f6 完全一致。原可选接口已替换为真实依赖。

## #304 同步 #319

本地 c03e007f 合入 origin/main cc5bd6b4，无冲突。保留主线 TripAdmission.requireActive 在事务已持父行悲观写锁时的复用与实时准入核对。DeliveryWork 相对主线仅补传原 priceConfirmed。复用 [#319 的 9 个用例及共享夹具修复](ADMIN-V1-F2-ADMISSION.md)，不重跑其用例。此前 MobilePickingTest 尚未覆盖 #319 新增的补址和交付锁检查与 D3 实际赠送、普通售价证据组合，仅运行该类赠送送达、普通送达与自取三个直接受影响输入。无前端、迁移和生产许可变动。

backend Maven 3.9.9 离线执行 mvn -o -Dtest=MobilePickingTest test，3/3 通过，零跳过，Surefire 81.66 秒。真实 V85、MerchantGiftEvidence、V83 和 DeliveryWork、DeliveryLedger，在合成许可及 H2 PostgreSQL 模式下执行。未测真实 PostgreSQL 并发锁等待或生产。git diff --check 通过。PM 跟踪自动门禁及交付。
