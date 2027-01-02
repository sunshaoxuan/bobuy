# D4 逐件处理按客户需求选择

PM 授权在独立工作树 codex-admin-v1-stock-choice（sunshaoxuan/bobuy，origin/main 4798e55c）完成一期商家端纠偏。定稿 §6、§7 的逐件双向操作与两种留货并存适用。原抽屉将移回公用、取消转公用、取消改配并列，确认只列规格，无法直接判断是否补买。

* 只调整 StockOrderDrawer、相关展示数据、四语文案与局部样式。复用列表商品摘要。按客户是否还要这件分组，无默认取消。预览原订单行数量、待买变化和实物去向。仅用同版本订单快照，不能用可撤回量推算原单数量。保留服务端动作白名单、来源限制、目标限制、写入正文与回执核验。
* 最小验证覆盖同版本行数量、误选公用待买恢复、专属保留、本件取消的三种去向、缺目标及更正限制。复用 D4 原接口重试与权限证据。定向类型检查，Playwright 合成数据检查四语 390×844 和 1280×800 的逐件、确认、触控与可读摘要，767px 核对换行。只核受影响文件差异。
* 不改 MobileTrip.tsx、共享导航、商城、二期或后端，不访问真实数据与生产。回退本次展示提交即可，PM 负责 CI、合入和发布。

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

## 视觉收敛

首轮四语双视口选择、改配目标、原因及权限核对通过。确认页危险按钮默认红色 rgb(255,77,79) 配白字对比度约 3.3，桌面数量与标签横跨 1200px。仅调整逐件确认样式，改用现有警示深红和桌面三列。只补这组确认截图及计算样式，保留其余通过证据。

## 交付证据

* MerchantStockAccess.snapshot 返回可撤回量，已扣除另行保留量。待买还受缺货影响，确认页明确显示待买变化（+1 或不变），不将可撤回量当作待买总数。原单行数量来自 checkedAccess 校验客户、行程、订单版本和行引用后的快照。若无有效数量，只显示增减。最后一行最后一件移出前警告整单取消。
* 还要时可留给原客户（本单减一，不补买）或撤销误选公用（本单不减，待买加一）。不要时可取消本件并转公用、改配或记录退店，本单减一，待买不变。改配另显示接收人及对方待买减少一件。专属件不展示误选公用，无其他目标不显示改配，冻结件只显示更正。动作仍受原服务端授权限制。
* 复用锁文件相同依赖。tsc 继承项目配置，入口 StockOrderDrawer.tsx、useStockAccess.test.ts 与声明文件，通过。Vitest 仅跑 useStockAccess.test.ts 中同版本数量、拒绝错配和按需读取三项，3/3 通过。未选的撤权重试沿用 [D4 原证据](ADMIN-V1-D4-UI.md)，未修改 API。
* Chromium 真实 React Router 和抽屉，合成订单及拦截接口。简中、繁中、英、日各在 390×844 和 1280×800 核对键盘选择、无默认取消、两组动作、缺改配目标或原因禁止提交、选择后显示接收人和数量。检查商品名、货号、规格，测试内部键未出现在可见文本中。按钮高至少 44px、圆角 8px，无横向溢出。英文另测 767px 误选公用、390px 专属、末件、退店、更正、撤权禁用。六种模拟提交各一次，均携带操作号、未携带新增展示字段并取得回执。未连接后端或生产。
* [全部 29 张截图及测量](../reports/evidence/admin-v1-stock-choice/) 包含[还要](../reports/evidence/admin-v1-stock-choice/zh-CN390-wanted.png)、[不要](../reports/evidence/admin-v1-stock-choice/zh-TW390-cancel.png)、[改配](../reports/evidence/admin-v1-stock-choice/ja-JP1280-transfer.png)、[末件](../reports/evidence/admin-v1-stock-choice/PUBLIC.png)、[误选公用](../reports/evidence/admin-v1-stock-choice/RETURN_PUBLIC.png)及[计算样式与模拟请求](../reports/evidence/admin-v1-stock-choice/checks.json)。
* 最终本地 Vite 模块响应 SHA-256 前 12 位为 StockOrderDrawer.tsx eb687bc784a5、stock.css 1ece39f09f80、stockLabels.ts f92b7d6d1fae、useStockAccess.ts b69356ec0942。无后端产物。临时入口、配置、脚本和依赖链接已移出工作树。
