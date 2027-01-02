# 同名客户标签统一
PM 授权本地组合分支 codex-admin-v1-visual-names。sunshaoxuan/bobuy origin/main ccb6462c，组合基线 624d3175（#335、#336）。仅修改 customerLabels.ts、merchantDisplay.ts 及直接测试。复用 #336 稳定分组和脱敏，保留单人说明、时间、绑定、选择、页面样式和业务。
最小验证为同名反序、唯一与重复尾号、无号码、原键映射及单人隐私。复用两候选四语、视口与其他独立证据，仅对合成长同名受影响区域补 390 和 1280 实拍及计算样式。只本地提交供 PM 组合，不推送、不开 PR、不运行 CI 或操作生产。停用可回退本次提交。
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


首次本地 Vite 加载请购页等待 load 12 秒超时，尚未生成画面。保留预构建缓存，改为等待文档和对应选择器，继续未完成的实拍。

## 结果
多客户标签使用 customerLabels 同一实现。唯一可用尾号显示脱敏后四位，重复尾号、无号或过短用稳定字母。仅内部排序使用原键，展示不附键，输入顺序不变。相同客户集合倒序稳定，集合增减时字母仍可能变化。单人 customerCaption 和 localTime 未改。
在 frontend 运行 `vitest run src/components/merchantDisplay.test.ts src/pages/tripGroups.test.ts -t 'keeps namesakes|same namesake|distinguishes identical'`，目标 3/3 通过，其余 3 项跳过。覆盖尾号碰撞、唯一尾号、短号和无号反序、隐私、原键及顺序。
Chromium 真实 RequestList 与 StockWorkspace 组件，简中合成只读样本，按 C、B、A 顺序输入长同名，展示 ••••5678、B、A。选项 390×844 高 52px，1280×800 高 44px，无横向溢出。复用 [#335](ADMIN-V1-VISUAL-STOCK.md) 与 [#336](ADMIN-V1-VISUAL-LABELS.md) 既有样式和四语证据。未验证真实服务、生产或 CI。
[请购手机](../reports/evidence/admin-v1-visual-names/request390.png) · [请购桌面](../reports/evidence/admin-v1-visual-names/request1280.png) · [留货手机](../reports/evidence/admin-v1-visual-names/stock390.png) · [留货桌面](../reports/evidence/admin-v1-visual-names/stock1280.png) · [计算样式及组件摘要](../reports/evidence/admin-v1-visual-names/checks.json)
