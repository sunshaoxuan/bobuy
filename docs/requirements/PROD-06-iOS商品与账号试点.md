# Bobuy iPhone 商品与账号试点

候选基线为 `8a36999fb3d23e9bb453eb6d71cdcc958fed0d34`。首版以 WKWebView 复用 `https://bobuy.cc`。商品目录、搜索、分页、详情、站点语言、邮箱账号入口、资料和退出均由当前网站提供。原生界面提供返回、商品、账号、加载、断网重试、外链确认及系统分享。购买、购物车、订单、支付、推送和管理入口超出试点范围。

主框架只允许正式 HTTPS 域名和商品、账号相关路径。网页 SPA 内导航也受路径约束，购物请求受 WebKit 规则限制。手动点开的普通 HTTPS 外链需要确认，系统处理打开动作。系统分享只包含公开商品 URL 和允许的公开标识，账号页分享回到公开商品目录。全程沿用现有服务及数据存储。

## 登录依赖及账号删除

邮箱登录和刷新继续由网页与后端负责。注册入口受网站当前能力接口和注册边缘开关控制。Google 和 Apple 原生入口关闭。Google 接通后使用官方 iOS SDK、Firebase iOS SDK 或系统授权会话。Apple 接通后使用 AuthenticationServices。网页 SSO 的授权流程独立，双方对接同一套后端顾客身份映射。Apple 的 client/audience 范围及 subject 映射需按注册配置核对。新入口需要后端校验 issuer、audience、nonce 和授权结果，按稳定 provider subject 识别账号，再通过短时、一次性、绑定客户端发起请求的兑换让 Bobuy 自己签发站点会话。网页中的 provider 凭据和 Bobuy 会话均由各自授权系统管理。

顾客在网页「我的账户」的「我的记忆与账号」区域可以打开注销确认。现有 `DELETE /api/memories/me/account` 需确认用户名，按顾客身份受理现有异步清理。代码在确认远端清理完成后停用用户并撤销刷新令牌。服务关闭时返回不可用。当前源码证据未证明个人资料删除或匿名化、访问令牌即时生效、全部 provider 撤销，以及清理延迟和不可用状态是否符合公开发布要求。若开放账号创建，PM 需在隔离环境验证入口、清理结果和商业记录保留，并在送审前结清这些缺口。本批无需提交真实注册或删除请求。另需由 PM 评估轻量网站容器在 App Review 4.2 下的最低功能风险。 [Apple 账号删除要求](https://developer.apple.com/help/app-review/guideline-reference/5-1-1-account-deletion) · [App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/) · [Google 授权政策](https://developers.google.com/identity/protocols/oauth2/policies)

## 隐私核对

| 数据 | 当前候选处理方式 |
| --- | --- |
| 邮箱、用户名、密码、个人资料 | 用户在正式 HTTPS 网页输入或查看。网页和现有 Bobuy 后端处理。原生代码没有表单读取、密码保存、认证日志或向第三方传输字段的功能。 |
| 会话标识及语言 | 使用 WKWebView 的持久化站点数据区。网页 Cookie、存储和退出沿用站点契约，由站点控制存储期限。需用 PM 批准的专用顾客账号确认退出及重启后状态。 |
| 搜索、公开商品标识、服务器日志 | 使用站点现有处理方式。原生系统分享只提供允许公开的商品 URL 字段。 |
| 追踪、设备权限、支付 | 原生目标没有分析 SDK、支付 SDK、推送、定位或相机调用。最终隐私清单须另核对实际加载网页、站点日志、子资源和数据保留政策。 |

## 验收

沿用 [UI/UX 标准第 8 节](../ui-ux-guidelines.md#8-标准验收条款每个相关-issue-必须附上) 的品牌、触控、可访问性及四语要求。原生 iPhone 形态以 SE 第三代的 375pt 宽度替代网页桌面断点，用 XCTest 保留截图与控件几何。公开网页截图由同一次 macOS Actions 的只读 UI 测试采集，真实目录和详情与夹具截图分别命名。网站代码和 API 保持原样。

站点语言开关仍由网页保存。原生仅缓存经校验的四语标记，以便重启或离线时显示相同的控件语言。主屏幕显示名随 iOS 系统或单 App 语言选择，依次为宝宝败、寶寶敗、ボボバイ、BoBuy。原生缓存使用 UserDefaults 并附对应 API 隐私清单。
