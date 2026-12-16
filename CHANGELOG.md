# Changelog

本仓采用**「初版（滚动更新）」**公开发布线：版本号按 `x.y.z.RELEASE` 递增，但公开仓库始终只保留一个初版提交、一个标签和一个滚动更新的 Release；每次发布直接覆盖刷新，不追加内部过程流水账。

## [3.0.0.RELEASE] - 2026-12-15

### 平台与后端底座现代化（Java 21 + Spring Boot 3.4.13）
- 全面升级至 **Java 21 LTS + Spring Boot 3.4.13 + Jakarta EE 10 + Virtual Threads**，迁移至 Spring Boot 3 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 标准自动装配，保持零 fat-jar 瘦库契约（`BOOT-INF=0`）。
- 全面引入成熟开源组件替换自研实现：Caffeine 3（根治缓存锁竞争与 SWR 30 分钟长尾策略）、Resilience4j 2（Bulkhead + CircuitBreaker）、Bucket4j 8（平滑令牌桶限流与 PG 状态持久化）、ShedLock 6（分布式锁）、Victools + NetworkNT JSON Schema Draft 2020-12、`java-diff-utils`、RE2J、Guava、IPAddress 与 Commons CSV。
- 补齐开源供应链发布档案（`-P release`）：`-sources.jar`、`-javadoc.jar`、CycloneDX 1.6 SBOM、可复现构建时间戳、GitHub Packages Maven 自动发布、以及 `docs/releasing.md` / `docs/release-body.md` 单一事实源闭环。

### PostgreSQL 16 / PolarDB 数据面收编与极限读写（V28–V35）
- 将 MCP 密钥、Bucket4j 限流桶、安全与调用审计、脱敏 Nacos 配置快照、服务依赖拓扑图与三阶统一检索（`EXACT` / `PREFIX` / `BM25` + `pg_trgm`）原生收编至 PostgreSQL，大幅简化运行架构。
- **`V35` 覆盖索引与物化聚合**：为 `infra_resource_logical_group` / `infra_resource_search_doc` 物化 `source_count` 并建立覆盖索引 `idx_infra_resource_search_doc_stats_v35`（`SET LOCAL lock_timeout = '10s'`），61,339 条逻辑资源统计聚合收敛至 ~15ms Index-Only Scan；`selectCountReconciliation` 重写为单趟 `GROUP BY`，并行化分面、选项与收养审计读取。

### AI 原生 MCP 控制面与诊断网关（Streamable HTTP · stdio · 33+ 客户端）
- 交付 **13 个读写分离工具 / 76 个动作 / 14 套内置 SRE 提示词 / 3 个只读资源 URI + 3 个 RFC 6570 模板**（普通只读 Key 自动裁剪为 9 个安全工具，清单 ≤ 32 KB）；重构 `McpToolInvoker` 为领域化处理器，新增一跳 SRE 诊断枢纽 `infra_diagnose`（`service` / `resource` / `connection` / `triage` / `env-diff` / `blast-radius`），虚拟线程并行诊断并支持授权目录兜底与 `AMBIGUOUS` 候选 `nextCall` 引导。
- 全部输出严格遵循 JSON Schema Draft 2020-12（零 `oneOf`、零 `null` 字段）；`census` 默认精简投影节省 ~95% 体积；新增 `X-MCP-Compact-Text: true` 紧凑文本请求头再降 **51.9%** 流量与文本 Token 且完整保留 `structuredContent`；全线统一支持 `query` / `keyword` / `q` 检索别名；可恢复错误统一返回可执行 `hint`、`validValues` 与 `nextCall`。
- 保持**生产写删永久硬禁**（`McpProductionGuard` fail-closed 6 环境白名单）、四档凭据口径错配回落 `meta`、Batch 逐条审计与配额防绕过、429/403 分层、2s 转异步真取消与 3 分钟硬顶、以及 `HMAC` 防篡改审计；随版提供 Windows / Linux / macOS ARM64 单文件 stdio 桥可执行文件、33+ 客户端一键落盘 CLI 与 `AGENT_SETUP.md`。

### 嵌入式控制台（React 19 + Ant Design 6 + Tailwind v4）
- 现代化重构连接中心、资源中心、配置中心（CodeMirror 6 + `@codemirror/merge` AST 校验与对比）、平台链接、接入与规则、流水线与 MCP 工作台；引入 TanStack Query v5 + TanStack Virtual、Zustand persist、ECharts 6 懒加载、`cmdk` 全局命令面板与 SSE `Last-Event-ID` 断点续传。
- 全量清除私有宿主域名硬编码，提供可配置宿主登录跳转契约与零后端静态演示站（GitHub Pages 7 页 0 泄漏请求）。
- 全量门禁达成：2,631 契约测试、73 Vitest 单测、TypeScript / ESLint / Knip 零报错、240/240 四视口可达性、6/6 跨面一致性、11/11 无障碍普查与 42/42 Playwright WCAG 2.1 AA 双主题实机验证。
