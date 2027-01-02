# D2 手机核小票

授权本地 647f，sunshaoxuan/bobuy，origin/main 9977455e，codex-admin-v1-d2-mobile。设计 §3 至 §7，#6 #8 #9。只改商家按品页局部入口、核票组件及薄 HTTP，沿用 MerchantReceipts、V77、V82。避开 #293 的按品内容和全局导航，无迁移、商城、准入变更。PM 独占 CI 与交付。

* 验证商家及行程范围、准入、图片限制、上传复用、识别、分配及回执。仅跑新增 D2 HTTP 定向用例，复用 #291 领域证据。
* 手机模拟接口核对拍照、原票、差异优先、跨客分件、私人项、折扣、重识别不覆盖、提交恢复及明确转回 D1。四语 390、767 断点和桌面 1280 限改动区域实拍及样式。只检查新增 TS 直接依赖。
* 停用关闭已有 D2 写准入，入口隐藏，保留原票、已核净额与操作回执，不回写旧行程。漏购只回到 D1 按品登记。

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

### 手机商店小票核对

按品页在当前行程准入后显示核票入口。抽屉在手机占满宽度，宽屏最大 560px。未分行优先，原票和已核内容可展开，差额与确认按钮留在安全区上方。复选框标签、输入及按钮至少 44px，输入与按钮圆角 8px。[四语视口及计算样式](../reports/evidence/d2-mobile/)

浏览器首次启动缺少 Playwright 默认 1217，未进入用例。改用现有 Chromium headless 1255，仅执行原范围。

首次模拟已通过原图复用、重识别不覆盖、两户各 350 折扣各 50、私人项 300 与响应丢失单次回执恢复。截图显示未提交选件提前提示已核清，四语调整为待确认。首次测量记录的是复选框内 16px 图形，补测实际可点击 label。优化新票识别候选一次带入、差异行布局与 D1 返回定位，仅对变动区域补四语视口、首扫及漏购和相应类型检查。已有 HTTP 与回执恢复结果复用。

## 接入与证据

* MobileTrip.Workspace 的 items 标签内，状态提示之后挂 MobileReceipts，传 trip、offline 和订单号对应客户名。与 #293 的按品清单兄弟渲染。漏购需确认退出，回到本行程按品顶部，未保存的修改会放弃。没有自动下单或新增采购。#293 未集成，不预填 D1。
* /api/merchant/trips/{trip}/receipts 下 GET /enabled 读准入，GET 根路径读票夹及实物，GET /{id} 读原票、人工快照及候选商品。POST /upload 接收 MerchantReceipts.Upload，POST /recognize 接收 JSON UUID，POST /confirm 接收 Review。写请求头 X-Operation-Id，GET /operations/{action}/{key} 可恢复原结果。沿用 SecurityConfig AGENT 和领域商家范围。停用后仍可读有权回执。
* 新图片先手录门店、票号、本地时间、实付。手机只处理日元、JPEG 和 PNG，约 6 MiB 以内，服务端限制编码长度和文件头，未完整解码校验。原票按图复用，首次识别带入待核行，重识别只供选取。按品名或货号优先显示实物，按剩余数量给出均分整数建议，末件吸收余数，可逐件修改。确认前需人工核对，尤其整单券、称重和负数行。未分金额和整票差额独立保留。操作号恢复限当前编辑会话。
* backend Maven 3.9.9 离线 MerchantReceiptsTest#mobileHttp 1/1 通过，真实领域与 H2、独立 MockMvc，模拟识别器及准入。未经过实际网关和登录过滤器。前端复用锁文件一致的依赖，tsc 限 MobileTrip.tsx 和直接导入链通过。临时本地服务、检查入口和依赖软链接已清理。
* Chromium 1255 隔离抽屉模拟接口，四语 390×844、中文 767×844 与 1280×844，未见横溢出或小于 44px 的触控目标。选图模拟后摄文件输入、首扫、折扣与私人勾选、两户逐件分配、漏购取消与确认退出通过。详见[手机两户](../reports/evidence/d2-mobile/zh-CN390shares.png)、[桌面](../reports/evidence/d2-mobile/zh-CN1280match.png)、[计算样式](../reports/evidence/d2-mobile/)。没有真实相机、OCR、登录行程、D1 组合或生产验收。未改生产准入。

## #302 翻译键检查修复

b0cf865e 的 Frontend checks 作业 164741799976 在 All literal application translation keys must exist 失败。MobileReceipts.tsx 将 receiptText(locale) 命名为 t，导致 stock、manual、imported 等四语局部键被 check-i18n.mjs 按全局键检查。仅将该局部标识符改为 receiptLabel，保留原词表、全局翻译、检查脚本及负例。只运行原失败项 npm run check:i18n，并比对改名前后反向替换结果，复用既有 UI 和 HTTP 证据。

本地 npm run check:i18n 通过，覆盖 2420 个资源键、应用引用与缺键负例。反向替换逐字一致。

## #302 并发冲突与提交恢复

