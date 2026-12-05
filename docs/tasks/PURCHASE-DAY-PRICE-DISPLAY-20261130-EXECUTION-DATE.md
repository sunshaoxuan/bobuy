# 独立行程执行日期（2026-12-05 云端候选）

## 授权范围与停点

- 增量基线：`8499ec700ed34c1e3d3829e3705e6b5dafe1e6b2`；目标分支 `codex-trip-execution-date-20261205`。
- 只改 `Trip`、`TripWriteRequest`、`BobbuyStore`、既有 Trips 表单/API/四语、迁移及其定向测试；不带入售价或其他功能。
- 云端只开发、测试、提交并建立独立 PR；禁止生产写入、合并或部署。#246 继续由其所有者负责，本机 PM 负责 PR 时序、合并、发布和发布后实测。

## 行为与数据约束

- 新建时表单在操作者尚未触碰执行日期前，使执行日期跟随送货日期；显式选择后分别提交。服务端兼容旧客户端：新建省略 `executionDate` 时取送货日期。
- 已保存行程可分别改两日；旧客户端更新省略 `executionDate` 时保留已存值。执行日期不参与售价、送货可订性、状态、冻结或权限判断。
- `V61.1__trip_execution_date.sql` 以 `ADD COLUMN IF NOT EXISTS`、`CREATE OR REPLACE FUNCTION` 和 PostgreSQL 18.6 支持的 `CREATE OR REPLACE TRIGGER` 保持 SQL 自身可重复执行；每次仍只以 `WHERE execution_date IS NULL` 按送货日期补齐缺值，随后设为非空。数据库 `BEFORE INSERT` 创建默认只处理 INSERT 的空/遗漏字段，因此滚动发布中的旧实例以及应用回退仍可写入；送货日期 UPDATE 不会触碰执行日期。这是新列的永久数据库创建约束，不是运行期读取旧字段的长期 fallback，故无临时触发器清理版本。
- 版本必须在候选 V62/V64 前落地。若其中任一版本先进入目标库，云端须从最新 `main` 重新编号并做最小合并；不得在已应用 Flyway 历史上改名。应用回退可保留新增列/触发器，老版本 INSERT/UPDATE 可执行；数据库回退只允许按既有停写备份恢复规则执行，恢复写入后不得用旧快照覆盖新写入。

## 修改与最小验证映射

| 修改 | 最小验证 |
| --- | --- |
| Trip/API 的默认、独立保存、旧更新省略 | `TripControllerIntegrationTest` |
| Trips 表单双日期联动、显式分开、编辑保存 | `Trips.test.tsx` |
| 四语/API 类型 | `check:i18n`、`tsc --noEmit` |
| PostgreSQL 回填/兼容触发器/非空 | 在真实 PostgreSQL 18.6 合成旧表上直接连续执行 SQL 两次，再核对旧行程回填、原列 INSERT、旧 UPDATE、显式新 INSERT/UPDATE、重复写入保护；Flyway 对同一版本正常只执行一次，不能把 Flyway 的 once-only 执行描述成 SQL replay 覆盖 |
| 日期字段 0.5px 最小字形居中修正与布局 | 真实 Chromium 1280×800、390×844 截图和计算样式；桌面日期并排，手机无横向溢出，热区 ≥44px |

不运行全量测试、全栈构建或无关 E2E。GitHub 原生 PR checks 由 GitHub 执行。

## UI/UX 标准验收条款

功能与美观同时验收，须符合 `docs/ui-ux-guidelines.md`：
- 功能按本任务需求逐条通过，不改变未授权行为。
- 视觉复用既有 Trips 表单、token 和组件；日期控件桌面并排、手机自然单列。
- 保留默认 / hover / focus-visible / active，触控目标 ≥44px，键盘可操作并有可见标签。
- 四语（含 en-US / ja-JP）在 390px 不溢出、不重叠。
- PR 附 390×844 与 1280×800 的改动区域真实运行截图和目标计算样式。
- 只执行上述定向检查；PR checks 通过。

## 当前云端证据与限制

- 前端定向 Vitest：5 项通过（默认跟随、显式独立、必填、编辑、冻结）。
- `check:i18n`：2197 个资源键及引用通过。
- 当前容器 Maven 父 POM 下载被 Maven Central 403 阻断；不把它写成后端通过。容器也没有 PostgreSQL 客户端/服务端或 Docker，不能用 H2 冒充 PostgreSQL 触发器证据。
- Playwright 包存在但 Chromium 可执行文件未安装，云端无法生成本次 0.5px 修正后的真实截图；没有用模拟图替代。PM 合并前须按上述视口补齐真实 1:1 Chrome 证据。
- 本机/CI 可复现：
  - `cd backend && ./mvnw -Dtest=TripControllerIntegrationTest test`
  - `cd frontend && npm test -- --run src/pages/__tests__/Trips.test.tsx`
  - `cd frontend && npm run check:i18n && npm run typecheck`
  - 在一次性真实 PostgreSQL 18.6 库先迁移到 V61，再直接连续执行 `V61.1__trip_execution_date.sql` 两次；依次核对旧行程回填、仅原列 INSERT、仅送货日 UPDATE、双日期 INSERT、分别 UPDATE、再次仅原列 INSERT，且所有 `execution_date` 非空。这里验证的是 SQL replay；Flyway 对已成功登记的同一版本不会再执行。不要对生产执行此合成验证。

## 发布与回退交接

本机 PM 合并前必须取得 GitHub 原生 checks、真实 PostgreSQL 合成验证以及双视口实拍；任一缺失即停在 PR。发布时确认 Flyway 实际排序未被 V62/V64 抢先；若抢先则交回云端重新编号。发布后本机以同角色新建默认/显式日期、编辑各自日期并刷新复核，不创建真实顾客订单。应用回退沿用旧二进制且保留兼容列和 INSERT 默认；不删除列、不全局停写、不重写其他业务数据。
