# spring-starter-integration-platform · 连接配置数据资源定位平台

> **一套可插拔的「连接 / 配置 / 资源」控制台，以 Spring Boot Starter 形式嵌进宿主。**
> 宿主引入依赖、实现一个 SecurityContext SPI，就能在自己的门户里看到全部 Nacos 连接、
> 多命名空间配置原文、库表 / Topic / 索引目录——并按来源、快照、验证状态标出处。
> 外部 AI 客户端可经 MCP 只读访问；**生产写通过 MCP 永远不可用**。

[![Release](https://img.shields.io/github/v/release/dengmeiluan/spring-starter-integration-platform?display_name=release)](https://github.com/dengmeiluan/spring-starter-integration-platform/releases)
[![CI](https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml/badge.svg)](https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-8%2B-007396?logo=openjdk&logoColor=white)](https://openjdk.java.net)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-2.7.x-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PolarDB](https://img.shields.io/badge/PolarDB-pg__search%20BM25-336791?logo=postgresql&logoColor=white)](https://www.postgresql.org)
[![MCP](https://img.shields.io/badge/MCP-streamable--HTTP-6E56CF)](docs/MCP.md)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg)](#-贡献)

**[🎪 在线演示（合成数据，点开即玩）](https://dengmeiluan.github.io/spring-starter-integration-platform/)** ——
同一份构建产物 + 浏览器内合成数据层，**不连接任何后端**，六个页面都可以直接点。

**直达**：[5 分钟接入](#-5-分钟接入) · [接入指南](docs/QUICKSTART.md) · [自定义接入与匹配规则](docs/SPI-CONTRACT.md) · [MCP 接入](docs/MCP.md) · **[质量清单（改代码前先看）](docs/QUALITY-CHECKLIST.md)** · [English](README_EN.md)

---

## ✨ 能力一页看懂

| 能力 | 具体落地 | 为什么少见 |
|---|---|---|
| **连接中心** | Nacos / PolarDB / Redis / Kafka / RocketMQ / RabbitMQ / ES / Milvus 八类连接的解析、只读验证、安全复制 | 凭据**永不展示、复制或导出**，不是把密码框藏起来，是整条链路上不存在明文 |
| **资源中心** | 九类资源的目录化定位、结构快照、跨源统一检索（PolarDB pg_search BM25 一条 SQL 出检索+筛选+排序+分页+分面） | 87 万行任意子串全形态 <200 ms；来源优先级合并时**重复资源只保留高优先级那一份** |
| **服务配置中心** | 多命名空间 Nacos 配置原文浏览 + 跨环境差异对比（只读） | 未登记命名空间与「不存在」返回**同一个错误码**——不泄露「存在但你没权限」 |
| **自定义接入** | 每来源一条声明式匹配规则（命中字段 / 关键字模式 / 命中条件），**约定优先** | 新增来源只写一个 Provider 加一个 Scanner；规则写错在**启动期** fail-fast 并列出可用值，不静默失效 |
| **MCP 工具面** | `POST /mcp`（streamable-HTTP JSON-RPC）+ `GET /mcp` 发现；Bearer API-key（fail-closed）+ 按工具/动作权限 + 审计 | **生产写是硬不变量**：环境判定用 fail-closed 白名单（未知即生产），并有真实 HTTP 端到端证据 |
| **宿主优先** | `InfrastructureSecurityContext` / `AuditLogger` / `Cache` 等 SPI，`@ConditionalOnMissingBean` 装配；缺 SPI 且未显式关闭则 fail-fast | 不是「换个 logo 的伪嵌入」，控制台共享宿主登录态、路由与权限 |
| **可验证交付** | 后端 3600+ / console 2600+ 个测试（**下限写法**：加测试不会让文档过期，同时禁止虚报——下限高于实际即为虚报）；七页**真实渲染** 42 项断言（`npm run verify:pages-render`）；**守卫自证**（破坏它就红）；原始需求 17 项逐条核对 | 不只给截图，也给「**守卫不接受什么**」的证据 |

### 六个页面实际长什么样（合成数据，非示意图）

| 页面 | 首屏读数 | 关键交互 |
|---|---|---|
| 连接中心 | 22 连接 / 9 可直接复用 / 8 生产连接 | 按环境·产品·状态六维筛选；凭据默认脱敏，「显示/复制」才现且留审计 |
| 资源中心 | 15 资源 / 258 物理成员 / 9-9 来源已扫 | 跨源统一检索；结构漂移标黄（可与实况比对） |
| 平台链接 | 9 链接 / 4 分组 / 5 含密码凭据 | 凭据加密存储、默认脱敏；「打开」直达内网平台 |
| 接入与规则 | 4 来源 / 9 命中规则 / 8 匹配字段 / P10–P40 优先级跨度 | 右侧实时给出**可复制的 yml 约定**，接入方粘贴即用 |
| 服务配置中心 | 3 命名空间 / 7 配置文件 / 3 分组 | 左栏切命名空间与分组；原文不做解释、不过滤，服务器有什么看什么 |
| MCP 工具面 | 5 工具 / 3 API key / 5 写动作 | 三个含写工具逐个标「生产写禁止」；只读工具标「只读工具」 |

## 🧭 控制台设计：微信级扁平 v3（WeChat Flat）

产品的材料是**坐标与出处**：一个 Nacos Data ID / 实例地址 / 库表名，来自哪个来源、哪一刻的快照、是否已验证。
2026-11-23 起界面按**微信级扁平**组织：白纸面 + 浅灰底盘 + 行动绿 + 圆角卡片 + 列表单元格，
而不是后台模板的仪表盘。

| 层 | 规则 |
|---|---|
| 壳层 | 208px 浅灰侧栏（≤1100 收成 72px 图标轨；≤640 换成底部标签栏），承担身份与导航 |
| 页头 | 粘性白底：20px 标题 + 13px 副题；动作在右；统计不进页头 |
| 指标 | 白底描边圆角胶囊：16px/600 值 + 11px 标签；手机横滑，不折两列 |
| 工具栏 | 填充式搜索、无边框 Select、微信分段（灰轨 + 白 thumb + 绿字） |
| 列表 | 白纸面 + 发丝行线 + 40px 表头 + 52/40px 行高；≤640 表格行变成卡片列表（名称是卡头，其余 label/value） |
| 深色 | 令牌同源翻转（`data-theme`），浮层/表单/表头全部走语义令牌，无硬编码色 |

设计**怎么验收**（不是只靠眼睛）：七面 × 3 档视口 × 亮暗 = 42 张实拍，任一张横向溢出即退出码 1；
另有对比度 15/15、可达性 240/240、对齐 0 超差、交互 18/18、尺寸抖动全稳定；
**2 秒预算 19/19**（六页 1440/390 首屏 + 详情抽屉 + MCP 工作台 + 筛选下拉，实测 9–596ms）。

```bash
cd infrastructure-spring-boot-starter/console
npm run build && npm run preview      # http://127.0.0.1:8899/index.html#/connections
APP_URL=http://127.0.0.1:8899/index.html npm run design-review
npm run design-review:sheet           # 拼成一张可整屏浏览的大图 + 每张的几何断言
```

## 🚀 5 分钟接入

```xml
<dependency>
    <groupId>io.github.dengmeiluan.infra</groupId>
    <artifactId>infrastructure-spring-boot-starter</artifactId>
    <version>3.0.0.RELEASE</version>
</dependency>
```

```java
@Component
public class HostSecurityContext implements InfrastructureSecurityContext {
    @Override public InfraUser currentUser() { /* 从宿主安全上下文取，未登录返回 null */ }
    @Override public InfraUser authenticateToken(String token) { /* 每条 WS 消息都调，必须廉价 */ }
}
```

```yaml
infrastructure:
  enabled: true
  sources:
    - sourceKey: nacos-qa
      providerType: NACOS
      environment: qa
```

放行 `/infrastructure-console/**` 与 `/ws/infrastructure`，并把 **13 个** `infra:*` 权限串纳入角色授权
（只看连接中心的**最小集是 4 个**；13 个是完整集——少授不会报错，只会让对应页面变成「无权限」死页）。

> 完整步骤（含三个前置条件与六个高频故障处置）见 **[docs/QUICKSTART.md](docs/QUICKSTART.md)**。

## 📦 starter 索引

| 目录 | 坐标 | 状态 |
|---|---|---|
| [infrastructure-spring-boot-starter](infrastructure-spring-boot-starter/) | `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:3.0.0.RELEASE` | 在用 |

**结构约定：并列目录、互不引用。** 仓根没有 Maven pom，每个 starter 一个顶层目录、
各自的 pom 直接继承 `org.springframework.boot:spring-boot-starter-parent`（**从 Maven Central 解析**）。
改一个 starter 不会波及其他。发布通道默认指向团队 nexus，可用 `-Ddeploy.repository.*` 改到任意私服。

<details>
<summary><b>版本沿革</b>（点开看每一版解决了什么真实故障）</summary>

| 版本 | 关键变更 |
|---|---|
| 1.0.5 | 资源定位详情：DDL / Topic 配置 / ES Mapping |
| 1.0.6–1.0.9 | 定义端点全域码分层 + `definitionKind` 能力位 + 详情可读性 |
| 1.0.10 | 位置卡紧凑/折叠 + `parentPath` 过滤（库导航环） |
| 1.0.11–1.0.14 | 操作布局大厂化：zhCN locale、筛选区一行化、扫描表撑满、空态叙事合入表格空位 |
| 1.0.15 | 表→同库表一步筛选 + 位置级「查找连接」 |
| 1.0.17 | 存储底座强制 PG（MySQL→PG 迁移，87 万行任意子串 <200ms） |
| **2.0.0** | **检索底座强制 PolarDB pg_search BM25**——破坏性变更：启动探针 fail-fast、连接 list API 服务端分页新契约、六维筛选不下推（`warnings` 声明）。升级前置：DBA 执行 `CREATE EXTENSION pg_search` |
| 2.0.2 | V7 源注册表权限下推（根治冷启动 8.6s 超 `statement_timeout`）+ starter 专用 PG 事务管理器（历史 `@Transactional` 落宿主 MySQL 管理器致 PG autocommit） |
| 2.0.3 | **勿用**：suggest 的 `foreach close` 属性误渲染致 SQL 非法、所有建议请求 500——mock 单测未拦截 XML 渲染层缺陷 |
| 2.0.4 | 连接韧性（共享 PG 杀长连接：`maxLifetime` 30→10min）+ suggest 分词修复 + MyBatis `BoundSql` 渲染级契约测试 |
| 2.0.5 | 快照发布事务修正（发布链路绑宿主 `@Primary` 管理器致 PG autocommit，投影重写被打断无法回滚） |
| 2.0.99 | 包名/坐标开源化 + 父 POM 改公共坐标 + 服务配置中心 + MCP 生产写禁令 |
| **2.0.100** | **当前版本**：打包不再混入历代 console 产物（已发布 jar 曾白占 0.75MB 死文件）+ 宿主机模式去冲突（bean 全量命名空间化、MCP 端点路径可配置）+ 测试与 CI 提速 |

</details>

## ❓ FAQ

### 启动就报 `缺少 SPI 实现 Bean：InfrastructureSecurityContext`

这是**有意的 fail-fast**，不是 bug。报文即修法，两条路：
实现那个 SPI（见 [QUICKSTART](docs/QUICKSTART.md)），或显式置 `infrastructure.enabled=false`
（整个 starter 不装配：无端点、无迁移、无守卫）。

为什么这样设计：不这样的话，端点会上线而鉴权悬空。

### 端点全是 404，日志却没有任何报错

两个常见原因：
1. `infrastructure.enabled` 被**显式**置了 `false` —— 未配置时端点是照常装配的；
2. 宿主 Security 没放行 `/infrastructure-console/**` 与 `/ws/infrastructure`。

### 端点返回 200，但界面说「功能未启用」

白名单 fail-closed：`regions` / `instances` 为空时业务侧拒绝服务。
按配置表把白名单填上——这是设计，不是故障。

### 启动失败，提示 pg_search 扩展缺失

检索底座强制 PolarDB `pg_search` BM25（1.0.17 之前用 LIKE，87 万行慢到不可用）。
让 DBA 执行一次 `CREATE EXTENSION pg_search;`。
Flyway V31 会为配置内容索引尝试创建 `pg_trgm`；若部署账号无创建扩展权限，需让 DBA 执行
`CREATE EXTENSION pg_trgm;` 后重跑迁移。

### 导出确认 token 偶发「无效 / 过期」

多实例部署时用了默认的进程内 `InfrastructureCache`。实现一个接共享存储（如 Redis）的版本即可。

### console 页面 404，但 jar 里明明有产物

宿主 Security 拦了静态路径，或 context-path 下地址拼错。
正确地址是 `{ctx}/infrastructure-console/index.html#/...`。

### 审计表没有记录

宿主没实现 `InfrastructureAuditLogger`，走了默认 no-op。启动期有 WARN 提示。
生产宿主**应当**实现——no-op 意味着凭据访问没有留痕。

### 能不能关掉「生产写禁令」？

不能。它是硬不变量，不是配置项——没有任何开关能让 MCP 在生产环境执行写动作。
环境判定用 fail-closed 白名单（只有 `dev` / `qa` / `uat` / `test` / `testing` / `sit` 算测试，**其余一律按生产**）。

### 我不想用内置控制台，只想要后端能力

可以。控制台是打进 jar 的静态资源，不引用就不影响任何后端能力。
按 [SPI-CONTRACT](docs/SPI-CONTRACT.md) 直接调 API 或走 MCP。

---

## 🛠 构建

```bash
cd infrastructure-spring-boot-starter
mvn -o clean test                      # 后端（3600+ 个测试，surefire 并行）
mvn clean package                      # 完整构建（含前端产物）
cd console && npm test   # 控制台契约（2600+ 个，Node ≥ 22.6）
cd ../mcp && node --test tests/toolContract.test.mjs   # MCP 工具 parity
```

**推送前先跑一遍 CI 预演**（把 `.github/workflows/ci.yml` 的 8 个 job 在本机逐条跑一遍——
CI 在 Ubuntu 上，本机是 Windows，「本机能过」不等于「CI 能过」）：

```bash
cd infrastructure-spring-boot-starter/console
npm run preflight:ci          # 全部 7 项，含 backend（慢）
npm run preflight:ci:fast     # 跳过 backend，只查 console/mcp/jar/产物卫生
```

> **仓根不能跑 `mvn`** —— 这里没有聚合 pom，是有意设计（见 [CONTRIBUTING.md](CONTRIBUTING.md)）。

## 📚 目录

**完整文档索引见 [docs/README.md](docs/README.md)**（按「你是谁」分流：接入方 / MCP 使用方 / 贡献者）。

- `_template/` — 新 starter 的拷贝源，**不参与构建**
- `docs/README.md` — 文档索引（不知道从哪读起就看这个）
- `docs/QUICKSTART.md` — 接入方从零到可用
- `docs/SPI-CONTRACT.md` — 自定义接入与匹配规则契约
- `docs/` — 常青文档（架构 / 设计系统 / SPI 契约 / 验收），**不保留历史稿**
- `.github/ISSUE_TEMPLATE/` — 提问入口

## 🤝 贡献

欢迎报告问题、提建议、改文档、写测试、加来源接入。
动手前请读 [CONTRIBUTING.md](CONTRIBUTING.md)——那里不是「格式要求」，
而是**这个仓踩过的坑与对应约定**。贡献者名单见 [CONTRIBUTORS.md](CONTRIBUTORS.md)。

特别值得先读的三条：
1. **仓根没有 Maven pom 是有意的**，请 `cd <starter>` 再跑，不要建聚合 pom；
2. **库 jar 必须关掉 repackage**，否则宿主引入后一个类都找不到；
3. **[CONTRIBUTING §8「前端结构债：三类问题、九条纪律」](CONTRIBUTING.md#8-前端结构债三类问题九条纪律)** ——
   本仓最贵的一类 bug 怎么产生的，以及为什么「绿的守卫不算证据」。

## 📄 License

[Apache-2.0](LICENSE)
