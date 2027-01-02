# 管理工作台主导航分组

用户授权本地整改。sunshaoxuan/bobuy 独立分支 codex-admin-nav-groups，基线 origin/main 227b1370。仅改 App 的管理导航、其独立组件、样式、四语文案及直接验证。保留原 pages 权限和路由，概览直达，行程作业、请购与客户、商品分类、经营、基础档案与平台管理按权限显示，组内不再嵌套。一次展开一组，按当前页面、行程详情和历史恢复。选中使用浅底，菜单独立滚动，品牌和身份区留在菜单外。手机抽屉共用相同导航。保留页面输入，不改采购内部、商城和服务端。

最小验证为角色可见集合、单组切换、直达及历史和行程详情、手机点击关闭与再开、输入保留、短屏滑动与身份区可用。四语 390、767、1280 实拍和按钮、链接、滚动槽计算样式，补短屏常显滚动条。仅导航和直接关联路由用例及定向类型检查。撤回本地提交即可回退，不新增保存数据。仅交 PM 组合，不推送、发布或触碰生产。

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

## 验收记录

纯平台账户直达系统设置时，临时接口用空数组代替邮件设置对象，testRecipients.length 抛错，没取得有效截图。只改这组输入，改由平台默认的用户管理入口验证六项权限集合、抽屉和平台身份。其余四语与行程详情已通过，复用结果。

* 页面配置中的分组字段只决定展示位置。路由和链接复用原授权页面集合。商家有 18 个入口，纯平台有 6 个，双身份有 21 个，均无重复。商家概览直达，纯平台保留用户管理默认入口。行程详情和行程审计归入行程管理。未保存展开偏好，每次按当前位置展开。
* 键盘 Enter 与空格可切换，组内最多 4 项，一次最多展开一组。切换组后分类导入页未保存输入仍为 41067。抽屉点击订单后关闭，浏览器返回再开可见先前页面所属组，Esc 可关闭。
* 本地 Chromium 合成身份四语 [390](../reports/evidence/nav-groups/zh-CN_both_main-phone.png)、[767](../reports/evidence/nav-groups/ja-JP_both_main-tablet.png)、[1280](../reports/evidence/nav-groups/zh-CN_both_main-desktop.png)，另有 [行程详情](../reports/evidence/nav-groups/zh-CN_merchant_trip-phone.png)、[平台账户](../reports/evidence/nav-groups/en-US_platform_platform-phone.png)、[1280×480](../reports/evidence/nav-groups/en-US_both_short-short.png) 和 [767×390](../reports/evidence/nav-groups/en-US_both_short-landscape.png)。共 18 张。[计算样式与加载资源摘要](../reports/evidence/nav-groups/measurements.json) 按截图同名记录。
* 链接和分组高至少 44px，长文案换行。选中浅底 #edf3ef，桌面宽 160px，抽屉宽 203px，圆角 8px。滚动槽 11px，另留右侧 12px 间距。短屏中间菜单独立滚动，当前项与身份区均在可见范围。导航只滚动自身，不滚动业务表单。
* TypeScript 定向诊断 App、导航组件、独立文案及用例均通过。Vitest 导航 1 例、分类导入权限路由 4 例、基础档案兼容路由 1 例通过。未验证业务写入或生产。已停本任务预览并移走临时脚本及缓存，复用的共享依赖未改。
