# C1 商品计价主档

本地授权，基线 d3027a5c。按 §3、§4、#5、#6、§6、§7，仅接商家商品新建编辑、现场建档与 B2 PricingPermission。按件或每 100 克、单位、参考成本及币种独立于报价与实付。保留旧商品、已下单快照及 B2 下游，不改商城、钱包、V79 或 E 写方。

最小验证为合成商品建改回读、旧数据兼容、现场映射、计价口径与赠送拒绝和准入。浏览器仅验共享表单四语、保存与校验，390、767、1280 视口。停用新开关保留已存数据，赠送独立默认拒绝。PM 负责 CI 和发布。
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


检查发现无基础价商品的现场补价可能绕过主档单位，且旧按件行可能与新按重方式冲突。补充主档与价签口径核对，定向检查无基础价拒绝和权限。手机截图显示合法输入聚焦时仍有红框，旧百克别名需要可编辑，切换单位要清除原成本。仅更新共享表单相关实拍和定向类型检查，复用已通过后端建改与建档结果。

## 读写与准入

V91 增加可空 bb_product.merchant_basis JSONB。旧商品保持空值，不从 basePrice、阶梯价或报价推定成本。商家 GET /api/mobile/products/pricing-options 返回已登记币种及精度，入口关闭时返回空映射。POST /api/mobile/products、PATCH /api/mobile/products/{id} 的 merchantBasis 与商品目录 GET /api/merchant/product-catalog/{id} 的 value.merchantBasis、原目录审核保存 rows[].merchantBasis 共用以下结构。

```json
{"mode":"PER_100G","unit":"100g","referenceCost":398,"currency":"JPY","revision":0}
```

按件为 PIECE。未配置时 revision 从 0 开始，后续携带读取版本，省略整个字段保留原值。成本允许 null，未知不记零。单位与已有报价一致，成本币种独立，销售币种仍由既有报价控制。主档修改不回写订单或任何实购。现场新建仅对明确的 EACH 和 PER_100G 设置口径，成本留空，公斤价不自动换算。原商品目录恢复点仍仅恢复原有元数据，不回滚价格。

bobbuy.product-basis.enabled 默认 false，开启后才允许维护和 B2 新口径核验。bobbuy.product-basis.gift-merchants 是独立的商家账号 ID 白名单，默认为空；仍须当前商家归属、正常预购商品、日元报价口径相符、明确 GIFT 和非空原因。保留原 PieceAdmission 门禁，不开放真实下单。停用时清空名单并关闭开关，保留 V91，不恢复旧快照。已配置商品停用后拒绝走未核验的 B2 路径。

## 定向验证

后端 Maven 离线定向运行 ManualProductCreationTest#merchantBasis、FieldLabelIntegrationTest#listingConcurrentPrivatePromotionAndFailedLookup 和 MerchantProductPricingTest，3 项通过。覆盖合成建改、两入口回读、版本冲突、跨商家拒绝、旧商品留空、现场成本不取报价及权限。H2 模式，未实跑 PostgreSQL 迁移。

前端复用同锁文件依赖，tsc 限定 StockMaster 和 ProductCatalogPanel 及直接依赖，零诊断。Playwright 使用本地 Chromium、实际组件和模拟接口，在新建抽屉验证切换清空成本、日元小数错误消除和提交，在档案面板验证回填、编辑与审核保存请求。四语 390×844、767×844、1280×800 样本无横向溢出，五个控件高度均 44px。未接生产、真机或真实订单。[计算样式](../reports/evidence/c1-basis/computed.json) · [中文新建](../reports/evidence/c1-basis/zh-CN-390.png) · [日文编辑](../reports/evidence/c1-basis/ja-JP-390.png) · [英文桌面](../reports/evidence/c1-basis/en-US-1280.png)

最终按变更仅跑 FieldLabelIntegrationTest#masterBlocksWrongBasisWithoutSale 和 MerchantProductPricingTest，2 项通过，0 失败、错误及跳过。合计 4 个不同用例。未修改或运行 B2 下游赠送、逐包和钱包场景。

## PR #312 两条 P2

评审失败输入一，主档 PER_100G、100g，常规报价或单位更正提交 box，原写方未核对主档，可能保存互相矛盾的单位。两入口在写调价单前统一拦截，原无基准商品保持原路径。失败输入二，已有四语审核及计价基准的商品只改英文名称，对照构造丢失基准，导致预览和纯翻译保存误拒。对照保留原基准，禁止夹带计价修改。仅跑 ManualProductCreationTest 的 saleUnitRespectsBasis 和 translationKeepsBasis，覆盖成功、拒绝及拒绝后回读。Frontend checks 164770412225 的 ClientOrders:56 由 PM 跟踪，不改商城或重跑。

初跑纯翻译通过。销售单位两次错误写入均返回 400，但测试直接将写入响应和数据库回读历史作 JSON 比较，金额 500 和 500.0000 的节点类型不同。仅调整该用例为拒绝前后各 GET 一次，比较完整持久化历史，单跑 saleUnitRespectsBasis。

单跑销售单位回归 1 项通过，历史与单位保持原值。合计两项定向回归均通过，未运行前端检查。

### 商家商品计价
商家商品新建与档案编辑共用 ProductBasisFields。按件和每 100 克用两个等宽、44px 高的按钮切换，选择状态通过 aria-pressed 和深色底标明。单位与成本币种并排，参考成本单独一行。变更方式、单位或成本币种清空原输入，避免误用旧成本。保留报价与实付区别提示。[实拍和计算样式](../reports/evidence/c1-basis/)

## 同步 #305

合入 origin/main d9b0ee43。唯一冲突为共享 UI 规范末尾追加，按 PM 要求保留主线全文，将本批独有条目移至上方，保留第 8 节与实拍链接。共同修改的 MerchantDraftSubmission 自动合并，主线过滤草稿行映射，本批校验计价准入，两处互不覆盖。未改变本批报价、翻译或 UI 实现，复用已有定向结果，自动门禁由 PM 跟踪。
