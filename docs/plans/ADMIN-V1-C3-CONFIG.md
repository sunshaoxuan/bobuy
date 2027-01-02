# ADMIN V1 C3 一期部署参数

基线为 origin/main b3a20b85，执行定稿第 6、7 节的上线控制。本批仅授权本地接线和静态检查，CI、合入及发布由 PM 负责。

## 范围和最小验证

* CD 只上传 compose.production.yml，故在生产覆盖文件 的 core-service 透传已有的四个名单和六个布尔参数。用隔离环境和假值渲染基线基础文件与生产覆盖组合，检查未配置时不注入值，显式配置原样传递且仅进入 core。对照后端属性及默认值核对 Spring 环境变量名。
* 接入 #314 07b7c72e 使用的 VITE_PROCUREMENT_SUMMARY。静态检查 CD 构建步骤、Compose 本地构建、前端 Dockerfile 到 npm 构建的默认关闭和显式 true 传递。仅检查参数，不改界面或业务权限。
* 不读实际环境文件或密钥，不启动服务、构建镜像、访问生产或写入业务数据。不修改商城、二期及其他流程。

## 停用

撤销相应授权或显式关闭开关并重建受影响容器。已转换行程保留只读保护，持久停用须与激活名单互斥。前端汇总须关闭构建变量并重新发布前端镜像。保留业务记录。

## PM 配置交接

沿用 CD 的 Compose 插值来源，基础环境文件在前，可选加密运行环境文件在后，宿主进程同名变量优先。只给 core-service 传递明确提供的参数。未提供时沿用 Spring 现有配置，应用内置布尔默认 false、名单默认空。Spring 环境名去掉连字符，点换为下划线，再转大写。不要同时配置同一属性的其他拼法。

|变量|用途|
|---|---|
|BOBBUY_ROLLOUT_STOCKMERCHANTS|独立无行程囤货，商家 ID 列表，不授权订单|
|BOBBUY_ROLLOUT_ACTIVETRIPS|商家ID:行程ID 列表，启动时核对归属及历史，仅选已发布且没有历史业务的新行程，在首次旧写入前应用|
|BOBBUY_ROLLOUT_STOPTRIPS|相同格式，持久只读，不可用重新添加激活配置恢复|
|BOBBUY_PRODUCTBASIS_ENABLED|商品计价基础|
|BOBBUY_PRODUCTBASIS_GIFTMERCHANTS|赠品商家 ID 列表，另需商品计价基础|
|BOBBUY_MOBILEPURCHASE_ENABLED|手机采购|
|BOBBUY_FIELDLABEL_ENABLED|标签识别|
|BOBBUY_DELIVERY_ENABLED|配送执行接口|
|BOBBUY_STATEMENTS_ENABLED|结算接口，含已出单收款|
|BOBBUY_PROCUREMENT_SUMMARY_ENABLED|采购汇总接口|

名单使用英文逗号分隔，ID 为正整数，布尔使用 true 或 false。先合成验证，再只给指定范围授权，替换全部 core 实例并核对启动记录 effective=ACTIVE。移除激活授权前核对其他配置源，临时停用须保证有效名单已移除该项。独立库存单独撤权。接口开关作用于整个服务，不能依赖行程撤权关闭已出单收款。

#314 07b7c72e 的 ProcurementDashboard.tsx 第 588 行仅在构建值为小写 true 时展示汇总。CD 的 build 作业使用 GitHub 仓库 Actions 变量 VITE_PROCUREMENT_SUMMARY，默认 false，不使用 deploy 作业的 production 环境变量。Compose 本地构建使用同名变量，直接构建使用同名 Docker build arg。须有包含消费端代码的镜像和后端汇总开关，运行时修改容器变量不会改变页面。单独修改变量不触发 CD。前端值公开，不可放入授权名单或密钥。

## 静态结果

* Docker Compose v5.3.0 config 使用临时 HOME、空进程环境及独立假值文件。基线 docker-compose.yml 加候选生产覆盖文件，未设置与显式假值两例通过，十项均与源码名称和默认规则匹配，显式值仅传入 core。候选本地 Compose 前端构建参数未设置和 true 两例通过。
* 解析 CD YAML 并以输出参数的 shell 函数替代 docker，前端命令 false 和 true 两例通过，Dockerfile 的 ARG 位于 npm run build 前。基线不含 #314 消费代码，未运行镜像构建、Spring、UI 或线上验证。
