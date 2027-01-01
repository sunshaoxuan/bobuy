# D1 手机实购

本机授权，独立 24c0，sunshaoxuan/bobuy origin/main c46e3fad，codex-admin-v1-d1-mobile。按设计 §1.5、3、5、6、7。仅接采购按品视图与薄编排，复用 V77、MerchantPurchases、MerchantOperations、FieldLabelController。无迁移，不改共享导航、旧分配、商城、钱包、D2 至 D4。新品待 C1 #289。PM 负责 CI、合并、生产。

* 读取与权限。仅商家所属行程，沿用 Admission，未提供准入时禁止写。只有后续已隔离旧写的行程才可准入。停用撤销准入，保留查询、历史和回执，禁止切回旧写。
* 同事务实购、按行分配、部分缺货。定向 H2 检查门控、归属、版本、回滚和重放。复用 #283 原服务测试。
* 手机按品分类、分户原话、固定价与逐包输入、连续实拍、显式确认。合成接口验证四语窄屏、桌面、部分分配、失败重试与迟到响应，记录截图及计算样式。不执行全量检查或真实业务写入。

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

后端 Maven 3.9.9 离线 MobilePurchasesTest 两例通过。现有 Vite 不支持 configLoader，去掉该启动参数，使用工作区独立缓存，未开始页面验证。
主工作区依赖缺 firebase/app 与 firebase/auth，无法加载应用。本工作区按锁文件安装一次。
390px 清单渲染通过。自动化按精确两字查找时 Ant 按钮字间空格导致定位超时，改用允许空白的定位，只继续未完成的交互。

固定价预览截图发现拍照按钮在预览阶段仍可见且可点，选图后会被忽略。调整为预览时隐藏。两字重试同时命中提示和按钮，脚本限定按钮。补充按品来源、照片失败说明与价签确认保护，重跑受影响的拍照、预览和中断恢复流程，继续四语布局。
追加编排层的逐包顺序、过期报价令牌和冻结场景，前两例未覆盖这些输入。只执行新增用例。

## 接口与停用

手机沿用行程「按品」。宽屏验收同页可用 /admin/procurement?trip=2000&view=items&d1=1。普通桌面入口不变。

* AGENT 的 GET /api/merchant/trips/2000/purchases 返回 trip、legacy、writable、photos、rows。未准入且无 V77 事实的行程仍显示原按品汇总。有 V77 事实的行程停用后保留符合 demand 条件的只读需求，原回执可另查。已备按异行程或无行程来源的已分配实物统计，同程来源记为已买。V77 尚无独立留货标记，同程转留货须等 D4 确定口径。
* POST /api/merchant/trips/2000/purchases/550e8400-e29b-41d4-a716-446655440000 用以下合成请求。以 GET 返回的 item、target 和 quote.priceToken 为准。每个 split 内按实际包件顺序送件，计件时每件 grams 为空，缺货时给出原因。只报缺货可传空 pieces。GET 同一操作路径回查 trip、batch、decisions 和分配号。冲突返回 409。缺货回执不生成空批次。

```json
{"trip":2000,"item":{"productId":"A","spec":"冷藏","unit":"100g","currency":"JPY","mode":"PER_100G"},"purchasedAt":"2027-01-01T03:00:00Z","priceToken":"sample","splits":[{"target":{"orderId":1,"lineId":1,"orderRevision":1,"revision":0},"pieces":[{"originalCost":"5970","grams":"1500"}],"shortage":1,"reason":"售罄"}]}
```

* 实拍沿用 [C1 契约](ADMIN-V1-C1-LABEL.md)，价签按商品组带来源行与版本，成功的 current 与清单现价令牌一致才可采用。称重只有净重和包价完整才可指定分户。手录金额作为实购原始成本，异价明确提示，不从手机直接改商城定价。只拍照不创建采购记录。
* 写入同时要求 bobbuy.mobile-purchase.enabled=true、已有 MerchantPurchases.Admission 按商家及行程准入、行程有效。生产无 Admission 实现，单开属性不能写。停用将属性置 false 并重启，撤销行程准入，保留表和历史。实拍另受 bobbuy.field-label.enabled 控制。接入生产前须由 PM 确认旧写隔离及 C3/D/E 保护，不得开放两套写入。未改生产配置或全局导航。

## 验收与限制

* Maven 3.9.9 离线 MobilePurchasesTest#weightedAndFrozen 1/1 通过。共 3 例，H2 PostgreSQL 模式，模拟准入。B2 当前仅计件，称重沿用 #283 在合成订单确认前模拟 V74 模式。未验证 PostgreSQL 真锁。
* TypeScript 编译器只检查五个修改的 TS/TSX 文件，零诊断。独立 Vite 与 Chromium，真实应用壳、合成接口。390 四语、767 中文、1280 中文无横向溢出，控件至少 44px，资产响应 SHA256 与计算样式见[截图同名 JSON](../reports/evidence/d1-mobile/)。中文清单沿用首轮，修正预览拍照后另存预览和四语编辑证据。
* 三户 5/1/1/3，切换分类后保留输入。固定价 1280 买 3 缺 1 合计 3840，模拟断线同号同请求重发。两张照片乱序返回，不覆盖已填 123g，移除手录后分别采用 1500g 与 1200g，5970 加 4776 合计 10746，各归指定行。另验上传失败后重试、错货号未登记、只读与旧清单切换。
* 合成照片仅测试传输和界面。未验证实体相机、AI、真实调价或生产账号。队列及未提交编辑仅在当前按品页面内存保留，离页后不恢复。无新品、补图、改正历史分配、未分配余量入库或下游结算。当前仅对有效确认行采购，未关联商品待 C1 #289。CI 和发布由 PM 跟进。
