# 文档索引

> 不知道从哪读起？按你的身份选一行。

| 你是 | 从这里开始 | 读完大概要 |
|---|---|---|
| **第一次听说这个项目** | 仓根 [README](../README.md) → [QUICKSTART](QUICKSTART.md) | 10 分钟 |
| **要把 console 接进宿主** | [QUICKSTART](QUICKSTART.md) → [starter README](../infrastructure-spring-boot-starter/README.md) | 30 分钟 |
| **要接入自己的数据源** | [SPI 契约](SPI-CONTRACT.md) | 20 分钟 |
| **要让 AI 客户端用 MCP** | [AI 一键搭建与接入](../AGENT_SETUP.md) → [MCP 接入](../docs/MCP.md) | 10 分钟 |
| **想先看懂整体怎么搭的** | [架构](ARCHITECTURE.md) | 15 分钟 |
| **想改这个项目** | [CONTRIBUTING](../CONTRIBUTING.md) → [AGENTS.md](../AGENTS.md) | 20 分钟 |
| **关心设计与界面** | [设计系统](DESIGN-SYSTEM.md) → [MCP](MCP.md) | 18 分钟 |
| **想知道「哪些东西其实没验过」** | [验证缺口](VERIFICATION-GAPS.md) | 5 分钟 |

---

## 接入方要看的三份

### [QUICKSTART.md](QUICKSTART.md) — 从零到「看得到自己的连接」

三步：加依赖 → 实现一个 SecurityContext SPI → 启动。含三个前置条件
（pg_search 扩展 / `@Primary` DataSource / `infra:*` 权限串）与六个高频故障的处置。

### [SPI-CONTRACT.md](SPI-CONTRACT.md) — 自定义接入与匹配规则

新增来源多数情况**不需要改核心代码**：写一个 `InfrastructureConnectionProvider`
（能解析连接坐标）+ 可选 `ResourceScanner`（能枚举资源），再在 yml 里登记。
匹配规则是声明式的（命中字段 / 关键字模式 / 命中条件），写错在**启动期** fail-fast。

### [starter README](../infrastructure-spring-boot-starter/README.md) — 配置项全表与端点清单

所有 `infrastructure.*` 配置键、全部 HTTP/WS 端点、SPI 语义、以及 2.0.0 的破坏性变更。

---

## MCP 接入方

### [MCP.md](../docs/MCP.md)

`POST /mcp`（streamable-HTTP JSON-RPC）+ `GET /mcp` 发现；Bearer API-key；
按工具/动作两级权限；审计事件形状。**端点路径可用 `infrastructure.mcp.path` 改**
（宿主里已有别的 MCP 提供方时必须改，否则 Spring MVC 启动期即报路由冲突）。

> **生产写禁令**：这是硬不变量，不是配置项。环境判定用 fail-closed 白名单
> （只有 `dev`/`qa`/`uat` 算测试环境，其余一律按生产），任何写动作在生产环境
> 都会被拒绝，且拒绝理由会说明是生产原因。

---

## 贡献者与维护者

- [CONTRIBUTING.md](../CONTRIBUTING.md) — 不是格式要求，是**这个仓踩过的坑与对应约定**。
  尤其 §8「前端结构债：三类问题、九条纪律」，包括为什么「绿的守卫不算证据」。
- [AGENTS.md](../AGENTS.md) — 给 AI 助手的接入指南（新增 starter / 接入宿主两条路径）
- [GOVERNANCE.md](../GOVERNANCE.md) — 决策方式与角色
- [发布流程（初版 · 滚动更新）](releasing.md) — 单提交 / 单标签 / 单滚动 Release 与供应链发版手册
- [Release 正文](release-body.md) — 「初版（滚动更新）」的唯一发布说明事实源
- [CHANGELOG.md](../CHANGELOG.md) — 初版（滚动更新）正式变更说明

---

## 设计系统（权威）

### [DESIGN-SYSTEM.md](DESIGN-SYSTEM.md) — 精密控制面 v4、令牌体系、六条纪律

改任何视觉前先读它。它记录了**决策依据与量化标准**（字阶 7 级、读数 30px/600、
对比度 0 处不达标、已知未完成项），且由 designSystemDoc 守卫保证与实现同步。
界面效果的在线演示地址与「可以自己验的几件事」也在其中。

---

## 关于文档纪律

本仓**不保留历史文档与一次性产物**（交接材料、实施流水账、审计原始取证、按日期编号的
计划稿）。理由：这类文件只对「当时参与的人」有价值，对后来者是噪声——它们会与代码
脱节，且没人负责更新。

凡是仍然成立的知识，都已经并入上面这几份常青文档；改代码时如果产生了新结论，
写进对应常青文档，而不是新建一份带日期的记录。
