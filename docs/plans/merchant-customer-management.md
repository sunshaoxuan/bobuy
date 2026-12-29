# 客户管理与离线客户档案

云端 bobuy 从 sunshaoxuan/bobuy 的 origin/main（d3f55efcba42fe04597006592d283b87695360c3，与给定基线一致）创建 feat/merchant-customer-management。实施前未发现同任务记录或在跑的测试。只提交非草稿 PR 至 main，检查跟踪、合并、CD 和上线黑盒由本机 PM 负责。

## 授权范围、修改点与最小验证

|修改点|验证|
|---|---|
|V68 增量扩展 bb_merchant_customer_profile，数据库生成唯一编号，保留 UUID、订单及账号关联|隔离旧表迁移用例验证存量与旧版插入、唯一性、引用保留|
|MerchantOrderDrafts 与商家档案接口增加可空电话、地址和社交列表、编辑，复用商家锁及作用域|MerchantWorkflowIntegrationTest 定向方法覆盖无订单建档、同名、重试、增改清空、编号稳定、无效输入、跨店隔离，订单不含联系方式|
|保留本店订单账号范围、验证邮箱及商家确认后手动一对一关联，注册独立|同类关联方法验证未确认、未验证、越权、重复绑定、资料保留；前端验证可选范围|
|原入口及标题改客户管理，四语区分档案和注册账号、空态与编号，复用工作台组件；代客开单标签和编号|定向 Vitest 覆盖校验、失败保留、建档、编辑、多条增改移除、清空和重载、两类客户与确认关联、开单选择及快速建档；后端复用快速建档重试方法|
|改动区域响应式与可访问性，按指南写回实测模式|Playwright 合成数据，390×844、1280×800 关键状态截图与计算样式，四语 390/767 换行、键盘和溢出检查|

不扩展账号、注册、订单流程、历史业务数据、个人地址簿、删除、导入或营销。不接触生产，不发送外部消息。复用云端缓存和项目门禁，失败或输入改变才记录原因并最小重跑。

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

- Maven 离线缓存，定向 5/5 通过（含 V66→V68、旧写入、联系方式不入订单、关联和隔离）。
- 前端首次 `npm test -- src/pages/__tests__/MerchantCustomers.test.tsx`，档案生命周期通过。另两条涉及 Select，jsdom 的 nwsapi 无法解析 Ant Design 选项样式选择器（SyntaxError）。仅对选择器沿用 Orders.test 的替身，重跑失败的关联和开单两项，真实控件由 Chromium 验证。
- Vitest 用 `-t 'keeps registered|shows the profile'` 两项通过，连同首次生命周期共 3/3。
- 首次 Playwright 在 390px 开单选中后同时命中 aria-live 和可见文本，严格定位中断。390px 建档、编辑、关联原图显示非错误态的 Ant 默认红边。改为仅定位选中项，修正输入和选择器焦点色，补录这三个受影响状态与未完成组合。复用已通过的 390px 清空重载截图和测量。

### 实际命令

```sh
cd backend && JAVA_HOME=/workspace/.bobuy-tools/temurin-17 /workspace/.bobuy-tools/apache-maven-3.6.3/bin/mvn -o -Dmaven.repo.local=/workspace/.bobuy-tools/m2 -Dtest=MerchantProfileMigrationTest,MerchantWorkflowIntegrationTest#profileLifecycleIsPrivateAndIdempotent+draftRetriesSerializeAndNeverCreatePublicOrdersOrAccounts+offlineDraftCanBecomeAFormalOrderWithoutAUserOrPublicAlias+linkingRequiresVerifiedAccountWithCurrentMerchantApproval test
cd ../frontend
npm test -- src/pages/__tests__/MerchantCustomers.test.tsx
npm test -- src/pages/__tests__/MerchantCustomers.test.tsx -t 'keeps registered|shows the profile'
npm run dev -- --host 127.0.0.1 --port 5187 --strictPort
# 另一个云端终端，frontend 目录
node scripts/merchant-customers-browser.mjs
```

修正后从标准输入执行同一脚本（`node --input-type=module`），运行时读回首轮 390px 的 cleared 记录并跳过该已通过步骤。仓库保留可单次生成完整证据的脚本。未预跑全量或 CI。已停止任务用 Vite，保留共享依赖、测试产物及下列正式证据。

### 浏览器证据

