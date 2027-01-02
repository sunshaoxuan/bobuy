# 一期商家视觉整改，客户与来源

PM 授权本地独立 codex-admin-v1-visual-stock，sunshaoxuan/bobuy 基线 ccb6462c。仅处理 StockList、RequestList、procurementSummary/api、FeeDrawer、SettlementHost 和直接共用的展示函数。隐藏档案号、内部键、版本与原始时间，保留商品、金额和历史。按已有脱敏线索区分同名，数据关联与提交仍使用原键。无商城、权限、业务、生产或真实数据变更。

最小验证为展示函数同名、时间及隐私单测，相关入口类型检查，四语合成界面 390、767、1280 实拍和计算样式。复用既有业务验证。回退本次前端提交。CI、合入及发布由 PM 负责。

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


## 实施与结果

* 客户选项按原键返回。别名重复时依次取脱敏电话尾四位、可识别的日本市区町村或社交账号尾两位。线索仍相同时再用当前列表内顺序区分，不据此查找或关联客户。费用及客户结算单档入口只接收一份档案，直接显示可用的脱敏线索，无线索时仅显示别名。费用区域只保留能提取的市区町村，原配送区域选择与费率规则不变。
* LocalDateTime 保留原钟面时间，带时区的记录按浏览器时区转换，纯日期不跨日。保留手录依据、历史动作、来源、实物序位、规格、货号及金额。票行和费率版本不显示，提交沿用原版本。已知系统记号 STOCK_RECEIVE 和自动入单说明 Stock entry 由历史动作体现。
* 复用锁文件匹配依赖。继承前端 tsconfig 的定向 tsc 通过。Vitest 选中 merchantDisplay.test.ts 的同名隐私与时间两项、Panel.test.tsx 账单交接、SettlementHost.test.tsx 账单份额与隐藏引用，4/4 通过。
* 本地 Vite 模块响应 SHA-256 前 12 位为 merchantDisplay 95c8d83c0b99、StockList 26759c32393e、RequestList e3430b12aac6、procurementSummary/api 3ced6288ea85、FeeDrawer a01d487172e1、SettlementHost 6b423051a142。

统计下拉首个样本中 body.innerText 包含 private0。检查 rc-select 的虚拟选项节点、可见尺寸和无障碍名称，按真正可见文本核验，仅续跑统计区域。前四区域 48 组通过证据保留。

12 组统计样本确认原键只在高度 0、overflow hidden 的虚拟列表节点，aria-label 为脱敏名称。但统计客户选项实测高 32px，长同名线索有截断风险。procurementSummary/api 仅返回文本，无法设置选项尺寸。限其直接渲染处 Panel.tsx 的客户 Select 及同配置的请购、留货客户 Select 使用现有 customer-options 与非虚拟选项。只复核三处弹出列表、选中后关联、类型。其余界面沿用已通过证据。

选项调整后 StockList efdc382250df、RequestList 6a6e582ca8cb、procurementSummary/Panel 0fb97c20caea。仅补充 RequestList 与 Panel 入口及其依赖的类型检查，通过。改动只在客户列表和文字显示，未调整统计口径或账单归属。大列表关闭虚拟滚动后会渲染全部已加载客户，未用真实大客户库测量。

## 浏览器验收

Chromium、东京时区、合成客户与只读拦截接口。简中、繁中、日文、英文各测 390×844、767×844、1280×800。共保留 84 张截图，包含四类正文和三组客户下拉。原请购时刻 09:15 未偏移，11:01 UTC 在本地显示为 20:01。未知时间保留未知提示，历史与金额可见。未见测试内部键、版本、完整号码、街道或 ISO 时间戳。统计与请购在简中手机点选第二位同名客户后模拟读取仍使用第二份档案。留货选择器仅验显示。未测真实读写。

[请购](../reports/evidence/admin-v1-visual-stock/requesten-US390.png) · [留货](../reports/evidence/admin-v1-visual-stock/stockzh-CN390.png) · [统计](../reports/evidence/admin-v1-visual-stock/summaryzh-CN390-options.png) · [费用](../reports/evidence/admin-v1-visual-stock/feeja-JP1280.png) · [结算](../reports/evidence/admin-v1-visual-stock/billzh-TW767.png) · [计算样式](../reports/evidence/admin-v1-visual-stock/checks.json)

测量区域无横向溢出，客户选项、选择器高度 44px，按钮与展开控件至少 44px。临时脚本、依赖链接和失效截图已移出工作树。
