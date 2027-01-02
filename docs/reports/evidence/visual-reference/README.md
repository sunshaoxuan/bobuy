# 基础档案实拍

采用真实 App 后台布局，商家身份和接口由本地合成夹具提供。列表使用长名，货架保留一个失联行程，地域选至市区。390×844、767×844、1280×800 为浏览器视口，长页保留滚动内容。

|页面|修前英文|简中 390|繁中 390|英文 390|日文 390|日文 767|简中 1280|英文空态 390|
|---|---|---|---|---|---|---|---|---|
|供应商|[修前](before0.jpg) [编辑](beforeedit.jpg)|[页面](0-zh-CN-390.jpg) [编辑](0-zh-CN-390-edit.jpg) [高级](0-zh-CN-390-advanced.jpg)|[页面](0-zh-TW-390.jpg) [编辑](0-zh-TW-390-edit.jpg) [高级](0-zh-TW-390-advanced.jpg)|[页面](0-en-US-390.jpg) [编辑](0-en-US-390-edit.jpg) [高级](0-en-US-390-advanced.jpg)|[页面](0-ja-JP-390.jpg) [编辑](0-ja-JP-390-edit.jpg) [高级](0-ja-JP-390-advanced.jpg)|[页面](0-ja-JP-767.jpg) [编辑](0-ja-JP-767-edit.jpg) [高级](0-ja-JP-767-advanced.jpg)|[页面](0-zh-CN-1280.jpg) [编辑](0-zh-CN-1280-edit.jpg) [高级](0-zh-CN-1280-advanced.jpg)|[页面](0-en-US-390-empty.jpg) [新增](0-en-US-390-empty-new.jpg)|
|区域货架|[修前](before1.jpg)|[页面](1-zh-CN-390.jpg)|[页面](1-zh-TW-390.jpg)|[页面](1-en-US-390.jpg) [选择](1-en-US-390-pick.jpg)|[页面](1-ja-JP-390.jpg)|[页面](1-ja-JP-767.jpg)|[页面](1-zh-CN-1280.jpg) [选择](1-zh-CN-1280-pick.jpg)|[页面](1-en-US-390-empty.jpg)|
|币种|[修前](before2.jpg)|[页面](2-zh-CN-390.jpg)|[页面](2-zh-TW-390.jpg)|[页面](2-en-US-390.jpg)|[页面](2-ja-JP-390.jpg)|[页面](2-ja-JP-767.jpg)|[页面](2-zh-CN-1280.jpg)|[页面](2-en-US-390-empty.jpg)|
|地域|[修前](before3.jpg)|[页面](3-zh-CN-390.jpg)|[页面](3-zh-TW-390.jpg)|[页面](3-en-US-390.jpg)|[页面](3-ja-JP-390.jpg)|[页面](3-ja-JP-767.jpg)|[页面](3-zh-CN-1280.jpg)|[页面](3-en-US-390-empty.jpg)|

[逐图计算样式](styles.jsonl) 按控件类、宽、高、最小宽高、圆角、边框颜色和宽度、背景、阴影排列。small 为任一边小于 44px 的测量目标，开关取带标签热区。overflow 记录主内容、表格、选中项、弹窗和选项文本水平溢出。leak 检查合成内部键、未解析行程编号、规则原始字段和未翻译的新词条。

供应商的高级截图由用户展开规则编辑后采集。jsonLabel 标记格式说明中的 JSON 字样，leak 对展开输入同时检查合成内部键和应当由常规字段管理的规则名。高级区仅编辑额外的规则对象。