Chromium 156，真实工作台路由和组件，Playwright 拦截 API 使用合成数据。键盘 Enter 建档、Tab 聚焦、方向键和 Enter 选择账号，开单实际选中档案。四语 390/767 的编辑与关联页面及简中 1280 均无横向溢出。24 组状态测量无错误。原图已查看。[计算样式和实际加载的 Vite 模块 SHA-256](../reports/evidence/merchant-customer-management/measurements.json) · [生成脚本](../../frontend/scripts/merchant-customers-browser.mjs)

沿用工作台卡片和 Ant Design 表单，卡片圆角 18px，档案控件圆角 8px、高度至少 44px，聚焦使用 2px 棕色外框。≤767px 每条资料独立成组，字段纵向排列。自动审批因共享文档超出任务范围拒绝追加指南章节，实测模式仅记录于本计划。

|状态|390×844|1280×800|
|---|---|---|
|仅名称建档|[390](../reports/evidence/merchant-customer-management/create-390.png)|[1280](../reports/evidence/merchant-customer-management/create-1280.png)|
|补录电话及两条地址、两条社交账号|[390](../reports/evidence/merchant-customer-management/edit-390.png)|[1280](../reports/evidence/merchant-customer-management/edit-1280.png)|
|保存重载、档案与注册账号、手动选择|[390](../reports/evidence/merchant-customer-management/profiles-390.png)|[1280](../reports/evidence/merchant-customer-management/profiles-1280.png)|
|清空选填项后重载|[390](../reports/evidence/merchant-customer-management/cleared-390.png)|[1280](../reports/evidence/merchant-customer-management/cleared-1280.png)|
|开单选择区域|[390](../reports/evidence/merchant-customer-management/draft-390.png)|[1280](../reports/evidence/merchant-customer-management/draft-1280.png)|

### 兼容性与交接

V68 为原表增加自增 bigint、唯一索引和可空 contact_json。编号显示为 C 加至少六位十进制数字，允许跳号。原 UUID、关联、订单引用保持原值。旧写入省略新增列即可获得编号，回退旧应用保留新列。先迁移和升级后端再使用新前端。迁移为隔离 H2 PostgreSQL 模式执行 SQL，未在真实 PostgreSQL 上测 DDL 锁和耗时。新增 identity 可能重写表并占用排他锁。

地址和社交账号各最多 20 条，电话最多 40 字符，允许数字、空格、括号、短横线及开头的 +。编辑按整份档案保存，未提供并发冲突合并。新联系方式仅在商家档案接口读写。开单继续用 UUID，注册账号不会自动关联。端到端截图使用合成响应，持久化和权限由后端测试验证。GitHub checks 与后续交付由本机 PM 跟踪，云端不合并、不发布。

### PR #261 · PM 回归修复

- 失效证据：候选 `3f52d207` 的 MerchantDraftPanel 未提交草稿行移除了基线中的 `draft.id.slice(0,8)`。同一档案 C000025 同一行程 East 的两份草稿都显示为「Sam · 档案编号 C000025 · East」。原用例返回空草稿列表，未覆盖此差异。
- 最小修改：仅恢复该行的草稿短号，保留档案编号，禁止用档案 UUID 作展示。现有开单用例补入两份同档案、同行程草稿并分别断言短号。
- 最小重跑：在 frontend 执行 `npm test -- src/pages/__tests__/MerchantCustomers.test.tsx -t 'shows the profile number but submits UUIDs and preserves quick creation in the draft panel'`。复用其余 PASS 和截图，不改共享指南，不运行 CI 套件。
- 结果：Vitest 1 通过、2 跳过。两行分别显示 119a502a 和 87cab163，均保留 C000025，未显示档案 UUID 前缀。原有选择、提交 UUID 和快速建档断言通过。

### PR #261 · 同步开单测试的英文标签

