# 手机购物与地区集成

冻结来源为 main 44f355d111b254edebb1964cf5615bc949dfdcb1，地区 fe295cc5c53dc40e142ba44e4fe0ab1dc096a6b5，网页 f7564b4e4695955b70bfa03f20c52bd0229b27ec，iOS f65e437ee8e4327e17fe64e824948d03e9a28ffd，原 QA e10453d4ce9c22cc18dd0d6f5373c7eec0fa18bc。保留原分支。

以原购物任务文档和区域方案为指导。集成只调整未发布地区迁移、直接兼容问题及隔离验收辅助。PostgreSQL 从 main 的 V62 升级，复用 #252 V63 地址簿，地区使用 V64。对合成旧数据检查升级、历史完整性及 Flyway 重跑。只运行受影响 PostgreSQL、地区前端和顾客购物回放。保留 #251 已过模拟器及 #252 单独通过的定向证据。

验收包使用独立只允许一个获批 HTTPS 节点的 Debug 工程。原只读网关保持冻结。另起购物专用环回监听，绑定一次性数据库、两个合成顾客与必要路由，阻止结账、管理、注册、语音及外部反代。PM 在隔离节点受保护文件配置测试凭据，私网单设备准入由 PM 验证。

参考 [Apple 安全区](https://developer.apple.com/design/human-interface-guidelines/layout) 和 [WebKit 安全区](https://webkit.org/blog/7929/designing-websites-for-iphone-x/)，沿用上一批四语和触区证据。Gemini 图像复核当前仍缺入口，真机由 PM 检查。
