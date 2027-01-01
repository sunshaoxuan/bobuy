# A1/A2 现场止损

本机独立工作树 95cf，sunshaoxuan/bobuy origin/main d0a41c71。按[设计](../design/bobuy-admin-v1/README.md) §2、3、5、6、7。仅后台 LiveCarts、OrderDesk、ProcurementDashboard 和直接依赖。禁止商城、商品组件、自送业务、后端、数据库、钱包及生产操作。PM 合入发布。

* #1 用合成无车、双车、指定订单和失败测试验证原文独立预览、显式目标、保留原文及可用代加。
* #16 核对识别、映射回执与失败，隐藏未接通提交。
* #7 复演 18 户 21 单 JPY 141634，状态币种分组和逐单下钻，单独失败、迟到和切换行程。只读旧金额，禁止重算结算。行程 1000016 的部署、角色、时间窗、端别、403 原因和真实订单均未核实。9 件漏录、两张空草稿和四个用途未知金额不纳入合成总额。
* 仅运行对应三个测试文件和改动区四语 390、767、1280 浏览器检查。停用时可独立撤下金额分组，保留分区失败提示。代加异常时隐藏相应写按钮，保留原文预览和已有回执，不回滚数据。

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

## 验证记录

首轮 LiveCarts 5 例和 OrderDesk 2 例通过。看板原例通过，新例因测试导入缺失未执行完，定向类型检查发现部分列表无 tripId。补齐导入，按字段存在性判断，针对看板及其类型重测。
看板 3 例和定向 TypeScript 检查通过。浏览器脚本首次误选 Ant 隐藏测量框，未执行视口检查。限定可见原文框后继续。
隔离页首轮缺 merchant.css 与商家容器，按钮为红色且桌面侧栏未占宽，截图不可用。补上实际样式和外层宽度后只重测三处改动区。
后台样式在文字请购检查中途才加载，补采该区域。AiAgentService.confirmMapping 缺少仓库时可直接返回，空响应仅能证明请求已提交。四语改为「匹配已提交」，仅复验映射用例与对应四语显示。

## 复演与定位

* #1 先看 GET /api/merchant/live-carts?status=OPEN&since=0。空车与加载失败分开。POST /api/ai/parse 只看建议，不附订单号。显式选择第二车 8，POST /api/merchant/live-carts/8/text-requests 携带版本 2。失败保留原文。指定订单 3000 经 GET /api/orders/3000 显示顾客 77、行程 2，随后 POST /api/merchant/live-carts/text-requests 仅传该订单目标，不继承车版本。成功提示只指购物车。预览和写入会分别识别，结果可能不同。
* #16 POST /api/ai/experience/confirm 只提交匹配，断网恢复可提交状态，无订单回执。隐藏整单按钮，去除示例客户和无币种美元标识。保留识别、逐项确认与清空。
* #7 桌面直接进入组件，手机由行程管理嵌入 fixedTrip。先看 GET /api/orders?tripId=2000，再查 /api/procurement/2000/ 下的 hud、expenses、audit-logs、ledger、profit-sharing、logistics、deficit、receipts、delivery-preparations、picking。失败只显示对应分区不可用。单区重试不触发其余查询。切换行程卸载原组件，同一行程按来源丢弃旧请求。现有轮询仍等待整轮完成后安排下一轮。
* 合成客户序号按 18 循环。JPY 前 20 单各 6700，末单 7634。新建 1 单 6700、取消 1 单 6700、有效 19 单 128234，跨状态复演和 141634，不作应收。另加 CNY 1.25 与零价、缺价两待核行。按行单价乘数量保留两位后累加，币种不明、冲突及非正价不计入已知金额。旧接口无零价确认标志，不能推断赠品。物流失败仍可展开订单，切换 2001 模拟订单和摘要失败，2000 迟到无覆盖，重试返回空数组才显示无订单。
* 仅合成浏览器和模拟接口，不触及实际业务。A3 待统一 operationId 查询、断线与发布恢复、请求标识和 403 归因。B 待无车转草稿、手录与对话统一、多行提交及正式订单回执、服务端预期行程与客户校验。E 待金额快照、草稿口径、结算明细。未验证真机键盘、安全区、后台真实权限、实际支付和生产。
后台实际主题将禁用的发送按钮覆盖为深底深色图标。只修正两个录单区禁用按钮色值，复测中文禁用态截图和计算样式，布局与其余语言证据复用。

## 本地结果

frontend 下运行 node_modules/.bin/vitest run src/pages/{LiveCarts,OrderDesk,ProcurementHUD}.test.tsx，按上文复用和修正后合计 10/10。tsc 以项目配置仅包含三个测试入口、声明及依赖通过。Chromium 隔离挂载三个组件，模拟 API，含 merchant.css 和商家内容容器。简中、繁中、日、英各 390/767/1280，36 组改动区检查未见横向溢出或按钮低于 44px。禁用前景 #606068、背景 #f2f2f3。未覆盖完整导航和实体设备。见[改动区截图](../reports/evidence/admin-v1-a/)。

截图的 Vite 响应 SHA256 前 16 位为 LiveCarts 33b75f6398a8cd86、OrderDesk 8bae5bc3e3c02ad0、录单 CSS adbfdc917690d911、ProcurementDashboard c68c97cf6d006687、OrderAmounts 101161a1fef814da、看板检查时 CSS d2f05486bc3e1805、merchant.css 45502eb995ed89a7。后续 CSS 仅命中录单禁用按钮。临时测试入口和配置已移除。
