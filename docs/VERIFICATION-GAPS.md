# 验证缺口清单（3.0.0.RELEASE）

> 本仓的自动化门禁（后端 5,574 单测、前端 2,631 契约 + 73 Vitest、MCP 54 契约与三端 SEA E2E、240/240 可达性、42/42 Playwright WCAG 2.1 AA）覆盖度很高，越是如此越要诚实列明**自动化没有真正覆盖的边界**，防止把「全绿」误读成「无风险」。

## 一、需要真实凭据或真实环境

| 项 | 为什么没验 | 间接证据 |
|---|---|---|
| **真实宿主登录态的端到端流转** | 开源仓规禁止把真实凭据或私网 SSO 域名写进仓库或脚本，因此 CI 与本地预览仅验证可配置登录跳转契约与无效 token 拦截路径 | `hostLogin.test.ts` 验证宿主显式配置登录入口、60 秒防抖与未配置不劫持；正常登录态交互由接入宿主自身的集成 E2E 覆盖 |
| **云厂商高配/异常实时指标样本** | 公共 CI runner 无法连接云托管数据库/消息队列/Nacos 集群，仅覆盖离线契约、Mock 协议帧与 H2/PG 方言探针 | 各中间件 Scanner、DetailPanel、MCP 诊断动作均有高覆盖单测与严格 Draft 2020-12 schema 校验；真实云连接需在接入方测试环境验证 |
| **微信 WebView / 真机 iOS Safari** | CI 使用无头 Chromium 仿真移动视口（390×844），未连接真机 iOS Safari 或 X5 WebView 核验安全区与动态视口缩放 | 布局遵循 `100dvh`、`viewport-fit=cover` 与 `-webkit-text-size-adjust` 静态守卫，并经过 240/240 四视口可达性与 42/42 Playwright 实机验证 |
| **第三方宿主 iframe 嵌套策略** | 预览站与 Demo Host 使用同源容器验证内高与滚动链，无法穷举接入方自定义 CSP、跨域 `X-Frame-Options` 或外层布局约束 | 控制台采用纯相对路径资源（`base: './'`）与 `100%` 弹性高度，接入方需在目标宿主页面按 `docs/QUALITY-CHECKLIST.md` 复核 |

## 二、浏览器环境限制

| 项 | 为什么没验 | 间接证据 |
|---|---|---|
| **主观视觉审美与品牌适配** | headless Chromium 与 axe-core 可以量化对比度（WCAG 2.1 AA）、零横向裁切、零重叠和聚焦顺序，但无法替人眼裁定不同显示器的观感舒适度 | `tokenContrastSurfaces.test.ts`、`verify-reachability.mjs`（240/240）、`probe-a11y.mjs`（11/11）与 `console-smoke-a11y.spec.ts`（42/42）守住亮暗双主题硬性底线 |
| **高 DPI 与多语言系统字体差异** | CI 在 Linux（Ubuntu）headless Chrome 下验证 DejaVu/Noto 字体宽容度，无法穷举所有操作系统自定义系统字体组合 | 已针对 Linux 宽字形专项校准按钮最小命中宽与 KV 列宽，四档视口（host / laptop / tablet / mobile）横向裁切清零 |

## 三、预览站模拟不了的行为

| 项 | 为什么没验 | 间接证据 |
|---|---|---|
| **真实 PostgreSQL 16 并发锁与海量数据执行计划** | 前端预览站（`flat-preview.mjs`）和无后端演示站（`demo-backend.mjs`）均基于内存态合成数据，不执行真实数据库事务、锁竞争或并发扫描 | 后端提供 5,574 条单测与 SQL 契约测试（覆盖 `V28`–`V35` 迁移脚本、`SET LOCAL lock_timeout`、covering index 与虚拟线程并发隔离），真实千万级/百万级查询计划需在目标 PG 16 / PolarDB 实例结合 `EXPLAIN (ANALYZE)` 核验 |
| **多实例分布式锁与跨节点缓存失效** | 内存态预览站与单进程 Demo Host 为单节点，不模拟多实例同时触发扫描、ShedLock 抢锁或缓存版本漂移 | 后端通过 `ShedLock` 分布式锁测试、SWR 缓存逐出回归测试与并发读写单测覆盖核心状态机 |
| **真实流式长耗时任务的极端网络抖动** | 预览站不模拟弱网丢包、代理缓冲截断 SSE 或上游长连接半开 | 后端 `McpCancellationTest` 覆盖请求取消与任务隔离，前端 SSE 接入 `@microsoft/fetch-event-source` 与 `Last-Event-ID` 断线重连契约测试 |
