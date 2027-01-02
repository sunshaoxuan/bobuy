# 后台首页组实拍

## PM 复核后更新的审核页

下表替代原审核页列。其余页面沿用原表。使用四条记录验证按操作人、发布状态组合、发送人回退及恢复。缺少两种标识的记录只参与全部结果。进入 frontend 后只复测本项可执行 `node ../docs/reports/evidence/visual-home/check.cjs audit`。

|样本|全部|选择记录|同一操作人|测量|
|---|---|---|---|---|
|zh-CN-390|[查看](actor-zh-CN-390-audit.png)|[查看](actor-zh-CN-390-options.png)|[查看](actor-zh-CN-390-filtered.png)|[查看](actor-zh-CN-390.json)|
|zh-TW-390|[查看](actor-zh-TW-390-audit.png)|[查看](actor-zh-TW-390-options.png)|[查看](actor-zh-TW-390-filtered.png)|[查看](actor-zh-TW-390.json)|
|en-US-390|[查看](actor-en-US-390-audit.png)|[查看](actor-en-US-390-options.png)|[查看](actor-en-US-390-filtered.png)|[查看](actor-en-US-390.json)|
|ja-JP-390|[查看](actor-ja-JP-390-audit.png)|[查看](actor-ja-JP-390-options.png)|[查看](actor-ja-JP-390-filtered.png)|[查看](actor-ja-JP-390.json)|
|en-US-767|[查看](actor-en-US-767-audit.png)|[查看](actor-en-US-767-options.png)|[查看](actor-en-US-767-filtered.png)|[查看](actor-en-US-767.json)|
|zh-CN-1280|[查看](actor-zh-CN-1280-audit.png)|[查看](actor-zh-CN-1280-options.png)|[查看](actor-zh-CN-1280-filtered.png)|[查看](actor-zh-CN-1280.json)|

## 首页组原验收

本地 Chromium，合成样本，写请求在浏览器拦截。图均为 PNG。各行最后两列记录加载资源摘要、检查结果与控件样式。日常状态中行程全页截图的固定底栏会覆盖截图中段，滚动列表及页底图用于核对实际可达性。宽屏菜单随页面实拍。

