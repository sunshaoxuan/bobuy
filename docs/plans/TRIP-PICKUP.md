# 采买待购清单

授权本机 codex-trip-pickup，sunshaoxuan/bobuy origin/main 39995583，仅本地提交交 PM 集成。限管理端原缺口页、按品旧行程入口及 pickup 接口调用，不改商城、服务端、生产与权限。停用可回退本次前端提交。

- 按商品规格展示订单、已拿、待购，保留快照与临时商品发布。用 23 车厘子、2 柚子、1 蓝莓验证逐行累计、已齐可查及 8 再 15。
- 本次数量确认，按版本提交累计绝对数。定向验证超量、重复点击、失败后先重读保留输入、刷新及换程隔离、冻结和新行程只走原实购。手机按品可达。
- 合成数据实测桌面 1280、手机 390、断点 767，四语窄屏、计算样式和关键状态截图。限相关组件测试、变更文件类型诊断和静态检查，复用匹配依赖。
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


PM 补充，旧行程登记影响核票和账款参考。拿齐与分次均在原行明确二次确认本次已购量，验证首击不写。沿用 /admin/procurement 的 section=deficit 深链，新行程只提供 view=items&d1=1，独立行程详情只读页不变。

首拍 390 确认时提示色误套进按钮内部文本，输入提示偏淡，最后一行被聊天浮钮遮挡部分操作区。仅限本清单收紧手机行距、调整提示和按钮文字对比度、保留底部滚动余量。更新两端受影响画面，沿用按品入口和新行程跳转证据，不重复行为验证。另补同品不同规格、后台换版和新旧行程迟到响应的定向输入。

英文 390 单列中最后一项待购数与悬浮聊天入口相交，改为英文窄屏内商品名、规格、临时发布按可用宽度同排换行，仅补该视口清单截图。

## 交接与证据

- 接口为 /api/procurement/{tripId}/pickup。示例，车厘子 23 件，先 PUT `{"key":"key0","version":"v0","purchased":8}`，响应已拿 8 待购 15。拿齐确认后 PUT `{"key":"key0","version":"v8","purchased":23}`，响应待购 0。更新账款参考读取，未修改核票或金额计算。
- TripPickup.test.tsx 两组共 7 项通过，含分次、连点、无效数值、409 和 503 后核对、迟到轮询、页签草稿、换行程、同名规格、换版、冻结及新实购链接。改动文件 TypeScript 诊断通过。保留原发布可见条件，仅展示，未触发发布。
- 本地浏览器在真实管理路由拦截请求，合成 23/2/1。390 从按品进入、1280 桌面从采买进入，分次请求均按示例提交，柚子及蓝莓未改；新行程跳到原按品实购。无生产操作。尚未与后端联调，数量以整件验证，后端应按行程、权限、版本核定。清单草稿限当前行程页面，换行程与整页重载不留存。

14 个画面均无页面与内容区横向溢出，采样页签、操作按钮、输入及入口均至少 44×44。各图后附计算宽高、文字与背景色、圆角、边框、阴影等。

|视口|画面与计算样式|
|---|---|
|zh-CN_390|[按品](../reports/evidence/trip-pickup/zh-CN_390-entry.jpg) [值](../reports/evidence/trip-pickup/zh-CN_390-entry.json) · [清单](../reports/evidence/trip-pickup/zh-CN_390-list.jpg) [值](../reports/evidence/trip-pickup/zh-CN_390-list.json) · [确认](../reports/evidence/trip-pickup/zh-CN_390-confirm.jpg) [值](../reports/evidence/trip-pickup/zh-CN_390-confirm.json) · [已拿8](../reports/evidence/trip-pickup/zh-CN_390-partial.jpg) [值](../reports/evidence/trip-pickup/zh-CN_390-partial.json) · [已齐](../reports/evidence/trip-pickup/zh-CN_390-done.jpg) [值](../reports/evidence/trip-pickup/zh-CN_390-done.json) · [新实购](../reports/evidence/trip-pickup/zh-CN_390-new.jpg) [值](../reports/evidence/trip-pickup/zh-CN_390-new.json)|
|zh-CN_767|[清单](../reports/evidence/trip-pickup/zh-CN_767-list.jpg) [值](../reports/evidence/trip-pickup/zh-CN_767-list.json)|
|zh-CN_1280|[清单](../reports/evidence/trip-pickup/zh-CN_1280-list.jpg) [值](../reports/evidence/trip-pickup/zh-CN_1280-list.json) · [确认](../reports/evidence/trip-pickup/zh-CN_1280-confirm.jpg) [值](../reports/evidence/trip-pickup/zh-CN_1280-confirm.json) · [已拿8](../reports/evidence/trip-pickup/zh-CN_1280-partial.jpg) [值](../reports/evidence/trip-pickup/zh-CN_1280-partial.json) · [已齐](../reports/evidence/trip-pickup/zh-CN_1280-done.jpg) [值](../reports/evidence/trip-pickup/zh-CN_1280-done.json)|
|zh-TW_390|[清单](../reports/evidence/trip-pickup/zh-TW_390-list.jpg) [值](../reports/evidence/trip-pickup/zh-TW_390-list.json)|
|ja-JP_390|[清单](../reports/evidence/trip-pickup/ja-JP_390-list.jpg) [值](../reports/evidence/trip-pickup/ja-JP_390-list.json)|
|en-US_390|[清单](../reports/evidence/trip-pickup/en-US_390-list.jpg) [值](../reports/evidence/trip-pickup/en-US_390-list.json)|
