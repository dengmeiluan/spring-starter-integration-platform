# starter 平台化:es-rebuild-starter 迁出业务仓 设计

> 把 `es-rebuild-spring-boot-starter` 从业务仓 `onshore-bond-basic` 迁到独立 git 项目
> `D:\idea_project\spring-starter-integration-platform`,并为后续多个 starter 建立可扩展的管理结构。

## 背景

`es-rebuild-spring-boot-starter` 目前作为一个目录嵌在业务仓 `onshore-bond-basic` 内。它已经是**构建独立**的——不是业务仓的 Maven 子模块(根 pom 无 `<modules>`),父 pom 为 `com.innodealing:dm-boot-parent:1.0.5` 且 `relativePath` 为空(从仓库解析),可原地 `mvn clean deploy`(2.2.7 即如此发布)。业务仓通过 nexus 拉 jar 消费它。

嵌在业务仓的代价:starter 的演进被业务仓的分支/发版节奏绑住,且团队已有多个 starter 构件(`ftp-spring-boot-starter`、`hermes-kafka-spring-boot-starter`、`kafka-extension-spring-boot-starter`、`dm-notify-starter`、`netty-websocket-spring-boot-starter`)散落各处,缺一个统一落脚点。

目标仓 `spring-starter-integration-platform` 已建(GitLab:`git.innodealing.cn/dengmeiluan/spring-starter-integration-platform`),当前仅 `Initial commit` + 默认模板 README。

## 五个已确认决策

1. **不带 git 历史** —— 226 个触及该目录的提交不迁移,新仓单一首提。历史仍可回业务仓查。
2. **并列目录、互不引用** —— 仓根**无** Maven pom;每个 starter 一个顶层目录,各自 pom 直接继承 `dm-boot-parent`。与 es-rebuild 现有形态完全一致,零改造。
3. **发布坐标不变** —— 仍为 `com.innodealing.es:es-rebuild-spring-boot-starter:2.2.7.RELEASE`。改坐标会逼 basic + quotehub 改 pom 重发,无收益。
4. **迁完删业务仓旧目录** —— 单一真源,避免两头改出分叉。
5. **e2e 挑 starter 相关的搬** —— 65 个跟踪脚本中 62 个是 starter/console 验证脚本,搬走;3 个纯业务脚本留下。

## 目标仓结构

```
spring-starter-integration-platform/
├── README.md                      # 仓库索引:每个 starter 一行(名字/坐标/用途/状态)
├── CONTRIBUTING.md                # 新增 starter 的硬约定
├── .gitignore                     # 见下「新仓 .gitignore 要点」
├── _template/                     # 新 starter 拷贝源(不参与构建、不被任何 pom 引用)
│   ├── pom.xml
│   ├── README.md
│   └── src/main/
│       ├── java/                  # 最小 AutoConfiguration 样板
│       └── resources/META-INF/spring.factories
├── docs/superpowers/specs/        # 设计文档(纳入 git 跟踪)
└── es-rebuild-spring-boot-starter/
    ├── pom.xml  README.md  AGENTS.md
    ├── console/                   # Vue3 前端(vite,823 单测)
    ├── src/                       # Java(425 后端测试)
    └── .e2e/                      # 62 个 playwright 验证脚本
```

`_template/` 是**拷贝源**而非父 pom——不违反「互不引用」。新增 starter = 拷 `_template/` 改名。

### 新仓 .gitignore 要点

从业务仓两次踩坑反推,新仓 `.gitignore` 必须包含:

- `target/`、`**/target/` —— Maven 产物
- `node_modules/` —— **业务仓曾因缺此条,通配 `git add` 把 `node_modules/.vite/vitest/**/results.json` 漏入库**
- `*/src/main/resources/static/console/` —— console 前端构建产物不入库(同事只从 nexus 拉 jar)
- `.e2e/*.png`、`.e2e/*.json`、`.e2e/*.txt` —— 验证截图与中间产物;`.e2e/*.js` 必须入库
- **不忽略 `docs/`** —— 业务仓 `.gitignore` 有 `docs/` 规则导致 specs/plans 从未入库;新仓要让设计文档跟代码同仓

## 搬什么、留什么

| 资产 | 处置 |
|---|---|
| `es-rebuild-spring-boot-starter/`(pom/src/console/README/AGENTS.md) | 整体搬入,坐标不变 |
| `.e2e/` 62 个 starter/console 脚本 | 搬入 `es-rebuild-spring-boot-starter/.e2e/` |
| `.e2e/r76-patch-delegate.js`、`.e2e/r93-drill-probe.js`、`.e2e/r93-lock-race.sh` | 留业务仓(纯业务验证) |

