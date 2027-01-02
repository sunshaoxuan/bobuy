# A/F 一期手机商家导航

本机独立工作树 de2b，sunshaoxuan/bobuy，codex-admin-v1-af-shell，origin/main 04ef1f8f。依据设计定稿 §3、5、6、7 与 #11。仅接手机商家作业范围和现有页面，保留桌面、旧链接、查询参数和只读保护。无商城、二期、业务写入改动。PM 独占 CI、合并与发布。

* 作业用行程列表及详情，录单用按人及选客户，采购用按品，拣货用既有拣货页，交付用详情配送。定向检查选中、切换与旧管理入口。
* 检查明确编号不可见不误选、关闭或冻结只读、刷新、历史返回及列表筛选。四语手机 390、767 与长标签窄屏检查单行、触区和底部留白。仅合成读数据。
* 只读参考 #293 items、#304 picking、#306 delivery、#314 manage，不合并候选。业务页合入后由 PM 联验。停用时撤回本 PR 的导航和路由适配，保留原业务页及数据。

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

首轮定向 TypeScript、6 文件 25 例及四语 320、390、767 底栏通过。手机拣货锁定选择器后无法就地切换，调整为选择行程时走 URL，按行程重挂，关闭行程进只读详情。仅补拣货切换、返回、拒绝、关联类型与断点检查。保留旧 view=trips 带参底栏上下文，补验该入口。

## 交接

* Vitest 定向 MobileWorkNav、MobileTripVisibility、MobileTripPolling、Trips、TripDetail、PickingMaster 共 25 例通过。变更选择器后复测其中 PickingMaster 3 例及相关 TypeScript 通过。
* Chromium 使用本地 Vite 与模拟 GET，四语 320、390、767 各五个同排 44px 高链接，无横向溢出。简中 390 走通五入口、选客户后返回、拣货刷新、交付后退、切换关闭行程、返回分页、关闭管理链接、不可见编号和无行程编号选拣货。补测旧 view=trips 指定行程、拣货切换到关闭行程只读、后退刷新、拒绝未知编号，1280 桌面无手机底栏和管理链接。见[截图](../reports/evidence/af-shell/)、[计算样式和资源摘要](../reports/evidence/af-shell/styles.json)、[拣货切换修订](../reports/evidence/af-shell/switch.json)。
* 作业列表未选行程时按 nextStep 选择目标。旧 clients、people、items、manage 链接仍在 /admin/procurement。原管理移至可编辑行程详情。关闭行程的录单、采购和拣货分别进入只读订单、缺口与待拣。无可见行程时保留建行程与原管理入口，不展示无目标的底栏。
* 候选只读参考 #293 d26b1e86、#304 0088f1f7、#306 75f4dbe7、#314 07b7c72e。本次只验证基线页面。合入时保留 MobileTrip 的 items 与 manage 业务内容、PickingMaster 的 URL 行程选择及范围约束、TripDetail 的配送状态文案和 F2 服务端只读判定。PM 接续合并后联合验收。未验证真实账户、实体安全区、候选业务写入及生产。

## 合入 0d8af6c4

#304 引入 D3 逐份装载、语言与失败状态，和本分支 PickingMaster 的行程参数在组件入口冲突。保留两边，手机按路由已核验行程加载，桌面沿用 D3 选择规则。旧证据未覆盖实际 D3 接入，仅补拣货装载定向类型检查、旧清单分支与手机路由直达、三视角、切换返回、权限和只读检查。其余沿用。

PickingRoute 定向 TypeScript 通过，PickingMaster.test.tsx 旧清单 3 例通过。Chromium 390×844 合成 GET 验证指定第二趟直达、按人/按类/按单品、五入口行程与分页参数、切换只读无复核按钮、刷新和后退、关闭行程转只读待拣、403 不降级及不可见行程不请求 D3。未执行复核写入或生产验证。[D3 接入截图](../reports/evidence/af-shell/d3-route.png)。所加载 PickingMaster.tsx 的 Vite 响应 SHA256 为 ccc7b0bfec071bc3ab450ffd12ac3225dd66f779a3e774e52ab5aff9782cdd15。
