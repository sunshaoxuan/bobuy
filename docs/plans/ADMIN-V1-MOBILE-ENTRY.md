# 手机按人录单

用户授权本地独立开发，sunshaoxuan/bobuy，codex-admin-v1-mobile-entry 基于 b3a20b85。按定稿 §6、7，仅修改手机按人入口、复用草稿抽屉及客户视图只读模式。PM 独占 CI、合并、上线。无生产和真实数据操作，不动商城、二期、迁移、准入和计价。

TripCustomers.create 经 MerchantOrderDrafts.submit 要求旧流程。change 改量、增删行同样要求旧流程。状态写经 BobbuyStore，NEW 到 CONFIRMED 允许可写行程，其他旧状态操作要求旧流程。增加 effectiveMode 投影，旧行程保留原入口，启用行程仅用确证档案，停用禁写。复用原续录、保存、回执及返回，限定行程和档案，避免同名、跨行程和重复提交。#313 接改量，#317 接补价。只读比较 #296、#318、#310 触点，不导入候选。

最小验证用 TripAdmissionTest.realSubmissionAllocationStopAndReplay 覆盖模式变化、提交确认、停用。前端仅用合成手机交互覆盖新旧入口、同名隔离、保存续录、提交刷新及返回、冻结与历史，四语检查 390、767 和 1280 布局、触区、焦点与关键截图。停用由原准入切只读，保留草稿和回执，不回落旧写。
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


后端 Maven 离线 TripAdmissionTest 指定方法 1/1 通过。首次浏览器合成 /api/auth/me 缺用户响应停在登录页，补用户与有效期后仅继续未覆盖的手机场景。

390 新建保存已通过，Ant 两字按钮实际为「关 闭」，精确文本定位失败。已存摘要缺行程编号，补编号并用有目录规格样本从服务端草稿继续关闭、续录、回执与其余视口，不重跑新建保存。

焦点恢复、续录、单次提交及刷新确认入口已通过。只读场景因同 URL hash 导航仍保留上一页，改用独立导航，只继续模式隔离及布局。1280 原路由走桌面看板，使用同组件隔离预览，不改变正式断点。

核对中轮询切只读时，直接卸载 DraftSubmission 会丢失未决操作，保留弹窗又会让新提交可点。仅对手机受限核对传入停写状态，保留已有请求恢复，验证弹窗期间切只读及列表和详情不一致的拒绝路径。复用前述正常流程。

multiDraftApi.deliver 在查无回执时会按原号重发。核对中已发请求随后停用时，仅允许查回执。补断线后 404 仍停留待查及后续回执恢复，核对提交 POST 仅一次。

## 结果和交接

* Maven 3.9.9 离线 H2 上述用例通过。GET /api/merchant/trips/{id}/customers 新增 orderMode，LEGACY 和旧版缺字段沿用单行，ACTIVE 以 bookable 和可写行程限制新入口，READ_ONLY 隐藏旧写。只接受 tripGroups 中 createAs.profileId 对应的本商家档案，单纯账号归组不推断。
* 一次性 Playwright 使用本分支 Vite、合成接口和 12 个同名档案。390 中文按 C108 进入 #71，保存一次，重开时仅同档案同行程草稿可选，跨档详情拒绝。按段测试保存与续录，续录使用独立合成已存行。关闭焦点返回原按钮，提交一次刷新显示 #1024 及唯一确认操作。停用、冻结无代建，旧行程仍开原弹窗。核对中停用禁止提交，503 后两次回执 404 再成功，原提交计数仍为 1。
* [四语截图](../reports/evidence/admin-v1-mobile-entry/) 390、767、1280 无横向溢出。767 抽屉按钮高 44px，草稿行 70px，圆角 8px。1280 仅在浏览器模拟手机组件断点预览，正式桌面仍走原看板。合成导航过渡空白页的存储权限告警仅来自注入脚本。未做真实设备、真实服务联调或生产验收。
* NEW 到 CONFIRMED 保留 tripCustomers.change 的状态分支及原订单版本。已启用行程屏蔽旧增删改、取消及后续旧状态迁移。#313 的 MerchantAmendment、#317 的 PriceDesk 当前候选位于 Orders.tsx，若手机按人需直达，应以 order.id 和刷新后的 orderRevision 接入相同组件并刷新当前列表。未复制其能力。#296、#318 涉及 MobileTrip，#310 涉及编辑器，合入时保留各自独立入口和校验。

