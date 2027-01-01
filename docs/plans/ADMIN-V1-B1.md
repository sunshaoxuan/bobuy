# B1 商家选品 #3

按明确授权在独立本机工作树开发，origin/main db5b4aac，分支 codex-admin-v1-b1。依据设计 §1.1、3、5 至 7。仅交付 PR，CI、合并、发布和生产验收归本机 PM。
* 商家只读检索和旧行程适配，复用 AGENT 和 MerchantScope。以 330 条合成商品验证全目录、分页尾页、98109、1495250、同名异号、规格别名、商家隔离、不可选状态。
* 手机按人和已有草稿录单选品接入共享行与抽屉。验证已关联详情、更换第二行、未关联、取消、重试、过期响应和客户切换。四语 390×844 与 1280×800 检查交互、截图、计算样式。只跑对应测试。
* 不改商城、通用翻译、App.tsx、api.ts、无行程写入、草稿保存或订单成交快照。B2 接收选中商品并负责草稿版本与保存。
* 停用时回退本 PR 前端恢复原选择器，再回退兼容读接口。无迁移和数据回写。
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


检查发现 LiveCarts 的文字请购已有带版本的商家关联动作，纳入 #3 选品接入，保留原候选和稍后处理。仅对商家关联补商品可用性及币种校验，验证原文、数量、版本与客户路径隔离。
Vite 初次依赖扫描发现 95cf 缺 firebase，切换同锁文件且含 firebase 的 e123 依赖。只启动隔离 B1 页面，专用缓存。

首轮 Chromium 合成 LiveCarts 八组合通过预填全选、禁用、预览返回滚动、取消、空结果、清空、按号关联、重开与 Esc。截图显示清空按钮文字折行，预览和详情取样早于动画结束。修改搜索及预览操作区 CSS，按四语双视口仅补操作区布局、展开完成截图和样式。补测缩短视口模拟键盘。前端新增原单位读取和用例后，仅对三个接入点与新用例做定向类型检查。

详情截图中，文字请购无销售单位快照时同时出现“单位待核对”和档案销售单位。只在详情原行省略缺失单位，不把当前档案单位回填旧单。仅重取详情截图。行程表单选择器尚缺分页重试和不自动提交证据，补单个组件用例。
Vite 优化依赖导致 390px 详情截图在页面自动重载时为空白。依赖已稳定，单补这一张。新增表单测试和详情文案分支后只检查该测试的类型依赖。

## B2 接入

使用 frontend/src/components/MerchantProductPicker.tsx 的 MerchantProductRow。rowKey 绑定客户、草稿、行 ID 和版本。传 current 的 id、name、description、unit，另传 quantity、currency、可选 tripId、candidates。数量控件作为 children 放在更换后。缺少 onChoose 时只读，缺少 id 时不靠同名推断关联。onChoose 收到 ProductChoice，由调用方按当前行版本保存并回传新行，失败须 reject。MerchantProductField 供既有单行 Ant Form 选择商品 ID。读取路径为 /api/merchant/product-lookup 或 /api/merchant/trips/{tripId}/customers/product-lookup，参数 q、page（从 0 开始）、size（默认 24 上限 50）、currency，或 productId 精确回查。旧 products 数组保留。

商家检索复用 findByMerchantId，服务端内存过滤、排序后仅对本页求报价。匹配多语名称及商品 attributes 的 alias、aliases、别名，不使用跨商家经验映射。按可加入购物车、公开、未删除且销售设置未明确停用判断可选。旧草稿提交和行程选品复核可用性，文字请购复用 merchantLink，不增加写接口。未测大目录生产耗时或真实商品别名覆盖率。

## 本地结果

* Maven 定向 5 项通过。MerchantProductLookupTest、TextPurchaseIntegrationTest 的 merchantLookupAndLinkRespectScopeCurrencyAndRevision 和 failedRecognitionWritesNothingAndTheBuyerCanTargetACartOrOrder、MerchantWorkflowIntegrationTest 的 tripCustomers 和 offlineDraftCanBecomeAFormalOrderWithoutAUserOrPublicAlias。含 H2 模拟 PostgreSQL，330 条为仓库 mock。
* Vitest 定向 4 项通过。LiveCarts.test.tsx 选择 buyer match、second row、switching customer，覆盖第二行、失败重试、原文、迟到、切客户、输入法及稍后处理。MerchantProductPicker.test.tsx 覆盖行程表单翻页重试、选择与提交分离。三个接入点及相关测试的定向 tsc 通过。
* [Chromium 截图与计算值](../reports/evidence/admin-v1-b1/)为本地 Vite 的 LiveCarts、真实组件和合成接口。简中、繁中、日、英均通过 390×844、1280×800，清空与确认控件高 44px、圆角 8px，抽屉内无横向溢出。390×410 模拟键盘缩短，首条候选可见。未验真机键盘、安全区、生产账户和真实图片。无生产操作。保留证据，临时入口和缓存移至系统临时目录，本工作树依赖软链接已移除。

## PR #272 同步主线

据 PM 回报，[CI 53159549872](https://github.com/sunshaoxuan/bobuy/actions/runs/53159549872) 后端仅 BobbuyStoreSeedDisabledIntegrationTest 第 31 行因 BB_USER 缺表失败。合入 origin/main 的 f0eb4746，复用 [PR #268](https://github.com/sunshaoxuan/bobuy/pull/268) 的测试隔离修复。启用和停用种子数据的集成测试分别使用独立 H2 内存库，避免共享数据库结构相互干扰。本次同步未另改业务代码或测试，复用已通过的定向结果，由原 PR 的原生 CI 验证，PM 跟踪并负责合并。
