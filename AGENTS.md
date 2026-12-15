# AGENTS.md — spring-starter-integration-platform AI 接入指南

> 本文面向 AI coding 助手：当用户要求「在本仓新增一个 starter」「把某个组件抽成 starter」
> 时，按本文流程执行。约定的**完整条文与踩坑原因**见 [CONTRIBUTING.md](./CONTRIBUTING.md)，
> 本文只讲**工作流与自检**，不重复条文。人读概览见 [README.md](./README.md)。

> **动手改代码前先看 [质量清单](docs/QUALITY-CHECKLIST.md)**：那里把「改界面该跑哪几条命令」
> 「发布有哪三道闸门」「出事后先看什么」压成了六组表格，每项都指向真实存在的守卫或脚本。
## ⚠ 开工前必须知道的两件事

**① 仓根没有 Maven pom，在仓根跑 `mvn` 一定失败** —— 这是**有意设计**，不是缺失。

本仓结构是「并列目录、互不引用」：每个 starter 一个顶层目录、各自的 pom 直接继承
`org.springframework.boot:spring-boot-starter-parent`（`relativePath` 留空，从 Maven Central
解析）。改一个 starter 不会波及其他，也不存在需要同步升级的聚合父 pom。
依赖全部来自公共仓库，clone 即可构建——**这条是开源化的硬要求，别把私有仓库加回去**。

所以所有 Maven 命令都必须先 `cd` 进具体 starter 目录：

```bash
cd <starter-目录> && mvn -o clean test
```

**不要**"顺手"建仓根聚合 pom 或共享 BOM 来"方便一次构建全部" —— 那会把互不引用的
解耦结构变成一处改动波及全仓，是本仓刻意放弃的便利。

**② `_template/` 是拷贝源，不是父 pom** —— 它不被任何 pom 以 `<parent>` 或 `<module>`
引用。新增 starter 就是把它整个拷出来改名，拷完两者再无关系。改 `_template/` 不会影响
任何已存在的 starter。

## 你的任务是什么

在本仓新增一个 starter。产出物固定为一件：

1. 一个 `<name>-spring-boot-starter/` 顶层目录（目录名 = artifactId）

**不改动**任何已存在的 starter，**不建**仓根 pom，**不修改** `_template/`（除非用户明确
要求改进模板本身）。

## 前置侦察（写代码前必须先做）

| # | 要查明的事实 | 怎么查 | 决定什么 |
|---|---|---|---|
| 1 | 目标仓库上是否已有同名构件 | 问用户，或查本地仓 `io/github/dengmeiluan/` 下有无同名目录 | 是否撞名、起始版本号该是多少 |
| 2 | 平台构建基线 | 看任一已存在 starter 的 pom `<parent>` 段（Java 21 / `spring-boot-starter-parent:3.4.13`） | 新 starter 的 JDK 与 parent 版本 |
| 3 | **宿主可能自带哪些技术栈** | 问用户这个 starter 要接入什么样的项目 | 哪些依赖必须用 `provided`（见 CONTRIBUTING 约定 6） |
| 4 | 本地 Maven 仓的真实位置 | `mvn -o help:evaluate -Dexpression=settings.localRepository -DforceStdout` | 核字节时别翻错目录（`~/.m2/repository` 可能是过期残留） |

第 3 项最容易漏。判据是：**宿主几乎必然自带的栈**（ES、Kafka 等）一律 `provided`，把版本
决定权交回宿主。若 starter 用 `compile` 声明，两套版本会被 Maven 就近原则**静默**裁决，
错配只在运行时特定路径炸。

## 拷贝改造

拷 `_template/` 改名后的 6 步改造清单见 [`_template/README.md`](./_template/README.md)，
按它逐步做，不在此重复。

## 契约硬约束（违反即事故）

7 条完整条文见 [CONTRIBUTING.md](./CONTRIBUTING.md)。其中两条最致命，单独点名：

**① `spring-boot-maven-plugin` 必须配 `<skip>true</skip>`**
`spring-boot-starter-parent` **不会**自动绑 `repackage`，所以默认已经是对的；显式写
`skip=true` 是**防呆**：将来有人把父 POM 换成会绑 repackage 的 BOM（内部 BOM、公司统一
父 POM 都很常见），这条兜底还在。库 jar 一旦被 repackage，类会被塞进
`BOOT-INF/classes/`，变成可执行 fat jar —— 宿主 `<dependency>` 引入后**一个类都找不到**。
`_template/pom.xml` 里已有这段，**不要删**。