## #323 回派

8508f28e 的 GitHub job 164861289556 在 MobileTrip.tsx(127,41) 报 TS2740，Ant Button.currentTarget 仅保证 HTMLElement，焦点引用按实际类型保存。评审发现 ACTIVE 且 PUBLISHED 的行程过配送日后 bookable=false，错误隐藏已有 NEW 的确认按钮和弹窗。BobbuyStore.applyOrderStatusTransition 对确认要求 requireWritableFlow，保留未封存、未取消、未挂起、当前行程及商家权限，只有新建与草稿写入要求可下单。仅验证改动文件 TypeScript 诊断、手机过期确认交互及 TripAdmissionTest 新增过期行程真实服务用例，复用其他通过项。无样式变化。

TypeScript 按项目配置仅取 MobileTrip.tsx、MobileTripPolling.test.tsx 语法和语义诊断，均为 0。Vitest 用 -t 'confirms an existing NEW' 验证无新建、打开确认弹窗并调用 change，1/1 通过，原轮询用例未选。Maven 离线 TripAdmissionTest#expiredPublishedTripStillConfirmsExistingOrder 1/1 通过，在 H2 合成行程先成单再将配送日期设为昨日，确认 ACTIVE 且不可预订、草稿创建被拒，按原档案与版本调用 TripCustomers.change 后回读 CONFIRMED。CI 交 PM 跟踪。

## #323 合并 #328

4366ae64 合入 origin/main cb5c6848。主线替换工作区样式、行程商品摘要及提交回执显示，MultiDraftEditor.context 和本分支档案绑定改动相交。保留按人、同档案同行程过滤、停用恢复和过期确认分流。可见摘要只用客户编号、地区、日期、时间及版本，去掉此前实拍中的内部行程和草稿编号。沿用上文 §8。仅核对三处组件的类型和直接调用、手机新建与续录、提交刷新和确认摘要、四语窄屏及 767、1280 预览，更新失效截图。复用后端和断线等未变证据。无商城改动，PM 独占门禁和发布。

本轮仅 MultiDraftEditor.tsx 有冲突。采用主线 context 摘要和选项保护，移除本分支新建、续录标题中的内部行程号。MobileTrip、MultiDraftEditor、DraftSubmission 按 tsconfig 逐文件语法及语义诊断均 0，Vitest 指定过期确认交互 1/1 通过。Playwright 合成 12 个同名客户，从 C108 键盘打开，选品保存后焦点恢复，重载仅返回当前客户同行程的一条草稿，停用再恢复后提交一次并刷新，确认弹窗可见。页面文字断言未见样本内部行程号、草稿号、档案键、订单号和商品键，保留档案编号与货号。已替换 8 张截图，390 四语、767 和 1280 组件预览均无横向溢出，767 控件 44px，记录 70px，圆角 8px。此前带内部号截图由本轮取代。未运行全量测试、真实设备或生产验证。

## #310、#296 及统一创建入口

PM 指定 #323 bb0ab55a 合入 origin/main 13ba4449。DraftSubmission 冲突保留 #310 售价及刷新事件与停写只查回执，MobileTrip 保留 #296 按人留货。普通行程档案客户同样走绑定的 MultiDraftEditor，不再单商品代建；仅账号客户明确以 accountId 走 #329 V94 服务端商品草稿，历史可续录，旧改单保持。依赖 #329 先上线。按上文 §8 仅核对改动组件类型、交互、390 四语及 767 和 1280 预览。验证普通行程一件或多件同单、账号断线恢复及续录、停用、旧改单与过期确认挂点。CheckoutEmailVerification.test.tsx:14 由 PM 跟踪，不重跑旧 CI。

首轮浏览器中 #296 的 /counts 收到通用空数组，缺少 reserved 字段导致访问 p0 失败。补齐合成留货数量与权限响应，仅继续尚未执行的手机录单交互。