cad307a3 的 [P1](https://github.com/sunshaoxuan/bobuy/pull/302#discussion_r5118888667) 中实物版本变化与同号异图新增都返回 RECEIPT_CONFLICT。按 §11 仅返回稳定条件码，四语提供刷新实物或复核重复票入口，保留手改。[P2](https://github.com/sunshaoxuan/bobuy/pull/302#discussion_r5118888663) 中确认已提交而票夹或详情刷新失败会丢操作号。保留原操作直至刷新成功，禁止旧版本再写。仅新增 mobileConflictCodes 验证两种 409，浏览器限定这两种冲突及两种 GET 失败，记录 390/1280 与四语错误区样式。复用已有正常路径，无生产操作。

* P1 仅允许已知条件码，去掉 PURCHASE_STALE 后的件号。刷新实物后失效份额展开并要求移除重选。刷新同号票保留手改，重复证据改变才清空原勾选。票版本也改变时提示重新载入，放弃手改前确认。
* P2 已提交的操作在票夹和详情都刷新完成后清除。恢复只查原操作结果和最新数据，不重发已成功的 POST。限当前编辑会话。
* Maven 离线 MerchantReceiptsTest#mobileConflictCodes 1/1 通过，含两种 409 和版本回滚。Vitest MobileReceiptRecovery.test.tsx 2/2 通过，分别模拟票夹、详情 503，均仅一次确认且原操作号查回。定向 TypeScript 检查通过。
* Chromium 1255 模拟两种并发冲突，[四语 390 和桌面 1280](../reports/evidence/d2-mobile/conflicts/) 共 5 个视口样本通过。修复按钮至少 44px、无横向溢出，手改品名保留、过期实物重选、同号票重新确认，未自动重发。未做真实多设备或生产验证。

## #302 同步 #305 后的主线

6506c3fa 合入 origin/main d9b0ee43。唯一冲突为共享 UI 标准末尾追加，完整保留主线，将 D2 核票条款移到本文件第 8 节下，按本文件位置调整证据链接。核对第 8 节原文、相对链接、未解决冲突及相对主线差异。

主线录单组件未改本次按品页与核票抽屉。核对 MerchantOperations 新增锁仅用于 MerchantPurchases.Change，MerchantWorkScope 的变更在录单及订单编辑路径，D2 使用的 legacyTrip、batchUnits 和 lockStock 未变。保留原准入，复用 #302 的 HTTP、回执恢复及界面验证。自动门禁由 PM 跟踪。

## #302 同步 #308 与 D2 真实准入

ba0f4bad 无冲突合入 origin/main 37f6cbc7。主线尚无 MerchantReceipts.Admission 实现，HTTP 写前准入又会阻断停用后原号重放。仅接 D2 主体、V85 实际模式、持锁 requireActive 与无行程独立库存权限。HTTP 保留路径归属，新增写入在已有操作回执分流后校验。无配置默认关闭，撤销授权或停用后保留同商家原号回执和相同内容重放，不改 D1 写方、迁移或生产设置。

核对 #293 d26b1e86 的 MobileTrip.tsx 补丁，D1 包裹分类内容，D2 在状态提示之后独立挂载。只检查两处合并兼容性。限新增 ReceiptAdmissionTest 合成验证真实 D1 登记至 D2 核票、未转换行程、跨商家、独立库存、停用、迟到识别、同号回放与不同内容冲突。沿用既有前端与金额验证。

首次合成联调 purchaseToNetAndReplayAfterStop 通过。另两例共用同商家相同图片字节，按图复用返回先前票据，导致独立库存期望新票却复用、另一行程归属检查 404。给独立测试票加入各自合成行程编号，保留同例原号原图，限定重跑 onlyConvertedAndPermittedTripsCanWrite 和 stopDuringRecognitionRejectsLateCandidate。未调整业务去重。

2027-01-02 09:00 JST，Maven 3.9.9 离线 H2 合成联调，复用首例及两例定向重跑通过，共 3 个用例，无跳过。D1 购入 420 日元，D2 核折扣 20、实付 400。停用后上传、识别和确认同号重放成功，新号拒绝，异主体无权读取。未转换、撤销许可、识别时停用及无行程库存隔离通过。实际 TripAdmission 与 D1/D2 服务和控制器，模拟 SyntheticPermit 与 OCR。JaCoCo 旧执行数据不匹配，不引用覆盖率。#293 的 MobileTrip 补丁 git apply --check 通过，无组合页面实测。未验证真实 PostgreSQL 并发、网关、生产配置或现场 OCR，未部署。

## #302 同步 #319

5394a6d3 无冲突合入 origin/main cc5bd6b4。作业 164808105416 的 MerchantStockOrdersTest 测试授权沿用 [#319 的 F2 记录](ADMIN-V1-F2-ADMISSION.md)，deliveryOutcome 三个输入已通过，不重复运行。生产授权未改。

直接影响为 TripAdmission.requireActive 现在识别事务已有的 JPA 父行写锁。D2 在 writers.trip 后调用该方法，原 D2 用例未覆盖这版锁复用。仅执行 ReceiptAdmissionTest#purchaseToNetAndReplayAfterStop 验证持锁写入及停用后的重放与新写拒绝。其他前端、回执与隔离证据沿用，PM 跟踪自动门禁。

2027-01-02 09:29 JST，Maven 离线定向 1/1 通过，零跳过。H2 合成行程及模拟 OCR，未验证真实 PostgreSQL 锁等待。JaCoCo 提示旧执行数据不匹配，不引用覆盖率。
