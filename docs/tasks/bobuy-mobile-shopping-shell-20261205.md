# Bobuy 手机购物界面

基线为 sunshaoxuan/bobuy 的 main 44f355d111b254edebb1964cf5615bc949dfdcb1。独立分支 codex-mobile-shopping-shell。iOS QA e10453d4、#241 和 #243 继续独立，禁止送审、合并或操作生产。

## 功能

- 手机底栏顺序为主页、我、购物车、浏览，只保留这四项。使用主色线条图标、更高的触控区和底部安全区。主页移除好物推荐宽条、压低标题层级，下方沿用分类图标和商品展示。浏览默认进现有分类目录。
- 顶部第一行搜索，有已知站内返回项才显示返回箭头，无返回项时搜索满宽。第二行显示主送货地址邮编和已选行程。邮编只表达送货上下文，不写定位、区域权限、报价或行程选择条件。
- 手机版我的信息只展示用户名、密码修改、邮箱和送货地址入口。独立地址管理支持新增、编辑、删除及设主。首条自动设主，非空时主地址始终唯一。并发写入由同一顾客锁串行，切换在同一事务内完成。删除主地址且仍有其他地址时明确选择替代，删除最后一条后为空。地址不可跨顾客读写。已有主地址和原订单地址快照需保留。
- 顾客商品展示含可购买与不可购买的加购入口。保留真实报价、地区、行程和权限判断。点击加购打开数量选择，显示当前数量，确认保存目标数量，取消无写入。失败重试不叠加。兼顾卡片和详情；保留文字请购行为。

## 调查与改动路径

- Storefront 已有分类目录、报价/行程校验、数量抽屉、设备草稿和服务端 live cart 的版本写入；复用这些接口，避免另建购物车与配送资格规则。
- SelfProfileService 已有顾客本人资料及写入行锁，checkout 读取 defaultAddress，订单写入独立交付快照。地址簿需保留原主地址字段兼容。仅加地址簿所需数据及自服务操作，禁止改订单历史。
- 前端范围为 Storefront、移动底栏、商品加购组件/展示、地址与移动个人资料、四语和对应样式。后端范围为地址字段、主地址校验与地址簿 API。测试预算仅上述行为的现有或新增定向检查。
- 先找已有设计规范和通用建议，再用实际截图检查数值、操作层级、触区、安全区和四语截断。尝试当前获准 Gemini 截图评审通道，记录真实调用或具体缺项。截图只使用合成数据。
- 视觉预算为一行搜索、一行配送上下文、原分类/商品排布以及四栏底部导航；主要触区至少 44px。浏览器检查 320、390、1280px，含英文与日文长文案、简体及繁体中文、安全区仿真、计算样式、Console 和直接受影响网络。iPhone 安全区、区域及缓存最终候选另做真机验收。复用仍适用的原生 CI，跟踪新 PR 门禁。

## 发布与回退

先在集成分支确认 #243 与 main 的迁移版本冲突已处理，包括两者均使用 V62 的情况。地址迁移应为向后兼容的加列，回退应用时保留新增数据与旧读取字段，禁止回滚数据库或覆盖订单快照。PM 决定合并与生产验证。App 送审还需最终候选真机地区和缓存验收。

## UI 标准验收条款

- 视觉与所在页面现有 UI 一致：复用已有 token 与组件，禁止原生未样式化控件，新控件与相邻控件齐高、同圆角档、间距统一。
- 具备默认 / hover / focus-visible / 选中或激活态；触控目标 ≥ 44px；键盘可操作；有可见标签或 aria-label；对比度足够。
- 四语文案（含较长的 en-US / ja-JP）在窄屏不溢出、不重叠。
- PR 附 390px 与 1280px 的改动区域截图（含关键状态）。Playwright 可用则用现有脚本或一次性检查生成。
- 主移动断点 767px 及 390px 下布局正常换行，无横向溢出。
- 只运行与本次改动相关的最小测试；PR checks 通过。

