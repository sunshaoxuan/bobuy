# 顾客 Google 与 Apple 登录交付

## 范围与门禁

独立 Google/Apple 开关，复用顾客账户、现有 JWT 签发与刷新 Cookie、数据库认证配额。邮箱注册、忘记密码、SMTP 和工作台登录维持原业务。使用 Firebase Web `GoogleAuthProvider` 和 `OAuthProvider('apple.com')`，Auth 服务使用 Firebase Admin `verifyIdToken(token, true)`。两种提供方共享同一验证入口，部署时按实际验收结果分别开启。

验证限于后端会话、密码回归、配额、身份与迁移，顾客账户及资料表单、四语窄屏和桌面。浏览器由合成 SDK 和 API 夹具提供身份，签名测试使用临时合成密钥与离线 HTTP 夹具。真实授权和投递由 PM 完成。

## 加载

1. 在 Bobuy 独立 Firebase 项目中注册 Web App，只启用已验收的提供方，核对授权域名和配置中 Auth Domain 的回调。Apple 由 PM 核对 Services ID、关联的 App ID、Apple 回调、私钥、私密邮箱转发及适用的品牌要求。需关联 Apple 隐私身份时，用户会在资料页主动选择 Apple 并重新确认现有身份。显式绑定时，若 Firebase 开启「一个邮箱一个账号」且目标提供方与已有 Firebase 账号邮箱相同，前端会登录已占用该邮箱的另一个提供方，把待绑定凭据链接到同一 Firebase 用户，再以目标提供方重新认证。这样 ID 令牌的 `sign_in_provider` 才是本次要绑定的提供方。匿名登录不会自动链接。绑定请求若因 Bobuy access token 过期收到 401，会刷新会话并重试一次；匿名会话交换不刷新。费用及配额由 PM 核对，包含 Firebase 方案和流量、Apple Developer 会员、平台配置与转发。 [Firebase Google](https://firebase.google.com/docs/auth/web/google-signin) · [Firebase Apple](https://firebase.google.com/docs/auth/web/apple)
2. 由 PM 将服务账号凭据文件放入现有受保护文件位置，在部署 dotenv 中将 `BOBBUY_CUSTOMER_SSO_CREDENTIALS_HOST_FILE` 指向该文件。生产 Compose 仅向 Auth 只读挂载到 `/run/secrets/bobuy-firebase-admin.json`。默认挂载 `/dev/null`，且服务拒绝非普通文件。服务账号用于 Admin Firebase Auth 查询，授予读取用户与撤销状态所需的最小权限。文件由 PM 管理。Web 项目配置填入 `BOBBUY_CUSTOMER_SSO_PROJECT_ID`、`BOBBUY_CUSTOMER_SSO_API_KEY`、`BOBBUY_CUSTOMER_SSO_AUTH_DOMAIN`、`BOBBUY_CUSTOMER_SSO_APP_ID`。通过现有 `/etc/bobuy.env` 或启用时的 CD 加密环境覆盖传递变量。服务账号内容只从挂载文件读取。沿用现有生产 Compose，配置验证采用 `docker compose ... config --quiet`，沿用现行 CD 加载。验证 Auth 服务得到正确可信代理 CIDR，确保数据库配额按源 IP 生效。 [现行部署说明](../production-deployment.md)
3. 部署候选时保持 `BOBBUY_CUSTOMER_SSO_GOOGLE_ENABLED=false`、`BOBBUY_CUSTOMER_SSO_APPLE_ENABLED=false`。确认 Flyway V63 已应用、Auth 健康、`GET /api/auth/customer-sso/config` 返回两项关闭。现行生产 Nacos 的通配 `/api/auth/**` 已将三个 SSO 端点路由至 Auth。检查路由及 Firebase Auth、Google 证书与凭据端点的既有出站访问。仅由 PM 在准备好的环境逐项试验，确认真实首次授权、重复登录、同邮箱拒绝、资料页关联、Apple 隐私邮箱和回调后，按各自批准范围开启提供方。
4. 绑定前须有已登录的纯顾客会话、当前账号密码或五分钟内确认的已绑定提供方身份，以及五分钟内确认的新提供方身份。第三方新账号在邮箱得到确认时采用该地址。Apple 地址或姓名缺失时仍可回登，顾客可在资料页补齐并使用既有验证流程。

## 安全与回退

- 账户创建与身份存储在同一事务。V63 增量创建两列唯一约束，分别限制同一提供方及其稳定 subject 的 SHA-256 摘要只有一个账户及每个账户在同一提供方只有一个身份，并给刷新会话增加默认 false 的来源标记。账号删除级联移除身份记录。数据库保护并发下的身份与已验证邮箱冲突。旧账号、邮箱验证与订单归属没有数据回填。
- Admin SDK 验证签名、项目发行方/受众、时效、Firebase 撤销和账号禁用。Bobuy 另外要求活动提供方、当前 Firebase 账户仍具有该稳定身份，及五分钟内认证。Google 或 Apple 侧撤销应由 PM 在 Firebase 标记撤销或停用，并按 Bobuy 账号安全流程撤销已签发的 Bobuy 刷新会话；已有 Bobuy access token 按原有效期结束。Google/Apple 外部撤销事件自动同步属于后续平台接入。 [Firebase 撤销说明](https://firebase.google.com/docs/auth/admin/manage-sessions)
- 回退优先将对应提供方断开并重新创建 Auth 服务，保留 V63 数据和现有账户。关闭入口阻止新的第三方交换和绑定。若要回退到无法识别顾客会话来源的旧二进制，先关闭两种入口，按既有会话管理流程撤销带 `customer_sso=true` 的刷新会话，等待该类 access token 超过配置的有效期，再回退应用。保留迁移、身份、已创建顾客及后续业务写入，避免恢复旧数据库覆盖新数据。恢复新版本后可重新启用已获准的提供方。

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


## 合成验收记录

后端定向 30 项，覆盖临时 RSA 签名、发行方、受众、过期、撤销、首次与回登、并发、同邮箱保护、两种显式绑定方式、角色变更和 H2 PostgreSQL 模式的迁移重放。前端定向 42 项，TypeScript 与四语资源检查通过。Docker Compose 解析默认、仅 Google、仅 Apple，检查 Auth 独立只读挂载，并以无网络容器验证默认设备挂载。

Chromium 使用真实顾客页面和隔离 Firebase/API 夹具。在 1280×800、390×844、375×812 验收四语、键盘操作、按钮尺寸和换行。每例完成一次模拟换取 Bobuy 会话和一次明确绑定，无真实外部请求、失败 HTTP 响应或 Console 错误。仅出现 React Router 开发提示。截图及浏览器记录见 [验收材料](../reports/evidence/customer-sso/)。
