# E1 客户费用 UI

基线 d4cb4ef6e0c3ef0d8edabcee74582702f167eb0c，独立本机分支 codex-admin-v1-e1-ui。仅客户档案按需进入费用抽屉、管理员基础表、独立约定和恢复、供结算调用的临时调整组件。只测费用输入、权限、版本冲突和回读、四语手机及桌面。停用撤下入口，保留规则。无导航、商城、二期、交易写入。PM 负责 CI 和发布。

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
首次 Playwright 启动因默认 1217 不存在中止，指定已有 Chromium 1255 执行费用验收。
简中冲突后定位刷新超时，Ant Design 双字按钮插空格。调整定位器。合法输入焦点红边改为工作台焦点色，复验受影响抽屉样式与未完成交互。

## 接入与验证

已有客户编辑页点「费用约定」。GET /api/fees/rules 使用 profileId，运费再带人工按地理档案选择的 areaCode。PUT /api/fees/customers/{profileId} 只传单项，恢复发送 INHERIT。管理员另有 PUT /api/fees/base，成功后重新读取客户组合。版本取各自记录，缺记录传 0。沿用工作台 AGENT 入口及 platformAdmin 标记，不扩大管理员路由。地址为已保存档案文本，选择区域不修改地址。

后续结算按账单和来源组合 key 挂载 FeeAdjustment，传 locale、label、originalYen、overrideYen 与 onChange。父组件把返回的整数日元或 null 分别应用到对应配送 freightOverrides 或整单 serviceOverride，再调用服务端试算。无真实结算输入，未挂载交易或估算虚构合计。

* 定向 tsc 严格检查 MerchantCustomers.tsx 及依赖无诊断。复用现有依赖。Playwright Chromium 1255 隔离加载客户页、实际授权请求封装、模拟角色及合成接口。进入费用前无费率请求，采购员无基础写按钮，管理员修改基础为免收后客户比例保持 8.5%。冲突阻止保存，Enter 刷新保留输入，版本 1 更新为 2 后提交成功。区域运费 0 再独立恢复默认。独立临时控件应用 0、撤销返回 null。
* 四语 390、767、1280 抽屉无横向溢出，按钮、输入及选择器高 44px。[手机](../reports/evidence/admin-v1-e1-ui/zh-CN.png) 和 [桌面](../reports/evidence/admin-v1-e1-ui/en-US.png) 均为合成数据，桌面遮罩后为隔离测试宿主及临时组件。[计算样式](../reports/evidence/admin-v1-e1-ui/styles.json) 按文字、宽、高、最小宽高、圆角、边色、边宽、底色、阴影排列。未验证真机、真实登录、数据库写入或生产。

## PR #294 翻译键检查修复

8dd6453d 的 [frontend job 164701168482](https://github.com/sunshaoxuan/bobuy/actions/jobs/164701168482) 在 check-i18n.mjs 第 31 行失败。FeeAdjustment 的 missing、once、invalid、apply、remove 和 FeeDrawer 的 reload、missing、FREE、PER_PACKAGE、current、base、customer、inherited、saved、edit、editBase、scope、cancel、title、close、denied、service、freight、area 共 26 处调用。局部四语取词函数使用全局翻译函数名 t，静态扫描将局部键当成全局键。改用明确的 feeText 名称，不改检查脚本、文案或布局。仅运行原翻译键脚本、费用四语完整性与引用检查、差异检查。复用原 UI 验收，不手动重跑 CI。
实测通过。原脚本验证 2420 个资源键、引用和负例。独立检查 34 个费用键四语非空，26 处字面量引用全部命中。git diff --check 通过。

合并 origin/main efd1a9fd，仅 UI 规范末尾冲突。完整保留主线条款后追加客户费用约定。任务第 8 节与主线逐字一致，费用代码未变，复用已有功能验证。

## 同步主线 d9b0ee43

仅 [UI 规范](../ui-ux-guidelines.md) 末尾有冲突，保留主线版本。本分支组件与截图未改，复用上文功能、四语视口和计算样式证据，仅核对第 8 节、证据链接、冲突标记及相对主线差异。

### 客户费用约定

客户编辑页按需打开费用抽屉，逐项列出适用值、全店默认和客户约定。编辑期间锁定区域与另一项操作，保存或取消后释放。沿用 44px 控件、8px 圆角及工作台焦点环。[四语计算样式](../reports/evidence/admin-v1-e1-ui/styles.json)
