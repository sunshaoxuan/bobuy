# 商家地区默认运费批量录入
本地授权，sunshaoxuan/bobuy，codex-freight-grid，基线 227b1370。只改商家国家地区页及其前端批量运费读写。保留地区查找、政令市分组、权限和精确区域，不改客户约定、商城、计费、生产或后端。PM 合并后端，统一开 PR，停用可回退本次前端。
最小验证为本页及批量状态单测和相关类型，核对缺项和零、选择范围、只提交改动、版本冲突和保留输入、切换隔离及只读。用 V34 东京 62 条公开档案及合成运费在 Chromium 390 四语、767、1280 检查点击选择、连续录入、统一填充、个别修改、一次保存、截图与计算样式。复用编码表既有验证，不运行全量。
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


首轮 7 项定向测试、类型和浏览器交互通过。实拍发现 .fg-save span 误伤按钮文字，造成深底红字，限定为校验提示并区分禁用底色。仅更新包含保存栏的截图和文字色实测，不重跑已通过的成功写入。另查到连续 Tab 会跳过单行复选框和冲突按钮，改为 Shift+Tab 可回到同格勾选，冲突行走默认 Tab。刷新后若用户明确保留的金额已与现价相同，移除该行的改动。仅补对应交互和直接类型。

## 结果
基于 V34 的 47 个都道府县和东京全部 62 条，浏览器拦截 /api/fees/freight，未接后端或生产。GET 校验当前县、完整唯一范围和版本金额组合，PUT 仅提交本县实改。草稿仅按当前登录人、县保存在本页内存，跨县、切换国家和页内刷新保留，离开页面或浏览器刷新不保留。查找定位单格，不缩小本县全选范围。管理员可直接录入整数，空白表示未设，已设不能靠清空删除。采购员只读。

定向 Vitest 7 项通过，包含原选择、跨国迟到、失败重读与四项批量校验。严格类型通过。Chromium 四语 390×844、简中 767×844、1280×800 均完成先选两区填 500，再全选 62 条仅填 58 个空格，原 0 和 300 不变。Enter 和 Tab 连续修改例外 720 和 0，一次 PUT 仅 60 行，成功响应清除改动标记。另测跨县往返、采购员只读、INVALID_STATUS 保留输入，重读后逐项选择保留或使用现价，不自动提交。补验 Shift+Tab、冲突行 Tab、最新值相同去除变更和保存栏对比度通过。

[手机省县](../reports/evidence/freight-grid/zh-CN390-prefectures.jpg) · [东京全选](../reports/evidence/freight-grid/zh-CN390-select.jpg) · [例外与保存栏](../reports/evidence/freight-grid/zh-CN390-edit.jpg) · [政令市](../reports/evidence/freight-grid/zh-CN390-wards.jpg) · [冲突](../reports/evidence/freight-grid/zh-CN390-conflict.jpg) · [只读](../reports/evidence/freight-grid/zh-CN390-readonly.jpg) · [767](../reports/evidence/freight-grid/zh-CN767-select.jpg) · [1280](../reports/evidence/freight-grid/zh-CN1280-edit.jpg) · [样式](../reports/evidence/freight-grid/styles.json)

保留 27 张当前样式实拍。390 与 767 双列，1280 三列，无页面横向溢出，所测输入、复选标签和按钮最小高度 44px，保存栏在视口内。样式数组依次为类或标签、宽高、最小宽高、圆角、边框色和宽度、背景、阴影。未验真机软键盘与实际服务端事务，交 PM 合入联验。

## 组合顶部补验
PM 组合图 390-basic-data_geographic-areas-filled.png 首行 y476，1280 首行 y434。选中日本省县时，合并运费标题与返回、重读，移除重复说明和省县标题，当前选择保留给读屏，三个查找框保留标签并排。只补东京 62 条的顶部实拍，390 四语、767 和 1280 检查首行、完整行数、控件尺寸及横溢。复用其余通过结果，不重测保存。

东京顶部补验通过，以下截图取代上次顶部画面。390 四语首行 y217，完整 8 行，简中比组合图上移约 259px。767 首行 y218，完整 8 行。1280 首行 y242，较原图上移约 192px，完整 7 行。三个选择器与返回、重读均高 44px，标签无裁切，页面无横向溢出。仅检查顶部，未提交运费。
[手机](../reports/evidence/freight-grid/zh-CN390-top.jpg) · [英文](../reports/evidence/freight-grid/en-US390-top.jpg) · [断点](../reports/evidence/freight-grid/zh-CN767-top.jpg) · [桌面](../reports/evidence/freight-grid/zh-CN1280-top.jpg) · [测量](../reports/evidence/freight-grid/top.json)
