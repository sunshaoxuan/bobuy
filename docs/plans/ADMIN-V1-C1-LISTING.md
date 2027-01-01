# C1 未匹配价签与补图

基线 3825f413，按 §3.5、R1 及第 7 节仅扩展 V76 商家私有任务。沿用原操作号，复用入库及分类、包装、多语言条件，新品先进入采购目录，公开发布独立。已建档只续取价，回读有效报价后才可用于采购。已有商品和新品缺图异步处理。价签、收据和个人信息不得进入图库。无前端、实购或生产操作。

仅用合成样本及模拟外部服务，定向验证缺资料、身份冲突、并发重试单一商品、按原号取价和失败续办，验证已有图保护、候选失败隔离、独立无价图准入、敏感证据拒绝及商家隔离。必要迁移仅 V81。停用 bobbuy.field-label.enabled 并重启，保留已建商品、报价、私有证据和图库。CI 与发布由 PM 负责。

新增 V81 绑定与异步状态、识别附带建档资料，取价路径增加私有准入分支和回执关联。原有验证中只复跑直接受影响的公开促销回读、错品与无匹配、无基础价保护三例，合并运行本次 listing 定向新增用例。其他原有测试不重复。

## 调用与边界

沿用 [C1 采集契约](ADMIN-V1-C1-LABEL.md) 的商家接口 `/api/product-photo-intake/labels/{operation}`。原照片一次识别可带 facts.listing。货号、规格、包装、单位、分类、保存条件及四语名称、规格和说明齐全时，锁内查重后复用 createPhoto 和分类分配。新商品为 DRAFTER_ONLY，不赋予公开发布或翻译审核结果。原公开商品继续回读商城 quoteAt，价签新建的采购商品回读 effectiveAt。只使用 result.state 为 READY 的 result.current，未取价成功时 listing.productId 只表示已建档。操作号绑定与建档同事务，独立于后续价格事务。

缺资料返回 NEEDS_LISTING 后可 POST 同路径加 `/listing`，提交 application/json 档案补充。服务端仍核对原识别内容，不接受客户端报价、图片链接或公开状态。合成示例中的分类需对应可选叶节点。

```json
{
  "itemNumber":"00803","packaging":"box","unit":"box",
  "categoryNodeId":"label-leaf","storageCondition":"AMBIENT",
  "names":{"ja-JP":"合成品","zh-CN":"合成品","zh-TW":"合成品","en-US":"Synthetic sample"},
  "specifications":{"ja-JP":"80x2","zh-CN":"80x2","zh-TW":"80x2","en-US":"80x2"},
  "descriptions":{"ja-JP":"試験用","zh-CN":"测试用","zh-TW":"測試用","en-US":"For testing"}
}
```

GET 原路径看回执，POST `/retry` 沿用已保存的事实和商品绑定。V81 为 V76 追加独立关联表。报价成功后异步调用原官方来源查找，listing.imageState 为 EXISTING、PENDING、LOOKING、CANDIDATE、NOT_FOUND、UNAVAILABLE 或 FRONT。官方候选保留来源及匹配依据，不自动写图库。进程中断可在五分钟租期后按原号重试。已结束的未找到或失败可独立补拍。

POST 同路径加 `/front`，multipart 带 file、productVersion（取 result.productVersion）、confirmedSafeFront=true。只接受另拍的无价商品正面，商家确认和固定模型核验均通过才写入。拒绝同商家已存证据原件、含价或敏感内容、模型不可用及不确定结果。写前复核商品归属、版本和图库，记录来源及摘要。识别分类存在误判风险，不能将合成测试视作真实图片审核效果。

## 验证证据

2027 年 1 月 2 日 03:44 JST，backend 目录 Maven 3.9.9 执行 `mvn -o '-Dtest=FieldLabelIntegrationTest#listing*+activeReductionReplayOwnershipAndTokyoExpiry+rejectsIncompleteWrongAndLate+noSaleRequiresBoundUnitAndVersion' test`，9 项通过，失败、错误、跳过均为 0。新增 6 项覆盖并发建档及限时价恢复、取价回滚后原号续办、档案补充与跨商家拒绝、多候选及规格冲突、旧商品官方候选和已有图保护、新商品独立补图及敏感内容拒绝。合成 PNG、模拟识别和官方查找，H2 PostgreSQL 模式执行 V76 和 V81，沿用私有证据写入替身。未验证真实 AI、外部来源、PostgreSQL 实际锁和生产迁移，未执行发布。
