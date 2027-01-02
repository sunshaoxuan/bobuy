# 后台视觉整改 · 分类与推荐

用户授权本机 647f/visual，sunshaoxuan/bobuy ccb6462c。仅 CategoryPathImport 文件、预览、确认状态，CategoryTreeManagement 树层级、操作和弹窗，Recommendations 后台列表与编辑、平台管理员差异。先看合成数据画面，按实测缺陷调整页面及局部样式。禁止改商城、全局样式、权限、邮件、真实数据或发布。PM 独占门禁与交付。

最小验证为本地 Vite 5716 仅使用模拟接口，逐页比较 390×844、767 断点、1280×800 和四语窄屏，测量改动区控件、长名、内部码和溢出。导入核对预览、禁用与输入变动，树核对层级、禁删与编辑，推荐核对列表、编辑、角色与防误操作。仅检查相关类型和行为。停用可回退本批页面和样式。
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


首次本机 Vite 请求超时，未生成页面，现场 load average 603.69。待服务响应后延长脚本等待，仅继续缺失画面。

390 初检：长文件名超出上传框，四张计数卡合计约 304px，预览结果在横向表格末端。树根名称重复，移动弹窗缺少操作对象，结构说明出现 ID。推荐空封面占 224px，缩短列表可扫读空间不足。按页局部修正。PM 指定检查 categoryTransfer.help、issueDate.reviewer、rec.item.catalog_version，保留导入文件契约与版本校验。
推荐编辑初检的合成评价响应缺少 distribution，修正为零评价分布，补入所属商家和已核日期数据。只补编辑、日期与关联商品画面。

推荐关联卡实测名称截断、可见版本 9456，编辑页有 24px 分页和 16px 勾选区。日期区未呈现审核编号。计划调整语言名、长标题、卡片和触控区，解除关联前明确商品并验证取消。模板导出原会把商品编号和校验串写进输入框，改用原结构 JSON 下载，检查下载字段与原输入保留。仅本地模拟。

390 首轮复核：两个模板下载字段与草稿保留、推荐解除取消和编辑已通过。Ant 上传样式优先级导致长名仍省略、移除需悬停，结构分页内链 42px，移动弹窗重复上级路径。来源摘要重复展示校验串。仅重取受影响文件、预览、移动、日期，补测其余尺寸和语言。保留来源校验输入，已存摘要用可展开的核对详情。

定向类型检查首次 TS18048，结构预览列提取到渲染分支外后需显式判空。补可选链，仅复核三个入口依赖类型和对应预览。行为测试限分类导入与树、语言、来源日期、商品档案和发布门槛，单 worker。

沿用 PM 的字段名排查。后端结构预览可能返回 Invalid or duplicate ID、sortOrder 或 Invalid name 加语言代码，映射预览可能出现 KEEP、ASSIGN 和 version。图集预览会显示 append / replace，非法 JSON 会暴露解析器错误。仅调整这些展示分支，文件和请求保持原样。补负例验证禁用、错误提示及图集预览，保留已通过的普通页面。

繁中 390 改名实拍截到弹窗过渡，英文长名称单行截断。名称改为自动换行，保持单行提交语义。等待弹窗动画结束后取消，只补改名及未完成画面。

CategoryPathImport 的 flags 测试导出未匹配行时，旧下载替身返回 undefined，新增失败反馈的 catch 触发未捕获 TypeError。按真实 authenticatedDownload 的 Promise<void> 契约调整该例替身，保留原断言，仅复跑此例。类型修复后定向 tsc 已通过。

结构无效行用例取到旧语言包，返回 categoryTransfer.invalidKey 等键名。首次单测在 21:27:34 载入语言包，新增词条于 21:29:13 写入，源文件已核实。仅用完成后的语言包重取 false 用例，保留有效预览和其他通过结果。

繁中改名自动扩展后，短名称被组件行内高度压到 32px。弹窗文本框限定最小 44px，仅补该状态。原繁中关闭时焦点未进入弹窗导致拦截，改用实际关闭按钮，等待关闭完成后继续预览。

1280 首拍页面未溢出，但分配表内宽度 1126px 超出 920px 内容区，原因列在右侧被切断。仅改桌面列宽与内边距，复测桌面预览内部宽度并补平台抽屉实拍。

负例两条未匹配沿用了正常样本的推迟及新增计数，修正合成计数后只补负例画面。平台抽屉扫描返回 17px 文本链接，补测所在菜单行、链接伪元素及实际边缘点击范围，不改全局导航。

## 本地结果与交接

[实拍索引与计算样式](../reports/evidence/visual-content/README.md)含修前 7 张和修后 74 张。简中 390 首张推荐卡高度约 507px 降至 305px，长名完整换行，关联商品状态保留业务核对提示。分类导入计数两列，移动端逐行呈现结果与原因，1280 表内横向溢出为 0。平台抽屉只提供分类相关入口，未显示商家推荐。分类导入菜单行实测 248×46，边缘命中。共用页脚仍显示商家账户，交 PM 协调全局导航。