**e2e 划分口径**(确定规则,免实现时再判断):`git ls-files .e2e` 的 65 个跟踪文件中,**除上表点名的 3 个之外全部搬走**。该 3 个是用硬特征(`5174`、`es-rebuild`、`desired-state`、`adhoc`、`configLab`、`relevance`、`/console/`、`es-console`)扫描后唯一不命中的。未跟踪的 `.e2e/*.png|*.json|*.txt` 产物不搬(本就不入库)。

**已知风险**:脚本从业务仓根 `.e2e/` 移到 `es-rebuild-spring-boot-starter/.e2e/`,层级变化会打断脚本内的相对路径引用(如指向 `console/` 或截图输出路径)。实现时须逐个检查含相对路径的脚本并修正,且至少实跑 `r104-adhoc-fixes.js` 验证仍可用。
| 业务仓 `docs/superpowers/` 的 starter specs/plans | 拷入新仓 `docs/superpowers/` 并**纳入 git 跟踪**(业务仓因 `docs/` 被 ignore 而未跟踪;设计文档应与代码同仓) |
| 业务仓根 `.gitignore` 第 64-68 行 starter 专属规则 | 删除 |
| 业务仓 `es-rebuild-spring-boot-starter/` 目录 | 删除 |

**安全依据**:业务仓经 nexus 拉 `2.2.7.RELEASE` jar 消费 starter,starter 不在其 `<modules>` 内,故删除源码目录不影响 basic 构建。

新仓首提信息:`init: 迁入 es-rebuild-spring-boot-starter 2.2.7(自 onshore-bond-basic)`。

## CONTRIBUTING.md 的硬约定

全部来自 es-rebuild 已交学费的经验,写死以免下一个 starter 重踩:

1. **目录名 = artifactId**,坐标 `com.innodealing.*`。
2. **必须** 配 `spring-boot-maven-plugin` 的 `<skip>true</skip>`。`dm-boot-parent` 在 `<build><plugins>` 直接绑定了 `repackage` goal,库 jar 被 repackage 会把类塞进 `BOOT-INF/classes/`,变成不可被依赖的可执行 fat jar。
3. **版本形态必须 `x.y.z.RELEASE`**。nexus thirdparty 按 release 校验,推 SNAPSHOT 一律 400。pom 内覆盖一份 `distributionManagement`,把 `snapshotRepository` 也指向 thirdparty。
4. **测试依赖**:`junit 4.13.2` 写 version;`spring-boot-test`、`assertj-core`、`h2` 不写 version(由 `dm-boot-parent` BOM 仲裁)。
5. **编码**:显式声明 `project.build.sourceEncoding=UTF-8`(javac 默认 GBK)。
6. **宿主零依赖假设**:凡宿主可能自带的栈(ES、Kafka 等)一律 `provided`,把版本决定权交回宿主,避免两套版本被 Maven 就近原则静默裁决。
7. **自动配置注册**:用 `META-INF/spring.factories`(Boot 2.3/2.7 通吃,不用 2.7+ 专有的 `AutoConfiguration.imports`)。

`_template/pom.xml` 是上述 1-7 全部落地的最小可运行骨架。

## 验证

1. 新仓 `mvn -o clean test` —— 后端 425 passed。
2. 新仓 `cd console && npx vitest run` —— 前端 823 passed;`npx vue-tsc --noEmit -p tsconfig.json` —— 0 错。
3. 新仓 `mvn clean package`(**不跑 deploy**)—— 验证构建链完整(vite 构建 + antrun 产物校验)。2.2.7 已在 nexus,重复 deploy 会覆盖已发布制品。
4. 业务仓删目录后 `mvn -o compile` 通过 —— 证明仅靠 nexus jar 即可构建。

## 非目标

- 不迁移其他 starter(`netty-websocket-spring-boot-starter` 等)。本次只立结构 + 迁入首个,后续 starter 按 `CONTRIBUTING.md` 自行入驻。
- 不改 starter 代码逻辑、不改坐标、不发新版本。
- 不建仓根聚合 pom / 共享 BOM(已决策「互不引用」)。
- 不动业务仓 basic 与 quotehub 对 starter 的依赖声明(仍是 2.2.7.RELEASE)。
