# 商品档案录入与页尾

本地 Chromium，合成数据。390 和 767 高 844，1280 高 800。第一件商品无图，第二件有图。四条待补任务按 35589、80015、35589、96692 排列。旧页尾与新页尾使用相同输入。

|状态|简 390|繁 390|英 390|日 390|简 767|简 1280|
|---|---|---|---|---|---|---|
|原页尾|[图](zh-CN_390-before.jpg) [值](zh-CN_390-before.json)||||||
|入口|[图](zh-CN_390-top.jpg) [值](zh-CN_390-top.json)|[图](zh-TW_390-top.jpg) [值](zh-TW_390-top.json)|[图](en-US_390-top.jpg) [值](en-US_390-top.json)|[图](ja-JP_390-top.jpg) [值](ja-JP_390-top.json)|[图](zh-CN_767-top.jpg) [值](zh-CN_767-top.json)|[图](zh-CN_1280-top.jpg) [值](zh-CN_1280-top.json)|
|新页尾|[图](zh-CN_390-bottom.jpg) [值](zh-CN_390-bottom.json)||||[图](zh-CN_767-bottom.jpg) [值](zh-CN_767-bottom.json)|[图](zh-CN_1280-bottom.jpg) [值](zh-CN_1280-bottom.json)|
|任务列表|[图](zh-CN_390-tasks.jpg) [值](zh-CN_390-tasks.json)|[图](zh-TW_390-tasks.jpg) [值](zh-TW_390-tasks.json)|[图](en-US_390-tasks.jpg) [值](en-US_390-tasks.json)|[图](ja-JP_390-tasks.jpg) [值](ja-JP_390-tasks.json)|[图](zh-CN_767-tasks.jpg) [值](zh-CN_767-tasks.json)|[图](zh-CN_1280-tasks.jpg) [值](zh-CN_1280-tasks.json)|
|原因与资料|[图](zh-CN_390-reason.jpg) [值](zh-CN_390-reason.json)||||[图](zh-CN_767-reason.jpg) [值](zh-CN_767-reason.json)|[图](zh-CN_1280-reason.jpg) [值](zh-CN_1280-reason.json)|
|货号表单|[图](zh-CN_390-entry.jpg) [值](zh-CN_390-entry.json)||||[图](zh-CN_767-entry.jpg) [值](zh-CN_767-entry.json)|[图](zh-CN_1280-entry.jpg) [值](zh-CN_1280-entry.json)|

值文件含实际加载模块摘要、页面横向溢出、模拟内部值及原始状态码检测、首个品名下沿和控件尺寸。controls 各列依次为标签、上沿、宽、高、最小宽高、圆角、边框色、边框宽、背景、阴影。底部和抽屉保留修正桌面入口高度前的记录，桌面入口最终高度以 1280 首屏为准。选择器的 30px 搜索输入位于 44px 可点击外框内。任务展开行为 56px 高。

商品档案首屏的货号录入和拍照并排，390 高度均 44px。1280 录入区四项控件高度均 54px。记录序号在本次页面会话内区分任务，刷新列表时随任务保留。模拟接口不提交真实业务请求，表单实拍止于输入，提交和回调由组件测试验证。