- 只运行对应 8 个文件，Vitest 单 worker，首轮 91/92 加一项未捕获异常。按上文分别复验两个受影响用例均通过，合计覆盖 92 项，无全量重跑。来源 47、推荐发布 16、档案选择 9、导入 7、树 8、语言切换 2、结构 2、多语导入 1。已见 React Router 迁移提示及 Ant 静态弹窗上下文警告。
- 三入口及直接依赖的 TypeScript 检查通过。四语保留 CSV、JSON 原格式及校验，导出图集和多语模板下载 JSON 文件，不覆盖草稿。按模拟下载检查货号、商品及文章对应关系。非法 JSON、图集替换预览、未匹配禁确认、推迟编辑作废预览、禁删、解除关联取消均用本地数据。审核编号不渲染，原始商品版本只用于请求和校验。
- [本地复验](../../frontend/scripts/visual-content.mjs)从 frontend 运行。复用 Vite 127.0.0.1 端口 5716 和匹配的 Chromium，可通过 CHROMIUM 指定浏览器。执行 node scripts/visual-content.mjs 后接单一目标，例如 en-US390 或 zh-CN1280。另用 --invalid 查看负例，--menu 查看平台菜单。默认覆盖主矩阵。脚本拦截接口，仅允许合成读取及预览。收尾合并分段选项并加入断言后做语法检查，截图和行为结果沿用对应分段执行。
- 本地模拟不涵盖真实文件解析、真实账号授权、生产写入、真机和完整无障碍审计。未改商城、后端及全局样式。自动检查、二次视觉验收和统一发布由 PM 负责。停用时回退本批后台组件、四语及局部样式，无迁移。

## 组合树导入复验

组合基线 12655f13 合并 #344 后，图集及翻译共用 CatalogImportText 和 downloadCatalogText。#345 脚本原 103、156 行附近依赖旧文本框、按钮次序和 localization.json，已不适用。只适配脚本，新增独立入口，在 390×844 简中用合成粘贴事件验证两处异常提示、有效预览、下载 gallery.json 与 translations.json 字段及导出后输入保留。禁止读取系统剪贴板或提交业务写入。复用其他证据，不跑完整脚本，不改应用。仅本地增量提交，交 PM 组合。

在 frontend 执行 node scripts/visual-content.mjs --imports 一次通过。两个入口均用 DataTransfer 和 ClipboardEvent 传递合成文本，未触发系统读取。无效 JSON 显示业务错误且无预览。有效内容导出后仍能预览图集替换和简中、繁中、英文译名，清除后预览消失并禁用。已核对 gallery.json 的商品匹配、货号、追加模式和空图片列表，以及 translations.json 的商品匹配、原文校验、所属文章、货号、原名、规格、描述及三语模板。图集未勾选时保存禁用。无真实写入，未跑完整矩阵。

[图集异常](../reports/evidence/visual-content/after-zh-CN-390-gallery-invalid.png) · [图集预览](../reports/evidence/visual-content/after-zh-CN-390-gallery-preview.png) · [翻译异常](../reports/evidence/visual-content/after-zh-CN-390-translations-invalid.png) · [翻译预览](../reports/evidence/visual-content/after-zh-CN-390-translations-preview.png) · [计算样式](../reports/evidence/visual-content/imports.json)

四张画面的页面横向溢出为 0，抽查控件均达到 44px。组合视觉待 PM 处理：翻译预览表可视宽度 328px，表内需横滑 322px 才能读齐各语言，超长原名首屏只见部分文字。当前 Chromium 的图集原生文件按钮显示英文 Choose Files，图集管理下拉选中长名省略。未改应用或作整体视觉通过结论。

## PM 二验退回修复

基于 f4d8a2ac。按上文实拍与本文件第 8 节，仅修推荐后台的翻译预览表内横滑 322px、图集文件原生英文按钮、图集管理当前商品长名省略。保留字段、校验、保存与上传路径。最小验证为合成翻译预览、图集本地化多选与长名切换，覆盖四语 390、简中 767 和 1280，检查表内滚动、名称和触控尺寸，定向检查两个组件类型。原粘贴异常、模板下载等证据复用。停用可回退本次增量，PM 统一交付。

两个组件定向 tsc 通过。首次布局脚本在页面初始化时报 Cannot read properties of null (reading 'useState')，无有效画面。共用依赖下的 Vite 预打包目录正在更新，隔离本树预览缓存并对 React 去重，仍复用已匹配依赖。只继续缺失的布局检查。

### 退回复验结果

局部缓存下执行 frontend 内 node scripts/visual-content.mjs --import-layout 通过。390 翻译表内横向溢出由 322px 降至 0，按货号、日文原名与三语译文纵向排列，规格换行保留。宽容器仍为五列表。四语按钮均经回车唤起多选，PNG、JPEG 文件名完整列出。检查下拉选项与选中名称，切至主档商品后长名仍完整。12 个样本的文档横向溢出均为零，未检出小于 44px 的受测控件。未提交保存或上传，未触及商城。上文组合初测的三项问题由本节覆盖，PM 负责合并和最终验收。

[计算样式](../reports/evidence/visual-content/import-layout.json)

|视口|图集选图及长名|翻译预览|
|---|---|---|
|zh-CN-390|[实拍](../reports/evidence/visual-content/after-zh-CN-390-gallery-layout.png)|[实拍](../reports/evidence/visual-content/after-zh-CN-390-translations-layout.png)|
|zh-TW-390|[实拍](../reports/evidence/visual-content/after-zh-TW-390-gallery-layout.png)|[实拍](../reports/evidence/visual-content/after-zh-TW-390-translations-layout.png)|
|ja-JP-390|[实拍](../reports/evidence/visual-content/after-ja-JP-390-gallery-layout.png)|[实拍](../reports/evidence/visual-content/after-ja-JP-390-translations-layout.png)|
|en-US-390|[实拍](../reports/evidence/visual-content/after-en-US-390-gallery-layout.png)|[实拍](../reports/evidence/visual-content/after-en-US-390-translations-layout.png)|
|zh-CN-767|[实拍](../reports/evidence/visual-content/after-zh-CN-767-gallery-layout.png)|[实拍](../reports/evidence/visual-content/after-zh-CN-767-translations-layout.png)|
|zh-CN-1280|[实拍](../reports/evidence/visual-content/after-zh-CN-1280-gallery-layout.png)|[实拍](../reports/evidence/visual-content/after-zh-CN-1280-translations-layout.png)|