## 外部参考

Apple 的导航与搜索指南支持固定且可预期的底栏和四栏文字标签。WebKit 的安全区指南用于 `viewport-fit=cover` 和边缘留空。参考只用于布局判断，购物条件取自项目接口。[Apple 底栏](https://developer.apple.com/design/human-interface-guidelines/tab-bars) · [Apple 搜索](https://developer.apple.com/design/human-interface-guidelines/search-fields) · [WebKit 安全区](https://webkit.org/blog/7929/designing-websites-for-iphone-x/)

## 云端验收

- 98 项定向前端测试及 TypeScript、四语键检查通过。10 项定向后端测试通过，覆盖旧资料行为、新地址第一条设主、顾客隔离、同一顾客并行切换、明确替换删除、清空最后一条和订单地址快照。PostgreSQL 16 合成表执行 V63 后，既有邮编保持原值。
- Chromium 实际渲染使用合成 HTTP 响应，覆盖四语 × 320/390px 和英文 1280px。正例含全宽搜索、返回箭头、四个底栏、原分类和商品、禁用的加购入口、数量取消无写入、已处理但响应丢失后的重试无叠加、主地址切换及删除时明确替代。搜索和底栏触区分别为 44px 和 60px。无脚本异常，Console 有既有 Router 提示和测试刻意返回的 503。
- 安全区加垫图使用 34px CSS 模拟。已直接查看窄屏、英文首页、数量、地址和桌面截图。工具目录及当前环境没有获准的 Gemini 图像审阅入口，外部图像复核待补。
- 手机资料的修改密码入口复用现有邮件重置能力，取决于服务是否开放。每个地址簿最多保存 20 个地址，包括主地址。旧主地址保持在结账读取的字段内，地址簿写入和现有资料写入使用同一顾客锁。

[390 英文](../reports/evidence/mobile-shopping-shell-20261205/home-en-US-390.png) · [390 简中](../reports/evidence/mobile-shopping-shell-20261205/home-zh-CN-390.png) · [390 繁中](../reports/evidence/mobile-shopping-shell-20261205/home-zh-TW-390.png) · [390 日文](../reports/evidence/mobile-shopping-shell-20261205/home-ja-JP-390.png) · [320 日文](../reports/evidence/mobile-shopping-shell-20261205/home-ja-JP-320.png) · [1280 桌面](../reports/evidence/mobile-shopping-shell-20261205/desktop-1280.png)

[数量选择](../reports/evidence/mobile-shopping-shell-20261205/quantity-390.png) · [个人资料](../reports/evidence/mobile-shopping-shell-20261205/account-390.png) · [地址](../reports/evidence/mobile-shopping-shell-20261205/addresses-restored-390.png) · [安全区仿真](../reports/evidence/mobile-shopping-shell-20261205/home-safe-area-simulation.png)

## iOS 依赖与回退

#241 的原生容器明确拦截购物车及加购。配套 PR #251 以 #241 为基底，在独立原生分支只放行主域的普通购物车和地址界面，常用导航由网页四栏提供。原生位置授权和分享保留在网页上方。Checkout、订单、文字/语音请购及第三方登录仍受原生容器限制。网页端继续沿用现有结账和请购路径。[原生配套 PR](https://github.com/sunshaoxuan/bobuy/pull/251)

PM 先协调 #243 的 V62 冲突，验证区域接口、报价和行程筛选在合并候选上一起生效。先交付向后兼容的 V63 和后端，然后交付网页，最后在原 iPhone 验证原生配套。网页出现问题时优先回退前端，保留地址簿的后端和数据库，避免多地址用户使用早期后端清主地址。保留 V63 数据和订单快照。原生验收失败时由 PM 恢复已保留的正式构建。App 送审仍以最终候选的真机地区、缓存和安全区为门禁。