|视口与语言|看板|菜单|行程|列表|详情|对账|审核|删除|取消表单|取消记录|页面测量|风险测量|
|---|---|---|---|---|---|---|---|---|---|---|---|---|
|zh-CN-390|[查看](zh-CN-390-dashboard.png)|[查看](zh-CN-390-menu.png)|[查看](zh-CN-390-trips.png)|[查看](risk-zh-CN-390-list.png)|[查看](zh-CN-390-detail.png)|[查看](zh-CN-390-ledger.png)|[查看](zh-CN-390-audit.png)|[查看](zh-CN-390-delete.png)|[查看](risk-zh-CN-390-cancel.png)|[查看](risk-zh-CN-390-record.png)|[查看](zh-CN-390.json)|[查看](risk-zh-CN-390.json)|
|zh-TW-390|[查看](zh-TW-390-dashboard.png)|[查看](zh-TW-390-menu.png)|[查看](zh-TW-390-trips.png)|[查看](risk-zh-TW-390-list.png)|[查看](zh-TW-390-detail.png)|[查看](zh-TW-390-ledger.png)|[查看](zh-TW-390-audit.png)|[查看](zh-TW-390-delete.png)|[查看](risk-zh-TW-390-cancel.png)|[查看](risk-zh-TW-390-record.png)|[查看](zh-TW-390.json)|[查看](risk-zh-TW-390.json)|
|ja-JP-390|[查看](ja-JP-390-dashboard.png)|[查看](ja-JP-390-menu.png)|[查看](ja-JP-390-trips.png)|[查看](risk-ja-JP-390-list.png)|[查看](ja-JP-390-detail.png)|[查看](ja-JP-390-ledger.png)|[查看](ja-JP-390-audit.png)|[查看](ja-JP-390-delete.png)|[查看](risk-ja-JP-390-cancel.png)|[查看](risk-ja-JP-390-record.png)|[查看](ja-JP-390.json)|[查看](risk-ja-JP-390.json)|
|en-US-390|[查看](en-US-390-dashboard.png)|[查看](en-US-390-menu.png)|[查看](en-US-390-trips.png)|[查看](risk-en-US-390-list.png)|[查看](en-US-390-detail.png)|[查看](en-US-390-ledger.png)|[查看](en-US-390-audit.png)|[查看](en-US-390-delete.png)|[查看](risk-en-US-390-cancel.png)|[查看](risk-en-US-390-record.png)|[查看](en-US-390.json)|[查看](risk-en-US-390.json)|
|en-US-767|[查看](en-US-767-dashboard.png)|[查看](en-US-767-menu.png)|[查看](en-US-767-trips.png)|[查看](risk-en-US-767-list.png)|[查看](en-US-767-detail.png)|[查看](en-US-767-ledger.png)|[查看](en-US-767-audit.png)|[查看](en-US-767-delete.png)|[查看](risk-en-US-767-cancel.png)|[查看](risk-en-US-767-record.png)|[查看](en-US-767.json)|[查看](risk-en-US-767.json)|
|zh-CN-1280|[查看](zh-CN-1280-dashboard.png)| |[查看](zh-CN-1280-trips.png)| |[查看](zh-CN-1280-detail.png)|[查看](zh-CN-1280-ledger.png)|[查看](zh-CN-1280-audit.png)|[查看](zh-CN-1280-delete.png)|[查看](risk-zh-CN-1280-cancel.png)|[查看](risk-zh-CN-1280-record.png)|[查看](zh-CN-1280.json)|[查看](risk-zh-CN-1280.json)|
|before-zh-CN-390|[查看](before-zh-CN-390-dashboard.png)|[查看](before-zh-CN-390-menu.png)|[查看](before-zh-CN-390-trips.png)| |[查看](before-zh-CN-390-detail.png)|[查看](before-zh-CN-390-ledger.png)|[查看](before-zh-CN-390-audit.png)|[查看](before-zh-CN-390-delete.png)|[查看](risk-before-zh-CN-390-cancel.png)|[查看](risk-before-zh-CN-390-record.png)|[查看](before-zh-CN-390.json)|[查看](risk-before-zh-CN-390.json)|
|before-zh-CN-1280|[查看](before-zh-CN-1280-dashboard.png)| |[查看](before-zh-CN-1280-trips.png)| |[查看](before-zh-CN-1280-detail.png)|[查看](before-zh-CN-1280-ledger.png)|[查看](before-zh-CN-1280-audit.png)|[查看](before-zh-CN-1280-delete.png)| | |[查看](before-zh-CN-1280.json)| |

[日语页底](bounds-ja-JP-390-bottom.png) · [手机外层触区](bounds-ja-JP-390.json) · [宽屏日期控件](bounds-zh-CN-1280.json)

controls 每行依次为文案或类名、宽、高、最小宽、最小高、圆角、边框宽、边框色、背景色、阴影。日期输入看 .ant-picker 外层，22px 为内部文字框。日语采购入口修前宽 26px，复测取 risk-ja-JP-390 的 list 与页底图。补测资源见 repairAssets。cancelFocused 指删除弹窗打开时取消键获得焦点。leaks 检查合成技术标记，不保证识别任意自由文本。

## 复验

在 frontend 运行已有 Vite，绑定 127.0.0.1 端口 5711。在同目录运行下列命令。可用 CHROME 指定本机 Chromium 路径。默认输出到 frontend/visual-home-results，已有 JSON 的组合跳过。复验新输入时设置 EVIDENCE_DIR 指向新目录。脚本不访问生产。

```sh
node ../docs/reports/evidence/visual-home/check.cjs
node ../docs/reports/evidence/visual-home/check.cjs risk
node ../docs/reports/evidence/visual-home/check.cjs bounds
```