**② 版本形态必须 `x.y.z.RELEASE`**
本仓历史版本形态。发布目标由 `deploy.repository.id`、`deploy.repository.name`、
`deploy.repository.url` 配置，默认 GitHub Packages，可用 `-Ddeploy.repository.*` 覆盖到其他 Maven 仓库。
`release`/`snapshot` 两个 repository 同 url 是有意的（release-only 仓库拒收 SNAPSHOT，与其莫名 400 不如写清楚）。
注意**依赖解析不走发布仓库**：`<repositories>` 不声明发布仓库，依赖从 Maven Central 解析。

## 自检与验证（写完必做）

按顺序做，每步通过再进下一步：

**1. 构建通过**

```bash
cd <starter-目录> && mvn -o clean package
```

期望 `BUILD SUCCESS`。若因父 pom 未在本地仓而失败，去掉 `-o` 重跑一次（联网拉父 pom）。

**2. 核字节：确认不是 fat jar**

```bash
unzip -l target/<artifactId>-<version>.jar | grep -c "BOOT-INF/"
```

期望 **`0`**。非 0 说明约定 ① 失效（`skip=true` 没生效或被删），该 jar 无法被宿主依赖 ——
这是本仓最该守住的一条，务必实跑而非目测 pom。

**3. 确认你写的类真在 jar 里**

```bash
unzip -l target/<artifactId>-<version>.jar | grep <你写的类名>
```

**4. README 索引表加一行**

仓根 [README.md](./README.md) 的「starter 索引」表格新增一行：目录 / 坐标 / 用途 / 状态。
漏了这步，下一个人（和下一个 AI）不知道这个 starter 存在。

## 常见错误（AI 高频踩坑）

| 错误 | 后果 | 正确做法 |
|---|---|---|
| 在仓根跑 `mvn` | 必失败（无 pom），然后误以为仓库坏了、去"修" | `cd` 进 starter 目录再跑 |
| 建仓根聚合 pom / 共享 BOM | 破坏「互不引用」，一处改动波及全仓 | 不建。这是刻意放弃的便利 |
| 删掉 `spring-boot-maven-plugin` 的 `skip` | 打出 fat jar，宿主引入后一个类都找不到 | 保留；自检第 2 步会抓到 |
| 版本用 `SNAPSHOT` 或纯 `1.0.0` | 与既有版本形态不一致，release-only 仓库也会拒收 SNAPSHOT | `x.y.z.RELEASE` |
| 测试依赖给 `spring-boot-test` / `assertj-core` / `h2` 写死 version | 与 BOM 冲突、版本漂移 | 版本交给父 POM 仲裁；只有刻意钉住的才写 version（`junit` 4.13.2、`h2.version` 1.4.200），并在 pom 注释写明为什么钉 |
| 用 JUnit 4 写测试却不引 `junit-vintage-engine` | Boot 2.4+ 的 starter-test 不再带 vintage，JUnit 4 测试**静默不执行**，测试数变少而全绿 | 显式引 vintage（版本交 BOM）；改测试框架后先数测试数 |
| 用 `~/.m2/repository` 核字节 | 常是过期残留，会误判「字节没更新」 | 以 `settings.localRepository` 为准 |
| 新增 `.ps1` 脚本用 LF 换行 | PS5.1 读「无 BOM + LF + 含中文」会吞换行，变量**静默为空**、脚本不报错地跑错 | 仓根 `.gitattributes` 已有 `*.ps1 text eol=crlf`，别改它 |
| 忘了改 `AutoConfiguration.imports` 里的全限定类名 | 自动配置不生效，宿主引入后什么都没发生 | 拷贝改造第 4 步；改包名/类名后必须同步 |
| 提交截图/日志/压缩包/凭据文件 | pre-commit 钩子直接拦截提交 | 图片产物不入库（设计稿用 HTML）；放行须先在 `.gitignore` 加 `!` 负模式；新 clone 记得 `git config core.hooksPath .githooks` |

## 发布

```bash
cd <starter-目录> && mvn clean deploy
```

自带全量测试。发布前确认自检 4 步全过 —— 尤其核字节，`BOOT-INF` 非 0 的 jar 传上去
会让所有接入方踩坑。

## 更多

- 完整约定条文与每条的踩坑原因：[CONTRIBUTING.md](./CONTRIBUTING.md)
- 仓库结构与 starter 索引：[README.md](./README.md)
- 已有 starter 的接入指南：各 starter 目录下的 `README.md` / `AGENTS.md`
  （例：`infrastructure-spring-boot-starter/AGENTS.md` 是接入方视角的 AI 指南，
  与本文视角不同 —— 本文讲「怎么加 starter」，它讲「怎么用那个 starter」）
- 设计结论与约定：`docs/DESIGN-SYSTEM.md`、`CONTRIBUTING.md`
