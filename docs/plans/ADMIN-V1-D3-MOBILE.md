# D3 手机逐份拣货

本机授权，9ec3 独立工作树，sunshaoxuan/bobuy origin/main 8f36c946，codex-admin-v1-d3-mobile。设计 §3 至 7，#9。只改商家拣货、薄 HTTP、V83 的 V79 和 D2 适配。无迁移，无生产准入，不改商城、钱包或二期，不引入其他候选。PM 独占 CI 与发布。

* 定向后端测试验证授权、逐份价格与凭证、复核撤销及 F2/D4 原守卫。沿用 D3 既有领域用例，接入变动仅验证受影响路径。
* 保留共享导航，四语合成行程验证三视角、部分到货、异常、待价、撤销和错误恢复。390、767、1280 实拍与计算样式。停用撤准入并保留历史，已转换行程只读，不回落旧写。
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

* 原商家入口 /admin/picking?trip=42 保留导航。GET /api/merchant/picking/trips/42 返回 legacy、writable、rows。未准入且无已提交多行草稿时使用原清单，有已提交草稿的行程停用后只读。切换分组不重复请求或生成份额。保留 D1 有效行边界，不显示整单完成。
* POST /api/merchant/picking/review 带 X-Operation-Id UUID，正文携带原份 token 与 picked 布尔值。true 复核，false 撤销。GET /api/merchant/picking/operations/{key} 查询回执。页面内不确定结果先查再原键重试，刷新页面后需按最新清单核对。沿用 AGENT 路由及服务端商家、行程、订单和实物锁检查。
* PickingEvidence 独占 MerchantPicking.Evidence，读取 V79 history 最新版本，校验实物、分配和克重，已出账冻结。D2 verified 按实物读取，未匹配显示无票，已核份额与原核票净额不一致提示差异。V79 的证据版本可能随核票推进，不能假设等于库存版本。改重仍由 V83 实物版本与克重双重保护。
* F2 接入 PickingEvidence.DeliveryFacts.delivered(long orderId,long lineId,UUID allocationId)，须同事务按份读取送达事实。未接时不可写、不可放行配送。F2 在交付事务使用 MerchantPicking.requireDeliverable(token)，D4 归档释放前使用 requireRemovable(token)。无新增准入 Bean、无迁移。实际送达保护接线归 F2。
* PickingMaster.test.tsx 3/3 通过，D3 三个 TS 源文件定向语义检查无报错。隔离 Chromium 1255 合成接口，390×844 四语、767×844、1280×800 均无横向溢出，选择器与按钮 44px 起，8px 圆角。按类复核后按单品只计一份，切按人撤销，模拟 409 刷新恢复。[截图与计算样式](../reports/evidence/d3-mobile/)。临时预览与依赖链接已清理。未验完整后台外壳、实机、生产、真实 PostgreSQL 或 F2 联调。
* 06:16 JST 后端 Maven 离线 MobilePickingTest、MerchantPickingTest 4/4 通过，零跳过。H2 PostgreSQL 模式，实际 V79 修订与确认、D2 核票、V83 复核和撤销，MockMvc 独立控制器。模拟准入、C2 供货输入与 F2 送达查询。
