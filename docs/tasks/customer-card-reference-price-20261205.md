# 顾客商品卡片参考售价

范围仅含共享商品卡片售价文案、四语和布局。金额存在时，在售价左侧显示对应短标签。来源参考价继续用原有来源状态。售价取值、金额、货币、单位、折扣、详情与结算沿用原逻辑。定向验证覆盖卡片、金额格式及商城目录与推荐入口的浏览器尺寸。

功能与美观同时验收，须符合 docs/ui-ux-guidelines.md §8。核对既有组件与样式、交互焦点与触区、四语文案、390px 与 1280px 的截图、767px 移动断点与最窄支持宽度，以及 GitHub 原生门禁。

隔离 Chromium 使用合成报价和商品数据，覆盖首页跳转、公开商品目录和推荐首页，四语各测 360、390、1280px，共 36 组。标签 12px，在原货币和金额左边，无截断、重叠或水平溢出。零售价有标签，未报价和已有来源状态的卡片无新增标签。键盘打开目录详情后，详情不出现新标签。Console 只有既有 React Router 升级提示。请求记录未见非预期失败，验证未接触生产。App 范围为复用网页的路由，独立原生壳留给 PM 本机验收。定向 Vitest 5 个文件，55 项通过。

截图 [360px 日文目录](../reports/evidence/customer-card-reference-price/catalog-ja-JP-360.png)、[390px 英文目录](../reports/evidence/customer-card-reference-price/catalog-en-US-390.png)、[1280px 日文推荐首页](../reports/evidence/customer-card-reference-price/recommendations-ja-JP-1280.png)。
