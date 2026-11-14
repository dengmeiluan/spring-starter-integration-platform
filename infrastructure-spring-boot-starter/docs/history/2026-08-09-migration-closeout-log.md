# 2026-08-09 基础设施 starter 迁移收官（Task 6-9）

## 总述

迁移计划 `docs/superpowers/plans/2026-08-08-infrastructure-starter-migration.md`（平台仓）**Task 0-9 全部完成**。quotehub 基础设施模块（连接中心+资源中心）已整体迁出为通用 starter `com.innodealing.infra:infrastructure-spring-boot-starter:1.0.0.RELEASE`，quotehub 切换为纯宿主（3 个 SPI adapter + iframe 壳），原实现前后端全量删除。浏览器冒烟 6 项 ALL_PASS。

## 双仓 commit 链

**平台仓** `D:\idea_project\spring-starter-integration-platform`（master）：
`38ea537+e81d026+12d65e5`(Task1) → `10d046d+628e610`(Task2) → `3349304+09891e4+5a3475a`(Task3) → `67f2ba8`(Minor) → `45b509d+0df95b4`(Task4 console) → `17e9ba0+4fa8ed0`(Task5 文档) → `6bad373`(BACKLOG 13) → `f072457`(BACKLOG 14) → `e1f0b64`(SqlSessionFactory 冲突修复) → `36cc678`(flyway 缺席 no-op migrator)

**worktree**（分支 codex/infrastructure-ux-deepening）：
`3d0f337`(Task7 引依赖+adapter+errorCode 钩子) → `108d167`(adapter Minor 修复) → `f907171`(**Task8 原子切换回滚点**：414 文件 +179/−95116，删 257 源+91 测试+6 XML+前端 22 页面+2 api+23 契约测试)

## 测试口径（前后对照）

| 侧 | 迁移前 | 迁移后 | 说明 |
|---|---|---|---|
| worktree 后端 | 2338 | **33** | 删码移除 ~2305 个 infra 测试（Task0 基线 857 仅是命名模式子集，真实 infra 占比以删除实测为准）；33 = quotehub 自有 + adapter |
| worktree 前端 | 455 | **31** | 455−424=31 精确吻合（22 页面按实计） |
| starter 后端 | — | **2315** | 2311 + SqlSessionFactory 共存 2 + flyway 缺席 2 |
| starter console | — | **430** | node:test 契约测试 |

## 冒烟验收证据（Task 8 Step 4，6 项 ALL_PASS）

① iframe 全链路（188 连接/8 族/健康带 74%）② WS 刷新帧序列（QUEUED→4/188→5/5 完成，走 /ws/infrastructure）③ 资源搜索（56,860 逻辑/661,907 物理，mysql 命中 8 条）④ 审计落链（module=基础设施，GET+WS#REFRESH，status=1）⑤ 滚动隔离（主帧 scrollY=0，表格内部滚动）⑥ console 独立直开。另经三轮排障修复两个真实缺陷：vite 代理缺 `/quotehub/infrastructure-console` 转发（dev 落 SPA fallback）；SecurityConfig 默认 XFO DENY 拦截同源 iframe（改 SAMEORIGIN）。

## 用户待办（按序）

1. **`mvn clean deploy` 推 nexus**（平台仓 starter 目录执行；本地仓已 install 1.0.0.RELEASE 可直接用）。
2. **部署环境变量核对（关键）**：生产必须显式设 `QUOTEHUB_INFRA_ENABLED=true`——yml 键 `infrastructure.enabled: ${QUOTEHUB_INFRA_ENABLED:false}` 默认 false 会整个关掉 starter 装配。其余 `QUOTEHUB_INFRA_*` 环境变量名不变（yml 键路径从 `quotehub.infrastructure.*` 平迁为顶级 `infrastructure.*`，占位符名未动）。
3. deploy 后更新平台仓根 README 索引状态 + 删 starter README 的 install 前置注记（BACKLOG 条目 B 已登记）。

## 环境与排障要点

- worktree `.env` 键名与 infrastructure-validation worktree 完全一致（58=58），已核实无需再复制。
- **删码后必须 `mvn clean` 再启动**：target 陈旧 XML/class 残留会引发 ClassNotFound（本次踩实）。
- starter 两处宿主兼容修复（平台仓）：`infrastructureSqlSessionFactory` 经 BeanFactoryPostProcessor 标 `autowireCandidate=false`（Spring 5.x 无 `defaultCandidate`，6.1 才有）；flyway 缺席时 FallbackConfig 注册同名 no-op migrator Bean（`@DependsOn` 按名引用不断链）。
- 终端复用教训复发：harness 把后端命令调度到前端 terminal 杀掉了 vite——两服务各占独立 terminal 后避免穿插。
- PowerShell `Set-Content -Encoding UTF8` 会写 BOM：改中文文件注释用编辑器/SearchReplace，不要用 PS 文本替换。
- console 会话约定：iframe 内 console 从 localStorage `quote-hub-admin-auth`（zustand persist JSON）读 token，经 vite/生产同源共享；缺失症状=数据接口 401+WS POLICY_VIOLATION。

## BACKLOG（平台仓 docs/BACKLOG.md，共 14 条）

关键未了项：条目 13 审计 action 退化方法名推导（需精确文案再加 SPI）；条目 14 authenticateToken 每 WS 消息 2 次 DB 查询（高并发宿主接入前评估缓存化）；A 条 console 会话机制去 quotehub 耦合（第二个宿主接入前）。
