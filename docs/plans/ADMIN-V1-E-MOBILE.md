# E1/E3 手机结算与收款

本机授权独立工作树 codex-admin-v1-e-mobile，sunshaoxuan/bobuy 基线 5c429c765338ac487a442417b55f3d48a8b0f86c。仅开发商家按客户打开的独立组件、E2 候选输入契约和 #298 客户端。#294 调费组件按相同属性注入。依赖未合入前不挂路由、生产准入或新入口，不改商城、钱包、二期、服务端。停用时宿主撤下入口，保留未决操作凭据并先查回执。PM 跟踪 CI 和发布。

* §3/4 逐份选择、临时调费和余欠核对，仅以服务端预览确认。用合成接口验证跨次、缺证据、找零、结转、补收、冲突保留输入和断线同号恢复。
* §6/7 定向类型检查，390、767、1280 四语改动区域检查与截图。仅验证本组件，不启动整站。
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

首轮定向 tsc 与 Chromium 合成验收通过。复核发现变更到访后旧运费覆盖值可能被服务端拒绝，失败态需要可主动撤销覆盖而保留收款输入。补充错误态清除控件并仅检查该分支、运费调零及类型。沿用已通过四语正常态和回执检查。

## 宿主与 E2 交接

主线没有 E2 候选端点，此处提供 TypeScript 对接契约，尚未完成双方联调。依赖就绪后，商家客户详情按需加载 frontend/src/statements/MobileSettlement.tsx 的 MobileSettlement。由宿主提供已认证 merchantId、profileId、姓名 name、locale、onRecorded、loadCandidates 及 #294 的 FeeAdjustment。旧账单补收入口另传 statementId，来自 #298 列表或回执。客户或账单切换重新挂载，迟到结果不覆盖新范围。宿主须在登录主体变化时卸载并按权限重新加载。

E2 实现 loadCandidates(profileId) 返回 Promise<Candidates>，定义见 frontend/src/statements/api.ts。返回 merchantId、profileId、currency 为 JPY、rows。每个独立份额一行，orderId 为安全整数，allocationId 为稳定分配 UUID，name 为可读商品和规格，purchaseDate 为来源采购日期，finalYen 为确认整日元或 null，eligible 明确为 true 才可选择，reason 为已本地化的待核原因。只供选择，写入仅提交 orderId 与 allocationId，价格和到访由服务端重新确认。禁止客户端按姓名合户、猜测到访或推导可结算资格。

#298 路径前缀 /api/merchant/statements。初次核对用 POST /{profile}/preview，选择、收款、找零、抵扣和费用变化均撤销旧确认。确认用 POST /issue/{operation} 带原 draft 与 token。GET /{profile}/{id} 回读，补收用 POST /payments/{operation} 带最新版本，剩余不足、已结转或证据不完整时拒绝。补收预计余额以服务端当前余额加本次净收展示，最终以回执为准。新账单可显式暂不收款。

发送前按商家与档案保存未决请求至 localStorage，含操作号、交易号、金额、来源引用及预览 token，不保存登录凭据。断线或刷新先 GET /results/{operation}?payment=...，明确 404 RESOURCE_NOT_FOUND 后才允许原请求原号重试。存储不可用暂停提交。收到成功或明确业务拒绝后清除未决请求。409 保留当前输入并要求重新读取，禁止自动换号重发。不同浏览器间仍依赖后端版本与唯一性约束。

## 定向证据

* 对 MobileSettlement.tsx 及其直接依赖执行 tsc --noEmit --strict，最终无诊断。Playwright Chromium 1255 隔离载入工作台样式、实际授权请求封装和 #294 只读参考控件，E2 候选与 #298 响应均为合成数据。四语 390×844、767×844、1280×800 下金额区底部 218px，抽检按钮和输入高度均至少 44px，无横向溢出。[手机](../reports/evidence/admin-v1-e-mobile/zh-CN.png) · [桌面](../reports/evidence/admin-v1-e-mobile/en-US.png) · [计算样式](../reports/evidence/admin-v1-e-mobile/styles.json)，字段顺序为文字、宽高、最小宽高、圆角、边色、边宽、背景、阴影。
* 两次采购共 7900，服务费 300、运费 500、余款 200，应收 8500。收 9000 不找零余 500，找零 500 结清。验证待核禁选、临时服务费 0 与还原、409 键盘刷新保留收款、网络中断后重开查回执并以同号相同内容重试、欠 500 禁收 501 并可补收 500。补测运费 0、旧到访拒绝后撤销调费，收款输入保留且无写入。
* 未接全局路由、真实顶底栏、E2 端点、真实登录或后端写入。无真机软键盘、安全区、生产及一线验收。依赖合入后由 PM 协调挂接。

## PR #307 恢复时序修复

531a22d0 的两条 P2 失效输入。操作 A 发出后离开，重新进入同客查到 A 回执并发起 B，此时 A 原响应迟到会删除 B。另一个输入为重载未决请求后查到 404，原号重试被 409 拒绝，原选件、收款、找零、方式及临时费用在刷新时丢失。仅修改组件内会话和恢复处理，保持 Candidates 契约。只跑这两类时序的组件测试及定向类型和差异检查，复用已有布局验收。

修复后先检查会话序号，再按 operation 匹配清理。明确拒绝时从原请求恢复出账选件、服务费和运费、余额使用额、收款方式与找零，或恢复补收账单及输入，丢弃旧确认并要求刷新。刷新仍剔除已失效份额。定向 vitest run src/statements/MobileSettlement.test.tsx 共 3 项通过，分别覆盖 A 迟到与 B 保留、重载后 404 再 409 恢复原出账输入、补收 400 保留转账方式及并行新操作。定向 tsc --strict 无诊断。Candidates 签名不变。

## 同步主线 d9b0ee43

仅 [UI 规范](../ui-ux-guidelines.md) 末尾有冲突，保留主线版本。本分支组件与截图未改，复用上文功能、四语视口和计算样式证据，仅核对第 8 节、证据链接、冲突标记及相对主线差异。

### 手机客户结算

客户结算的四项金额以两列呈现，余款和欠款写明方向。跨次份额按件选择，缺证据行显示待核原因。调费和收款输入变化后重新核对，断线时只提供原操作回执查询及受限重试。移动确认区留出底部安全边距。[四语计算样式](../reports/evidence/admin-v1-e-mobile/styles.json)