账号回执截图底部出现 Invalid Date，V94 没有更新时间。打开既存记录只展示版本，不生成时间提示。仅补账号重开区域的类型、截图和旧改单挂点，其他视觉与提交证据有效。

### 本轮结果

* 主线 13ba4449，#310 的按包展示和创建事件与 #323 的暂停只查回执同时保留。#296 的权限和留货入口沿用。手机「创建订单」复用 MultiDraftEditor，移除未选单时的旧 create 逻辑，旧改量和状态操作仍用 change。
* 普通档案使用 #329 multi-drafts，账号只在普通行程明确 accountId 时使用 #329 V94，手机创建校验行程成员来源，列表按 tripId、accountId、无 profileId、未提交及可用状态过滤。仅账号限按件、正整数手动日元价，不自动建档或绑定。服务端未接通时不回退单行。#330 与本分支共享编辑器文件，合并需保留 scoped.account、在途账号创建和停用查回执。
* 按项目配置取 MobileTrip、MobileTripPolling.test、MultiDraftEditor、DraftSubmission、MultiDraftLines、tripAccountDraft 的 TypeScript 诊断，均 0。Vitest 仅过期确认 1/1。Playwright 合成 LEGACY，390 键盘进入，两行核对自动保存一次，关闭恢复焦点，续录只见同客户同行程，停用暂停、恢复后只提交一次并刷新。账号单品关闭自动保存，重新加载后续录，同一版本提交丢响应后查询得到原单，POST 一次。旧改量弹窗正常打开。修复后账号摘要未显示无效日期。四语 390、767、1280 组件预览无横向溢出，767 按钮 44px、记录 70px、圆角 8px。替换 8 张截图并加账号截图。未实机、真实服务联调或生产验收。先合 #329 及迁移，再部署手机入口。

## #323 a8964159 整合主线 bbf832b8

#318 重布局手机工作区，#329 上线普通行程、V94 与停用保护，#330 改用统一创建和连续选品，旧挂点及截图失效。PM 授权仅本分支整合 TripAdmissionTest、TripCustomers、MobileTrip 及共享编辑器。保留按人绑定、进行中行程准入、账号续填与暂停查回执。最小验证为实际受影响的行程准入用例、改动组件类型和按人交互、390 安全区六户五导航、连续选品并自动保存核对、回执名称价格、账号续填，沿用上文 §8 及未变的 #329 统计、停用和 #330 独立入口证据。停用仍按原保护，PM 独占 CI 发布。
TripCustomers 自动合并保留 #329 start 成员核验和 canPlaceOrder，view 增加 effectiveMode；仅验 TripAdmissionTest.expiredPublishedTripStillConfirmsExistingOrder、realSubmissionAllocationStopAndReplay 及 MerchantWorkflowIntegrationTest.accountOnlyMultiLineAndTripEntry。前端 node_modules 缺失，复用相同 package-lock 的 95cf 依赖副本。
首次类型检查发现新增账号初值可为空，MultiDraftEditor 的 useState<number> 不接受 undefined。显式标注可空，仅重验该文件。其余六文件诊断为零，过期确认 Vitest 1/1 已过。

Maven 三项 3/3 通过。Playwright 390×844 模拟上 47 下 34 安全区，首屏 7 户及 5 导航，按人展开键盘新建、连续选同规格牛奶及红茶、自动保存、恢复焦点、同人同程续填、停用后恢复提交与旧改量入口通过。核对及回执可见 430 和 550 日元。账号行程创建、手动价、稍后继续、重载恢复、提交响应丢失后停用查原单，仅一次提交。截图显示抽屉关闭按钮顶边 12px 落在 47px 安全区内。仅修正抽屉顶部，沿合成路径更新受影响的窄屏截图与顶部、溢出检查，复用首屏和桌面及业务结果。
修正后 390 四语及 767 抽屉关闭按钮均在安全区内，无横向溢出。767 按钮 44px、记录 70px，圆角 8px。1280 为组件预览。#330 的 DraftSubmission 与 MultiDraftLines 直接采用主线，去除重复 tripAccountDraft，V94 复用 earlierDraftApi。未验实机、浏览器连接真实后端或生产。
