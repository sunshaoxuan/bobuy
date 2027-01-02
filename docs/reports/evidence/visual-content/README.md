# 分类与推荐实拍

本地 Chromium，合成接口。390 和 767 高 844，1280 高 800。改前均为简中 390。每个数字链接为独立原尺寸截图。

|状态|改前|简 390|繁 390|日 390|英 390|简 767|简 1280|平台 390|
|---|---|---|---|---|---|---|---|---|
|长文件名||[01.1](after-zh-CN-390-file.png)|[01.2](after-zh-TW-390-file.png)|[01.3](after-ja-JP-390-file.png)|[01.4](after-en-US-390-file.png)|[01.5](after-zh-CN-767-file.png)|[01.6](after-zh-CN-1280-file.png)|[01.7](after-zh-CN-390-platform-file.png)|
|路径预览|[02.0](before-zh-CN-390-import.png)|[02.1](after-zh-CN-390-import.png)|[02.2](after-zh-TW-390-import.png)|[02.3](after-ja-JP-390-import.png)|[02.4](after-en-US-390-import.png)|[02.5](after-zh-CN-767-import.png)|[02.6](after-zh-CN-1280-import.png)|[02.7](after-zh-CN-390-platform-import.png)|
|无效行||[03.1](after-zh-CN-390-invalid.png)|||||||
|结构预览||[04.1](after-zh-CN-390-structure.png)|[04.2](after-zh-TW-390-structure.png)|[04.3](after-ja-JP-390-structure.png)|[04.4](after-en-US-390-structure.png)|[04.5](after-zh-CN-767-structure.png)|[04.6](after-zh-CN-1280-structure.png)|[04.7](after-zh-CN-390-platform-structure.png)|
|分类层级|[05.0](before-zh-CN-390-tree.png)|[05.1](after-zh-CN-390-tree.png)|[05.2](after-zh-TW-390-tree.png)|[05.3](after-ja-JP-390-tree.png)|[05.4](after-en-US-390-tree.png)|[05.5](after-zh-CN-767-tree.png)|[05.6](after-zh-CN-1280-tree.png)|[05.7](after-zh-CN-390-platform-tree.png)|
|移动|[06.0](before-zh-CN-390-move.png)|[06.1](after-zh-CN-390-move.png)|[06.2](after-zh-TW-390-move.png)|[06.3](after-ja-JP-390-move.png)|[06.4](after-en-US-390-move.png)|[06.5](after-zh-CN-767-move.png)|[06.6](after-zh-CN-1280-move.png)|[06.7](after-zh-CN-390-platform-move.png)|
|改名||[07.1](after-zh-CN-390-rename.png)|[07.2](after-zh-TW-390-rename.png)|[07.3](after-ja-JP-390-rename.png)|[07.4](after-en-US-390-rename.png)|[07.5](after-zh-CN-767-rename.png)|[07.6](after-zh-CN-1280-rename.png)|[07.7](after-zh-CN-390-platform-rename.png)|
|推荐列表|[08.0](before-zh-CN-390-list.png)|[08.1](after-zh-CN-390-list.png)|[08.2](after-zh-TW-390-list.png)|[08.3](after-ja-JP-390-list.png)|[08.4](after-en-US-390-list.png)|[08.5](after-zh-CN-767-list.png)|[08.6](after-zh-CN-1280-list.png)||
|草稿编辑|[09.0](before-zh-CN-390-edit.png)|[09.1](after-zh-CN-390-edit.png)|[09.2](after-zh-TW-390-edit.png)|[09.3](after-ja-JP-390-edit.png)|[09.4](after-en-US-390-edit.png)|[09.5](after-zh-CN-767-edit.png)|[09.6](after-zh-CN-1280-edit.png)||
|期次来源|[10.0](before-zh-CN-390-date.png)|[10.1](after-zh-CN-390-date.png)|[10.2](after-zh-TW-390-date.png)|[10.3](after-ja-JP-390-date.png)|[10.4](after-en-US-390-date.png)|[10.5](after-zh-CN-767-date.png)|[10.6](after-zh-CN-1280-date.png)||
|商品核对|[11.0](before-zh-CN-390-item.png)|[11.1](after-zh-CN-390-item.png)|[11.2](after-zh-TW-390-item.png)|[11.3](after-ja-JP-390-item.png)|[11.4](after-en-US-390-item.png)|[11.5](after-zh-CN-767-item.png)|[11.6](after-zh-CN-1280-item.png)||
|解除确认||[12.1](after-zh-CN-390-unlink.png)|[12.2](after-zh-TW-390-unlink.png)|[12.3](after-ja-JP-390-unlink.png)|[12.4](after-en-US-390-unlink.png)|[12.5](after-zh-CN-767-unlink.png)|[12.6](after-zh-CN-1280-unlink.png)||
|平台菜单||||||||[13.7](after-zh-CN-390-platform-menu.png)|

[修前计算样式](before.json) · [修后计算样式](after.json) · [范围和验证记录](../../../plans/ADMIN-V1-VISUAL-CONTENT.md) · [复验脚本](../../../../frontend/scripts/visual-content.mjs)

简中 390 的首张推荐卡由 507px 缩至 305px。编辑区原有 20 个低于 44px 的目标，期次区勾选高 22px。整改后页面样本未测到小于 44px 的目标。全局抽屉另列，文字链接高度 17px，分类导入菜单行 248×46，距右侧 12px、顶边 6px 处实际命中该链接，见 menuHit。平台账号页脚仍为商家账户。

74 张修后画面的文档横向溢出均为 0。桌面导入表内另测为 0。记录包含控件尺寸、圆角、边框、背景及阴影，后补指标只在对应样本中出现。exposed 仅匹配本次模拟内部标识与大写枚举。业务货号、操作方的原始标记、可展开的来源校验信息及文件匹配字段按用途保留。空格表示未取样或不适用。
