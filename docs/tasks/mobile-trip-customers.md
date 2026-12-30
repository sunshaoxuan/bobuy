# 采购行程手机网页客户选择

从 sunshaoxuan/bobuy origin/main 5b55df8b4e6f1b63367f0df7cf48e1c382cd78c5 创建任务分支，因远端已有 codex 改名为 codex-trip-mobile-customers。仅手机采购工作台行程客户、档案返回、空按人入口。保留五项单行导航、现有权限和 join 接口，不建单，不改桌面、iOS、后端及其他业务。交付 main PR 后由本机 PM 跟踪 CI、审查与发布。

## 改动和最小验证

- 商家档案通讯录按 profile.id 勾选整行，验证同名和关联账号、推导组不算成员、已加入禁选、姓名编号即时筛选、取消与跨搜索、轮询保留、换行程清空、结束和权限。
- 次要入口打开档案，验证关闭返回原列表保留选择、新增可选、空按人直达。
- 带人数的单次确认，验证限并发、防连点、部分失败保留和刷新重试去重、离线、换行程隔离、成功按人核对。
- 仅定向测试及 Playwright 合成接口。390×844 中文至少八条含同名、长名、已加入，未选、多选、编辑、成功按人完整视口实拍。四语、窄屏、767 和 1280×800 仅查相关区域，按 §9 记录计算样式并检视密度、对齐、触区、换行、遮挡、安全区与长列表。无全量检查。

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

首拍发现标题下边距影响对齐、弹窗主色继承商城红，调整标题和弹窗后仅更新受影响截图及尺寸。首轮未包含业务断言及四语测量。
Playwright 并行打开本地 Vite 时中文与交互入口 5 秒导航超时，尚未执行断言。导航等待改为 45 秒并串行补缺。

批次已验证 4 人、并发峰值 3、失败 1 人只补 1 次、按人 6 组。后续脚本把原订单状态按钮误计为建单，改用“代建订单”文本检查并以成功后的相同成员继续按人截图及剩余用例。桌面合成 HUD 缺少金额导致 NaN，补零后只重拍桌面。编辑聚焦边框实测仍为红色，限定弹窗输入框优先级，更新编辑实拍与对应计算值。
两条定向单测初始化时误清除了预设 join mock，改在每个用例开始前重置，仅重跑该文件。输入焦点仍红，检查命中样式后再更新弹窗证据。
红框只在四语 390px 点击坐标覆盖输入框时出现，补触屏 hover 规则，仅重测四语 390 编辑。补长列表末尾提交、短视口及成功当次直接截图证据。

## 验收结果

- 在 frontend 运行 `node_modules/.bin/vitest run src/pages/__tests__/TripClientPicker.test.tsx`，2/2 通过。覆盖响应丢失、其他会话已经加入、离开行程后停止队列与旧页面跳转。
- 本地 Vite + Playwright Chromium 拦截 API，15 份合成档案，2 位原成员。两个林晓分别为 C-1022 和关联账号的 C-1023，既有订单 #300 只推导分组。键盘空格、勾选取消、姓名及编号筛选、编辑返回、新增后选中、15 秒轮询、离线恢复、空按人入口、换行程、已结束、403 拒绝、bookable=false 均通过。无订单写请求。
- 快速双击 4 人只发 4 次 join，峰值 3，409 后仅留 C-1023，重试只发该项，按人 6 组。另一次从长名单末尾直接提交 4 人后在按人页实拍。末行底部约 743px，底栏起于 783px，确认按钮 y=82px。390×440 短视口可滚动至保存。
- [全部 PNG 和计算样式 JSON](../reports/evidence/trip-picker/) 含四语 320、390、767 及中文 1280 桌面对照。检查页面宽度等于视口，五按钮单行，表单与名单无横溢。390×844 首屏 8 行完整可见。以下记录含尺寸、最小尺寸、圆角、边框、背景及阴影。

|完整视口|计算样式|关键实测|
|---|---|---|
|[未选](../reports/evidence/trip-picker/zh-CN-390.png)|[JSON](../reports/evidence/trip-picker/zh-CN-390.json)|搜索 250×44，确认 100×44，间距 8，圆角 8，标签 306×60，编辑 44×44|
|[多选](../reports/evidence/trip-picker/selected.png)|[JSON](../reports/evidence/trip-picker/selected.json)|选中行 #f0efe9，选框 #2d2926，主按钮 #252529，无阴影|
|[编辑](../reports/evidence/trip-picker/edit.png)|[JSON](../reports/evidence/trip-picker/zh-CN-390-edit.json)|输入 338×44，保存 88×44，圆角 8，无阴影|
|[按人](../reports/evidence/trip-picker/people.png)|[JSON](../reports/evidence/trip-picker/people.json)|激活导航 71.61×44，圆角 8|
|[桌面对照](../reports/evidence/trip-picker/desktop.png)|[JSON](../reports/evidence/trip-picker/desktop.json)|1280×800 仍为桌面采购执行，未挂载移动选择器|

