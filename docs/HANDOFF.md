# spring-starter-integration-platform · 项目交割文档

> 面向后续接手本仓的开发者 / AI agent。读完应能：理解仓治理铁律（为什么不能建仓根 pom）、
> 独立改任一 starter 并发版、知道当前状态与未决事项。人读概览见 [README.md](../README.md)，
> 约定条文见 [CONTRIBUTING.md](../CONTRIBUTING.md)。

## 1. 仓全景

Spring Boot Starter 的统一落脚点。**并列目录、互不引用**——每个 starter 一个顶层目录，
pom 直接继承 `org.springframework.boot:spring-boot-starter-parent:2.7.18`（relativePath 留空，
**从 Maven Central 解析**；2026-11-13 开源化后依赖解析不经过任何私有仓库）。

| 顶层目录 | 角色 | 当前版本 |
|---|---|---|
| `infrastructure-spring-boot-starter/` | 基础设施连接中心 + 资源目录 + 服务配置中心 + 内嵌 React console + MCP 外部接入 | **2.0.99.RELEASE** |
| `infrastructure-demo-host/` | 可运行的最小宿主示例（零接线启动 + MCP 真实 HTTP 冒烟） | 1.0.0.RELEASE |
| `_template/` | 新 starter 的**拷贝源**（不是父 pom，不被任何 pom 引用） | — |
| `docs/` | superpowers（specs+plans 双轨）/ ux-audit（UX 回归基线）/ SPI-CONTRACT / 本文档 | — |
| `infra-w3-audit/` | infrastructure 线的 Playwright 取证与审计产物（未跟踪） | — |

> 2026-11-13 校正：本文此前的目录表列了一个 **`es-rebuild-spring-boot-starter/`**，但它
> **不在本仓**（ES 重建 starter 在独立仓）。交割文档列了不存在的目录，接手人会先去翻一个
> 翻不到的路径——这是最容易让新人心态崩掉的一类错。表已按实际目录重写。

**宿主**：quotehub（`D:\idea_project\quotehub`，独立仓）——pom 引用本仓 starter。

## 2. 仓治理铁律（违反即事故，AGENTS.md/CONTRIBUTING.md 为完整条文）

1. **仓根没有 pom 是有意设计**——所有 mvn 命令必须 `cd <starter-目录>` 再跑。**禁止**建仓根聚合 pom/共享 BOM。
2. **库 jar 必须 `spring-boot-maven-plugin` `<skip>true</skip>`**——被 repackage 会变成 fat jar，宿主引入后一个类都找不到。发版核字节：`BOOT-INF/` 条目数必须 = **0**（CI `jar-contract` job 也会拦）。
3. **版本形态 `x.y.z.RELEASE`**；发布目标默认内部 nexus thirdparty，参数化为 `deploy.repository.*`，`-D` 可覆盖到 GitHub Packages。**依赖解析与发布通道是两件事**：`<repositories>` 不声明私有仓库。
4. **宿主必带栈一律 `provided`**——版本决定权交回宿主；compile 声明会被 Maven 就近原则静默裁决、运行时炸。
5. **本地 Maven 仓以 `~/.m2/settings.xml` 的 `<localRepository>` 为准**（别假设 `~/.m2/repository`）。
6. **测试依赖版本交父 POM 仲裁**；刻意钉住的才写 version（`junit` 4.13.2、`h2.version` 1.4.200），并在 pom 注释写明为什么钉。
7. **`_template/` 拷贝改造后必须同步 `spring.factories` 全限定类名**。
8. `.ps1` 脚本必须 CRLF（仓根 .gitattributes 已钉）；commit message 中文用 node 写临时文件防 PS5.1 乱码。
9. **用 JUnit 4 写测试必须显式引 `junit-vintage-engine`**——Boot 2.4+ 的 starter-test 不再带它，漏了会**静默不执行**（测试数变少而全绿）。

## 3. infrastructure-spring-boot-starter（当前唯一在用 starter）

**能力**：
- **连接中心**：多 provider 连接管理（Nacos 解析注册 / 自建 RocketMQ 集群登记）、只读探活与诊断、凭据受控 reveal/copy、批量导出；长任务走 WebSocket 进度推送。
- **资源中心**：多源目录（阿里云盘点 / Nacos 目录源 / 自建集群）、BM25 检索与 suggest / 详情 / 表元数据 / 云控制台跳转；生产环境默认停用，由 `resource-catalog.production-*` 闸门显式开放。
- **服务配置中心**：多命名空间 Nacos 配置文件浏览与原文直通 + 跨环境并排对比（与连接中心的分工：那边把配置**解析**成连接，这边**直通原文**）。
- **接入与规则**：来源目录 / 匹配规则（可编辑面产出 yml）/ 契约骨架 / 接入四步。
- **MCP 外部接入**：`POST /mcp`（JSON-RPC）、API-key Bearer、按工具/动作权限、审计；**生产写是硬不变量**（读全部放行，写永不出生产，见 `docs/MCP.md §4.1`）。

**测试规模**：后端 **3426**（surefire）/ console **932**（node:test）/ MCP parity 4。
**宿主接入**：quotehub pom 引用 `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:2.0.99.RELEASE`；
接入指南见 [starter AGENTS.md](../infrastructure-spring-boot-starter/AGENTS.md)（视角是「怎么用 starter」）。

**设计文档**：
- 坐标台设计（当前视觉体系）：`docs/superpowers/specs/2026-11-13-console-coordinate-desk-design.md`
- 扁平化重建 + MCP + 开源工程化：`docs/superpowers/specs/2026-11-12-infra-flat-rebuild-mcp-opensource-design.md`
- 实施状态与逐轮取证：`docs/superpowers/STATE-2026-11-12-infra-flat-mcp.md`（**接手先读这个**）
- 多源契约：`docs/SPI-CONTRACT.md`

## 4. 开源化的三条边界（2026-11-13）

| 事项 | 状态 |
|---|---|
| 「clone 即构建」 | ✅ 依赖全部来自 Maven Central；`mvn -o clean test` 通过 |
| 内部发布通道 | ✅ 保留（默认 nexus thirdparty，`-Ddeploy.repository.*` 可改） |
| 公开推送远端 | ❌ 仍需用户明确授权（本仓 origin 仍是内部 git） |

包名/坐标：`io.github.dengmeiluan.*`（原 `com.innodealing.*` 已全量替换，jar 内残留为 0）。
注意 `quotehub.innodealing.com` 这类**主机名**与 `mysql_innodealing_conn.properties` 这类
**业务标识**刻意未改——换的是身份，不是把所有字符串抹掉。

## 5. 未决事项

| # | 事项 | 说明 |
|---|---|---|
| 1 | 连接页 4k 行组件深拆 | 列渲染器与 hooks 已部分下沉，编排逻辑仍在页面里 |
| 2 | 控制台 MCP 面板 | 目前只能从文档与 `infra_session` 工具自检 |
| 3 | 规则编辑面只产出 yml | 与「控制台不写入来源配置」的硬约定一致，是设计取舍；若改成可写需先改约定 |
| 4 | 取证器盲区 | `design-review` 量的是 `documentElement.scrollWidth`，看不见「内部元素撑出、父级 overflow 兜住」这一类溢出（本轮 390 缺陷就是靠看图发现的） |