- 失效证据：PM 反馈候选 `ca38cc9d` 的 [PR checks 52546605214](https://github.com/sunshaoxuan/bobuy/actions/runs/52546605214) 仅前端 Vitest 失败。Orders.test.tsx 仍按 `Internal alias` 查找文本框，MerchantDraftPanel 使用的 `customers.name` 英文为 `Customer name`。
- 只同步该用例的文本框标签，保留草稿参数与未创建正式订单的断言。复用其余 PASS，仅在 frontend 执行 `npm test -- src/pages/__tests__/Orders.test.tsx -t 'saves a draft from the trip and internal alias without invoking formal order creation'`。
- 结果：Vitest 指定用例通过，另 4 项跳过。产品代码和共享指南未改动。

## 客户列表密度改版 · main 9087bc2038102ae67363f03d163e9d919a5bae45

本机 PM 授权云端单人修改前端 /admin/customers 列表、直接相关局部样式、四语、用例与新路径证据，提交推送并创建面向 main 的非草稿 PR。保留表单业务、接口与数据，不涉及后端、开单、公共样式与规范、其他页面、生产或新增业务入口。检查跟踪、合并、发布和生产验收由本机 PM 接手。

|修改点|最小验证|
|---|---|
|标题与新建同排，提示移入新建态，实际数量，档案语义表格、手机小卡、注册分区|MerchantCustomers 列表用例核对空态、错误、数量、身份和状态。合成同名异号、无电话日文地址、长地址、多地址和多社交资料，用原 Playwright 脚本 --list-only 拍摄 1280×800、1024×800、390×844 默认及展开态，查看原图，核对 §7.1/§9 尺寸和四行密度。|
|精简、展开收起、四语提示与上下文操作|同文件定向验证多值读全、保存回显、取消、确认及手选账号关联。浏览器检查键盘和触控、编辑及关联对象、四语 390/767、带 232px 侧栏的 768px 窄桌面及溢出遮挡。|
|证据和交接|新目录 docs/reports/evidence/merchant-customers-compact，保留旧证据，复用无关 PASS。排除开单用例，不预跑全套 CI。|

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

### 列表实拍修正范围

- 首轮四语 390/767 共 24 组状态通过。1280 与 1024 默认表高 294px，但 1024 首列使用 max() 在固定表格未按预期分配，短地址尾号换行、关联号省略。768 的编号折行使行高达 75px。仅调整 768–1099 桌面分列，给窄桌面编号保留宽度。
- 桌面图标的透明热区延伸 2–4px 导致旧检查按按钮和工具组 scrollWidth 报空字符串，数量与图标及所在操作组一致。改为测量热区相对单元格边界和相邻按钮的实际位置。仅补测 1280/1024/768 的三个失败状态，复用移动端记录、1280 原图、已通过的编辑和关联提交断言、Vitest 结果。

### 本批结果与交接

```sh
cd frontend
npm test -- src/pages/__tests__/MerchantCustomers.test.tsx -t 'validates, retains|shows compact profiles|shows a profile load error|keeps registered'
npm run dev -- --host 127.0.0.1 --port 5187 --strictPort
# 另一个 frontend 终端
node scripts/merchant-customers-browser.mjs --list-only
```

- Vitest 4 通过、开单 1 跳过。Chromium 156 在本地真实路由拦截 API，首轮提交命中 C000126 对应的 UUID 和所选 701，编辑也进入 C000126，已检查取消、键盘提示、触摸及单条长地址读全。桌面按上节限定通过 `python3 - <<'PY' | node --input-type=module - --list-only` 从标准输入执行脚本，仅保留三档桌面列表、展开和选中账号后的测量，合入 24 条有效移动记录，不重跑已通过的提交。合计 33 组状态无溢出或热区重叠。
- 1280、1024、768 均为 232px 侧栏、40px 头像、64px 行高，含表头四条共 294px。桌面图标正圆 32px，手机 44px。已查看[1280 默认](../reports/evidence/merchant-customers-compact/list-1280.png)和[展开](../reports/evidence/merchant-customers-compact/expanded-1280.png)、[1024 默认](../reports/evidence/merchant-customers-compact/list-1024.png)和[展开](../reports/evidence/merchant-customers-compact/expanded-1024.png)、[768 默认](../reports/evidence/merchant-customers-compact/list-768.png)、[390 默认](../reports/evidence/merchant-customers-compact/list-390.png)和[展开](../reports/evidence/merchant-customers-compact/expanded-390.png)。手机按 390×844 视口截全页。
- [计算结果](../reports/evidence/merchant-customers-compact/measurements.json)中 mobileAssets 和 assets 分别来自首轮和桌面补测时加载的 Vite 模块。实拍后仅给展开规则加档案行作用域，保持该行样式，并将新增表格测量限定于 --list-only，复用上述 PASS。已停本批 Vite。未测试真实持久化或生产，未运行开单、后端及全量检查。由本机 PM 跟踪 PR checks、合并、发布及生产验收。

### #262 后续 · 2048px 客户列表宽屏对齐

- 本批授权基于远端 main `327641c757a18c01b3fa43568bb80e68b702870d`，单独分支与非草稿 PR。沿用本计划已附的第 8 节标准验收条款。仅修改 /admin/customers 列表的宽屏局部 CSS、此记录与新证据。不改全局、公共规范、其他页面、表单、组件行为或接口，不操作生产。
- 反馈为 2048px Safari 右侧留白 648px。仅当 232px 侧栏与两侧 40px 内边距之外可用宽度超过 1040px，且存在列表标题时，解除档案区与所在 merchant-content 的上限（基础 1600px，后续样式为 1640px）。保持工具栏对齐、客户名与地址优先分配可用宽度、操作列紧凑，表单继续沿用原宽度。
- 最小验收：复用现有 Vite 与 Playwright 依赖，仅在 2048×1024 合成长日文地址、多数无电话及同名档案，实拍并测量侧栏、左右边距、工具栏与新建/档案/已注册区边缘、列宽、行高、横向溢出及正确编辑后取消。旧 390/1280 和列表单测沿用 #262 PASS，不运行 CI 套件。由本机 PM 跟踪检查与发布。

在 frontend 执行 `npm run dev -- --host 127.0.0.1 --port 5187 --strictPort` 与 `node --input-type=module`（标准输入一次性 Playwright，API 全部本地拦截）。Chromium 156 [实拍原图](../reports/evidence/merchant-customers-wide-2048/list-2048.png)已查看，[计算结果和实际加载模块 SHA-256](../reports/evidence/merchant-customers-wide-2048/measurements.json)通过。7 条合成档案中 6 条无电话。侧栏 232px，列表和注册区 x272–2008，两侧各 40px，新建与工具栏同一右缘。列宽按客户、地址、联系方式、操作依次为 433.5、902.5、250、148px。各行 64px，无横向溢出。同名小林 C000126 的大阪地址正确，编辑宽 1040px，取消恢复 1736px 列表。未运行 Safari 实机或生产验证，已停止本批 Vite。

### PR #263 追加 · 客户档案排序

- 已核对 GitHub PR head、远端和本地均为 merchant-customers-wide-327641c7 的 `1d19b27bcbe512eb83972012a3f8a926cd19ac84`。授权仅在同一分支追加 /admin/customers 档案排序、四语、局部样式、定向用例及证据。保留宽屏修复和注册账号顺序。沿用本计划已附第 8 节条款。不改后端、接口、数据、表单业务、全局样式与公共规范，不另开 PR、合并或发布。
- 排序按钮紧邻档案标题，初始编号降序使较新编号在前，换字段升序，再点反向。名称和首条地址按当前语言自然排序，空地址始终最后，同值固定按编号升序区分。仅排序档案数组副本，不动地址顺序。选择保留在当前页面，编辑返回仍生效。
- 最小验证：只运行 MerchantCustomers 新增排序用例，覆盖三字段双向、2/10、同名、首地址和空值、源数组及注册顺序、展开与手动关联对象、编辑和返回。Playwright 拦截 API，实拍合成数据 390、1280、2048，测四语 390 小屏、方向、触控和键盘焦点、无溢出、宽屏对齐。复用其他 PASS，不预跑 CI。

#### 排序验收结果

```sh
cd frontend
npm test -- src/pages/__tests__/MerchantCustomers.test.tsx -t 'sorts profiles'
npm run dev -- --host 127.0.0.1 --port 5187 --strictPort
# 另一个 frontend 终端使用标准输入一次性 Playwright 脚本
node --input-type=module
```

- Vitest 排序用例 2 通过，其他 5 跳过。冻结输入数组，核对三字段双向、同名编号、数字 2 与 10、首条地址及缺失和空白地址。排序后注册顺序不变，展开、关联提交和编辑均指向指定的同名档案，取消后仍为地址降序。
- Chromium 156 本地合成数据共 7 个排序状态通过。[390 名称升序](../reports/evidence/merchant-customers-sort/name-390.png)、[390 英文](../reports/evidence/merchant-customers-sort/name-en-390.png)、[1280 地址降序键盘焦点](../reports/evidence/merchant-customers-sort/address-1280.png)、[2048 编号降序](../reports/evidence/merchant-customers-sort/number-2048.png)原图已查看。[计算与模块摘要](../reports/evidence/merchant-customers-sort/measurements.json)记录四语 390 触控、1280 Tab/Enter/空格切换和 2048 默认状态。按钮 44px 高，8px 圆角，键盘 2px 焦点环。四语按钮均同排，无横向溢出，英文按钮组在标题下方。桌面行高 64px，2048 表格 x272–2008，注册区、新建与工具栏右缘仍对齐。
- 排序选择仅保存在当前页面，刷新后回到编号降序。已停用本批 Vite，复用原宽屏表单和其余无关 PASS，未在 Safari 实机或生产复测。