限制为合成接口和 Chromium 视口，未连接生产、未验证真机软键盘或刘海安全区。离线选择限当前打开的选择器，切行程或整页重载不保存。已发出的 join 可能在离开后完成，仍限定原行程。未执行全量测试。CI、审查、合并和发布由本机 PM 处理。

## PR #266 PM 复查

基于 68b3324 原分支。读取 GitHub reviewThreads 时没有未解决评论，自动审查摘要仍在运行。仅以下输入变化需要补测，复用前版其余证据。

- 未选禁用「加入行程」，选后带人数，处理中明确加入中。四语 320、390、767 仅测搜索和动作布局、状态与中文实拍。
- 15 秒轮询可能使提交前后读取过期，定向模拟延迟和乱序响应，验证仍写一次、旧数据不覆盖、成功转按人。
- 部分失败被过滤或位于长名单末尾，验证失败项、提示与重试直接可见，重试只写失败项。
轮询与重试定向用例通过，但 jsdom 报 scrollTo 未实现。为重试用例补滚动断言，仅重跑该条。
390 加载态宽度切换后 100ms 的组合尺寸断言失败，拆分输出各项几何并等待样式稳定，仅补中文加载/重试及其余语言缺项。
加载按钮 100×44、搜索 250×44、间距 8，外层 scrollWidth 含点击波纹。改测实际文案 Range 是否越界。中文 320 尺寸在过渡期间采样，补稳定值。

### 修正及证据

- 提交前后的读取持有当前请求序号，轮询与在线恢复在此期间跳过读取，之前发起的晚响应仍由序号拦截。离线事件使在途读取失效。未选复用四语加入行程，处理中按钮禁用并显示正在加入，失败后清空查询、回到顶部、失败项置顶并显示带人数的重试。
- 定向 Vitest 使用 `node_modules/.bin/vitest run src/pages/__tests__/MobileTripPolling.test.tsx src/pages/__tests__/TripClientPicker.test.tsx -t 'protects both|skips concurrent'`。两条通过，未选中的离开行程用例复用前版。前后核对分别通过 visibilitychange 触发与 15 秒计时器相同的轮询回调，确认未抢占、只写一次、转按人、晚到旧读取不覆盖。补 scrollTo 断言后单独重跑 skips concurrent 通过。
- Chromium 合成 15 人，选 5 人，搜索 C-102 隐藏第 15 位 C-1035。滚到底提交，C-1035 返回 409。搜索清空、滚动归零、首行仅该项勾选，重试只发该 ID 后进入按人。四个中文完整视口见 [未选](../reports/evidence/trip-picker/zh-CN-390.png)、[已选](../reports/evidence/trip-picker/selected.png)、[正在加入](../reports/evidence/trip-picker/joining.png)、[部分失败](../reports/evidence/trip-picker/retry.png)。[加载样式](../reports/evidence/trip-picker/joining.json) 和 [重试样式](../reports/evidence/trip-picker/retry.json) 均为搜索 250×44、按钮 100×44、间距 8、圆角 8、无阴影。
- 四语 320、390、767px 相关状态均通过，搜索占位及按钮文字未越界。320px 时搜索 186×44、按钮 94×44。各语言操作区见同目录 *-actions.json，简中未选与已选另见此前同轮的 zh-CN-*.json 及 selected.json。未重复运行无关场景或跟踪 CI。

## PRRT_kwDOQ44gus7KVvv4 慢保存

基于 a151fe5，仅将档案保存中状态传给行程客户弹窗。最小验证为慢建档时遮罩、Esc、取消均不能关闭，成功仅创建一次，慢编辑失败后保留输入、可继续修改和取消，未提交时仍可遮罩或 Esc 关闭。无样式、接口或其他流程变化，复用既有布局证据。
首次用例未计入 plus 图标的可访问名称，并在 Ant 弹窗入场动画准备时检查可见性。改为匹配名称末尾并等入场完成，仅重跑两条 slow profile。
在 frontend 执行 `node_modules/.bin/vitest run src/pages/__tests__/TripClientPicker.test.tsx -t "slow profile"`，慢建档成功、慢编辑失败两条通过，另外两条无关用例未运行。
