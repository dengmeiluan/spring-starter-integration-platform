# starter 平台化迁移 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 `es-rebuild-spring-boot-starter` 从业务仓 `onshore-bond-basic` 迁到独立 git 仓 `D:\idea_project\spring-starter-integration-platform`,并立起可容纳后续多个 starter 的管理结构。

**Architecture:** 新仓采用「并列目录、互不引用」——仓根**无** Maven pom,每个 starter 一个顶层目录、各自 pom 直接继承 `com.innodealing:dm-boot-parent:1.0.5`(`relativePath` 空,从仓库解析)。`_template/` 是新 starter 的**拷贝源**而非父 pom。starter 本身零改造迁入(坐标不变),业务仓改为纯 nexus 消费者。

**Tech Stack:** Maven 3(dm-boot-parent BOM)、Java 8、Spring Boot 2.3.12、Vue 3 + Vite + Vitest(console 前端)、Playwright(e2e)、Git Bash on Windows。

## Global Constraints

- **不带 git 历史**:226 个触及 starter 的提交不迁移,新仓单一首提 `init: 迁入 es-rebuild-spring-boot-starter 2.2.7(自 onshore-bond-basic)`。
- **并列目录、互不引用**:仓根不放 Maven pom;`_template/` 不被任何 pom 以 parent/module 引用。
- **发布坐标不变**:`com.innodealing.es:es-rebuild-spring-boot-starter:2.2.7.RELEASE`。
- **禁跑 `mvn deploy`**:2.2.7 已在 nexus,重复 deploy 会覆盖已发布制品。构建链验证只用 `mvn clean package`。
- **不改 starter 代码逻辑、不改坐标、不发新版本**。
- **业务仓 `mvn` 不加 `clean`**:`target/bond-basic-0.0.1-SNAPSHOT.jar` 被运行中的 8080 实例(PID 41756)占用,`clean` 必失败。验证用 `mvn -o compile`。
- 后端测试依赖只允许 `spring-boot-test` + `assertj-core` + `h2`(均不写 version,由 BOM 仲裁)+ `junit 4.13.2`(写 version)。
- 新仓 `.gitignore` 必须含 `node_modules/`(业务仓曾因缺此条把 vitest 缓存漏入库),且**不得**忽略 `docs/`。
- git commit 一律带 pathspec;`docs/` 若被 ignore 需 `git add -f`。
- **不自动 push**:推送 GitLab 需用户确认(Task 4 Step 6)。

## File Structure

新仓 `D:\idea_project\spring-starter-integration-platform\`:

- `README.md` — 仓库索引(每个 starter 一行:名字/坐标/用途/状态)。**替换** GitLab 默认模板 README。
- `CONTRIBUTING.md` — 新增 starter 的 7 条硬约定。
- `.gitignore` — 统一忽略规则。
- `_template/pom.xml` + `_template/README.md` + `_template/src/main/java/io/github/dengmeiluan/example/ExampleAutoConfiguration.java` + `_template/src/main/resources/META-INF/spring.factories` — 最小可运行骨架(拷贝源)。
- `docs/superpowers/specs/` + `docs/superpowers/plans/` — 设计文档,纳入 git 跟踪。
- `es-rebuild-spring-boot-starter/` — 迁入的 starter(pom/src/console/README/AGENTS.md/.e2e)。

业务仓 `D:\basic-analysis\onshore-bond-basic\`:

- 删除 `es-rebuild-spring-boot-starter/` 整个目录。
- 修改 `.gitignore`:删第 65-68 行 starter 专属规则(console 产物 + audit-report.md)。
- `.e2e/` 只保留 `r76-patch-delegate.js`、`r93-drill-probe.js`、`r93-lock-race.sh`。

---

## Task 1: 新仓骨架(约定 + 模板 + 忽略规则)

**Files:**
- Create: `D:\idea_project\spring-starter-integration-platform\.gitignore`
- Create: `D:\idea_project\spring-starter-integration-platform\CONTRIBUTING.md`
- Modify: `D:\idea_project\spring-starter-integration-platform\README.md`(整体替换 GitLab 默认模板)
- Create: `D:\idea_project\spring-starter-integration-platform\_template\pom.xml`
- Create: `D:\idea_project\spring-starter-integration-platform\_template\README.md`
- Create: `D:\idea_project\spring-starter-integration-platform\_template\src\main\java\com\innodealing\example\ExampleAutoConfiguration.java`
- Create: `D:\idea_project\spring-starter-integration-platform\_template\src\main\resources\META-INF\spring.factories`

**Interfaces:**
- Produces: `_template/` 骨架,后续 starter 拷它改名即用。`CONTRIBUTING.md` 的 7 条约定是 Task 2 迁入 starter 时的对照基准。

- [ ] **Step 1: 写 `.gitignore`**

```gitignore
### Maven 产物 ###
target/
**/target/

### 依赖缓存:禁入库。业务仓曾因缺此条,通配 git add 把
### node_modules/.vite/vitest/**/results.json 漏入库,每跑一次测试就制造脏 diff ###
node_modules/

### console 前端构建产物不入库:同事只从 nexus 拉 jar,产物由构建链(vite build)本地生成;
### 打包时由各 starter pom 的 antrun 校验 index.html 存在,防止打出无控制台 UI 的空 jar ###
*/src/main/resources/static/console/

### e2e 验证的截图与中间产物不入库;脚本(*.js / *.sh)必须入库 ###
*/.e2e/*.png
*/.e2e/*.json
*/.e2e/*.txt

### IDE ###
.idea/
*.iml
.vscode/

### 注意:此处刻意不写 docs/ —— 业务仓 .gitignore 有 docs/ 规则,
### 导致 starter 的设计文档从未入库。新仓要让设计文档与代码同仓。 ###
```

- [ ] **Step 2: 写 `CONTRIBUTING.md`**

```markdown
# 新增 starter 的约定

本仓采用**并列目录、互不引用**:仓根没有 Maven pom,每个 starter 一个顶层目录、
各自的 pom 直接继承团队 BOM。`_template/` 是**拷贝源**,不是父 pom。

新增 starter = 拷 `_template/` 改名,然后遵守下面 7 条。

## 1. 目录名 = artifactId

坐标 `com.innodealing.*`。目录 `foo-spring-boot-starter/` 对应 artifactId `foo-spring-boot-starter`。

## 2. 必须关掉 repackage,否则打出不可依赖的 fat jar

`dm-boot-parent` 在 `<build><plugins>` 直接绑定了 `spring-boot-maven-plugin` 的 `repackage` goal。
库 jar 一旦被 repackage,类会被塞进 `BOOT-INF/classes/`,变成可执行 fat jar —— 宿主
`<dependency>` 引入后一个类都找不到。

```xml
<plugin>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-maven-plugin</artifactId>
    <configuration>
        <skip>true</skip>
    </configuration>
</plugin>
```

用 `<configuration><skip>` 而非按 execution id 关闭 —— 对所有 execution 生效,不依赖父 pom 的 id 命名。

## 3. 版本形态必须 `x.y.z.RELEASE`

nexus thirdparty 按 release 校验,推 SNAPSHOT 一律 **400**。且父 pom 的
`distributionManagement` 只配了 release 仓库,pom 内必须覆盖一份、把
`snapshotRepository` 也指向 thirdparty:

```xml
<distributionManagement>
    <repository>
        <id>nexus</id>
        <name>Team Nexus Repository</name>
        <url>http://nexus.innodealing.com/nexus/content/repositories/thirdparty/</url>
    </repository>
    <snapshotRepository>
        <id>nexus</id>
        <name>Team Nexus Repository</name>
        <url>http://nexus.innodealing.com/nexus/content/repositories/thirdparty/</url>
    </snapshotRepository>
</distributionManagement>
```

## 4. 测试依赖:只有 junit 写 version

`junit` 写 `4.13.2`;`spring-boot-test`、`assertj-core`、`h2` **不写 version**(由
`dm-boot-parent` BOM 仲裁)。`spring-boot-test` 把 assertj 声明为 optional 不会传递,
用 `ApplicationContextRunner` 时编译期必须显式补 `assertj-core`。

## 5. 显式声明 UTF-8

javac 默认平台编码(Windows 上是 GBK),中文注释会乱码编译失败:

```xml
<project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
<project.reporting.outputEncoding>UTF-8</project.reporting.outputEncoding>
```

## 6. 宿主可能自带的栈用 `provided`

凡宿主几乎必然自带的技术栈(ES、Kafka 等),依赖 scope 一律 `provided`,把版本决定权
交回宿主。若 starter 也用 `compile` 声明,两套版本会被 Maven 就近原则**静默**裁决,
错配只在运行时特定路径炸 —— es-rebuild 台账 #96:`spring-data-elasticsearch 4.4.18`
配 `elasticsearch 7.10.2` → `NoSuchFieldError: INDEX_CONTENT_TYPE`,且炸在**建出目标
索引之后**,留下半拷贝。

代价是 starter 从「引入即可用」变成「引入后需自备该栈」,README 必须写明。

## 7. 自动配置用 `META-INF/spring.factories` 注册

```
org.springframework.boot.autoconfigure.EnableAutoConfiguration=\
io.github.dengmeiluan.example.ExampleAutoConfiguration
```

不用 Boot 2.7+ 专有的 `META-INF/spring/...AutoConfiguration.imports` —— `spring.factories`
在 Boot 2.3 / 2.7 都认,而接入方两个版本都有。

## 发布

```bash
cd <starter-目录>
mvn clean deploy
```

自带全量测试。上传成功后核字节:`unzip -l ~/.m2/.../xxx.jar | grep <你改的类>`。
```

- [ ] **Step 3: 写仓根 `README.md`(替换 GitLab 默认模板)**

```markdown
# spring-starter-integration-platform

团队自研 Spring Boot Starter 的统一落脚点。

**结构约定:并列目录、互不引用。** 仓根没有 Maven pom,每个 starter 一个顶层目录、
各自的 pom 直接继承 `com.innodealing:dm-boot-parent`。改一个 starter 不会波及其他。

新增 starter 请读 [CONTRIBUTING.md](CONTRIBUTING.md),拷 `_template/` 改名即可。

## starter 索引

| 目录 | 坐标 | 用途 | 状态 |
|---|---|---|---|
| [es-rebuild-spring-boot-starter](es-rebuild-spring-boot-starter/) | `com.innodealing.es:es-rebuild-spring-boot-starter:2.2.7.RELEASE` | ES 索引零停机重建:别名写索引翻转 + 服务端 `_reindex`,含作业状态追踪、可插拔作业持久化与运维控制台面板 | 在用(basic / quotehub) |

## 目录说明

- `_template/` — 新 starter 的拷贝源。**不参与构建**,不被任何 pom 引用。
- `docs/superpowers/` — 设计文档(specs)与实施计划(plans),与代码同仓。
- `<xxx>-spring-boot-starter/` — 各 starter 本体,自带 README、测试与验证脚本。

## 构建

```bash
cd <starter-目录>
mvn -o clean test          # 后端测试
mvn clean package          # 完整构建(含前端产物,若该 starter 有 console)
mvn clean deploy           # 发布到 nexus thirdparty
```

仓根**不能**跑 `mvn` —— 这里没有聚合 pom,是有意的设计。
```

- [ ] **Step 4: 写 `_template/pom.xml`**

7 条约定全部落地的最小可运行骨架:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <!-- 约定 3/4:继承团队 BOM,版本由它统一管理。relativePath 留空 = 从仓库解析,
         不依赖本仓目录结构(这是「并列目录互不引用」的基础)。 -->
    <parent>
        <groupId>com.innodealing</groupId>
        <artifactId>dm-boot-parent</artifactId>
        <version>1.0.5</version>
        <relativePath/>
    </parent>

    <!-- 约定 1:artifactId 与目录名一致。约定 3:版本形态 x.y.z.RELEASE。 -->
    <groupId>io.github.dengmeiluan.example</groupId>
    <artifactId>example-spring-boot-starter</artifactId>
    <version>1.0.0.RELEASE</version>
    <packaging>jar</packaging>
    <name>example-spring-boot-starter</name>
    <description>模板 starter:拷本目录改名后替换坐标、name、description 与包名。</description>

    <properties>
        <java.version>1.8</java.version>
        <!-- 约定 5:javac 默认平台编码(Windows 为 GBK),中文注释会乱码编译失败。 -->
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <project.reporting.outputEncoding>UTF-8</project.reporting.outputEncoding>
    </properties>

    <dependencies>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter</artifactId>
        </dependency>

        <!-- 约定 6:凡宿主几乎必然自带的栈(ES/Kafka 等)在此以 provided 声明,
             把版本决定权交回宿主。模板不预设任何这类栈,按需添加。 -->

        <!-- 约定 4:只有 junit 写 version,其余由 BOM 仲裁。 -->
        <dependency>
            <groupId>junit</groupId>
            <artifactId>junit</artifactId>
            <version>4.13.2</version>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-test</artifactId>
            <scope>test</scope>
        </dependency>
        <!-- ApplicationContextRunner 的 ContextConsumer 泛型上界引用 AssertJ 的 AssertProvider,
             spring-boot-test 把 assertj 声明为 optional 不会传递进来,编译期必须显式补上。 -->
        <dependency>
            <groupId>org.assertj</groupId>
            <artifactId>assertj-core</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <repositories>
        <repository>
            <id>nexus</id>
            <name>Team Nexus Repository</name>
            <url>http://nexus.innodealing.com/nexus/content/repositories/thirdparty/</url>
        </repository>
    </repositories>

    <!-- 约定 3:父 pom 的 distributionManagement 仅配 release 仓库;
         SNAPSHOT 推 thirdparty 时 nexus 会按 release 校验 → 400。此处覆盖一份,
         把 snapshotRepository 同样指向 thirdparty。 -->
    <distributionManagement>
        <repository>
            <id>nexus</id>
            <name>Team Nexus Repository</name>
            <url>http://nexus.innodealing.com/nexus/content/repositories/thirdparty/</url>
        </repository>
        <snapshotRepository>
            <id>nexus</id>
            <name>Team Nexus Repository</name>
            <url>http://nexus.innodealing.com/nexus/content/repositories/thirdparty/</url>
        </snapshotRepository>
    </distributionManagement>

    <build>
        <plugins>
            <!-- 约定 2:dm-boot-parent 在 <build><plugins> 直接绑定了 repackage goal,
                 库 jar 若被 repackage 会把类塞进 BOOT-INF/classes/、变成不可被依赖的
                 可执行 fat jar。用 skip=true 关闭(对所有 execution 生效)。
                 不要「顺手」删掉这段。 -->
            <plugin>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId>
                <configuration>
                    <skip>true</skip>
                </configuration>
            </plugin>
        </plugins>
    </build>
</project>
```

- [ ] **Step 5: 写 `_template/src/main/java/io/github/dengmeiluan/example/ExampleAutoConfiguration.java`**

```java
package io.github.dengmeiluan.example;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 模板自动配置。拷本目录后:改包名、改类名、同步改 META-INF/spring.factories 的全限定名。
 *
 * <p>{@code @ConditionalOnMissingBean} 让宿主注册同类型 Bean 即可完整接管 ——
 * starter 的每个对外 Bean 都应带它,否则宿主无法替换实现。
 */
@Configuration
public class ExampleAutoConfiguration {

    /** 占位 Bean:替换成本 starter 真正要暴露的组件。 */
    @Bean
    @ConditionalOnMissingBean
    public ExampleService exampleService() {
        return new ExampleService();
    }

    /** 占位服务:替换成本 starter 的实际实现。 */
    public static class ExampleService {
        /** 供接入方冒烟验证 starter 是否装配成功。 */
        public String hello() {
            return "example-spring-boot-starter wired";
        }
    }
}
```

- [ ] **Step 6: 写 `_template/src/main/resources/META-INF/spring.factories`**

```
org.springframework.boot.autoconfigure.EnableAutoConfiguration=\
io.github.dengmeiluan.example.ExampleAutoConfiguration
```

- [ ] **Step 7: 写 `_template/README.md`**

```markdown
# example-spring-boot-starter(模板)

**这是拷贝源,不是可用的 starter。** 新增 starter 时:

1. 把本目录拷成 `<你的名字>-spring-boot-starter/`(目录名 = artifactId)
2. 改 `pom.xml`:`groupId` / `artifactId` / `version` / `name` / `description`
3. 改包名 `io.github.dengmeiluan.example` → 你的包名,类名同步
4. 改 `src/main/resources/META-INF/spring.factories` 里的全限定类名
5. 删掉 `ExampleService` 占位实现,写你真正的组件
6. 重写本 README(用途、接入方式、宿主需自备什么、配置项)

约定见仓根 [CONTRIBUTING.md](../CONTRIBUTING.md)。

## 验证骨架可用

```bash
mvn -o clean package
```

BUILD SUCCESS 即骨架完好。
```

- [ ] **Step 8: 验证模板真能构建(证明骨架不是空壳)**

Run:
```bash
cd /d/idea_project/spring-starter-integration-platform/_template && mvn -o clean package
```
Expected: `BUILD SUCCESS`。若 `dm-boot-parent:1.0.5` 本地仓缺失则去掉 `-o` 重跑一次(联网拉父 pom)。

- [ ] **Step 9: 验证 `.gitignore` 生效(尤其 node_modules)**

Run:
```bash
cd /d/idea_project/spring-starter-integration-platform
mkdir -p node_modules/.vite/vitest/probe && echo '{}' > node_modules/.vite/vitest/probe/results.json
git check-ignore -v node_modules/.vite/vitest/probe/results.json
git check-ignore -v _template/target 2>/dev/null || echo "(target 未生成则跳过)"
git check-ignore docs/ 2>&1 || echo "docs/ 未被忽略 —— 正确"
rm -rf node_modules
```
Expected: `results.json` 命中 `node_modules/` 规则;`docs/` **不**被忽略(命令无输出并打印"正确")。

- [ ] **Step 10: 提交**

```bash
cd /d/idea_project/spring-starter-integration-platform
git add .gitignore README.md CONTRIBUTING.md _template
git commit -m "chore: 立仓骨架 —— 并列目录约定 + starter 模板 + 忽略规则

README 为 starter 索引;CONTRIBUTING 固化 7 条硬约定(fat jar / nexus 400 /
测试依赖 version / UTF-8 / provided / spring.factories);_template 是拷贝源非父 pom。
.gitignore 含 node_modules(防 vitest 缓存漏入库)且刻意不忽略 docs。"
```

---

## Task 2: 迁入 starter 本体并验证全量测试

**Files:**
- Create(拷入): `D:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\` —— 含 `pom.xml`、`README.md`、`AGENTS.md`、`src\`、`console\`
- Source: `D:\basic-analysis\onshore-bond-basic\es-rebuild-spring-boot-starter\`

**Interfaces:**
- Consumes: Task 1 的 `.gitignore`(决定哪些拷入物不入库)。
- Produces: 新仓内可独立构建的 starter,坐标 `com.innodealing.es:es-rebuild-spring-boot-starter:2.2.7.RELEASE`。Task 3 的 e2e 脚本将放进本目录的 `.e2e/`。

- [ ] **Step 1: 拷入 starter(排除 target/,带上 console/node_modules)**

`console/node_modules` **要一起拷** —— 它已被 `.gitignore` 不会入库,但带过去可免掉 `npm install` 的网络依赖,让后续验证自足。starter 根的 `target/` 不拷(构建产物)。

```bash
DST=/d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter
mkdir -p "$DST"
cd /d/basic-analysis/onshore-bond-basic/es-rebuild-spring-boot-starter
cp -r pom.xml README.md AGENTS.md src console "$DST"/
# 前端构建产物不带走:让新仓的 vite 现构一次,才能真正验证构建链完整
rm -rf "$DST"/src/main/resources/static/console
ls -la "$DST"
```
Expected: `$DST` 下有 `pom.xml`、`README.md`、`AGENTS.md`、`src/`、`console/`,**无** `target/`。

- [ ] **Step 2: 确认拷贝完整性(源与目标的 java/vue 文件数一致)**

```bash
SRC=/d/basic-analysis/onshore-bond-basic/es-rebuild-spring-boot-starter
DST=/d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter
echo "java  源:$(find $SRC/src -name '*.java' | wc -l)  目标:$(find $DST/src -name '*.java' | wc -l)"
echo "vue   源:$(find $SRC/console/src -name '*.vue' | wc -l)  目标:$(find $DST/console/src -name '*.vue' | wc -l)"
echo "spec  源:$(find $SRC/console/src -name '*.spec.ts' | wc -l)  目标:$(find $DST/console/src -name '*.spec.ts' | wc -l)"
```
Expected: 三行的源与目标数字**两两相等**。不等则拷贝不全,重跑 Step 1。

- [ ] **Step 3: 后端全量测试**

Run:
```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter && mvn -o clean test -Dconsole.build.skip=true
```
Expected: `Tests run: 425, Failures: 0, Errors: 0, Skipped: 2` + `BUILD SUCCESS`。

(此处传 `-Dconsole.build.skip=true` 跳过 vite,单独验后端;完整构建链在 Step 6 验。)

- [ ] **Step 4: 前端单测**

Run:
```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/console && npx vitest run
```
Expected: `Test Files 40 passed (40)` + `Tests 823 passed (823)`。

- [ ] **Step 5: 前端 typecheck**

Run:
```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/console && npx vue-tsc --noEmit -p tsconfig.json ; echo "tsc exit=$?"
```
Expected: `tsc exit=0`,无错误输出。

- [ ] **Step 6: 完整构建链(vite 构建 + antrun 产物校验)**

这一步验证 Step 1 删掉的 `static/console/` 能被构建链现场重建 —— 即新仓拥有完整的前端构建能力,而非依赖拷来的产物。

Run:
```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter && mvn clean package
```
Expected: `BUILD SUCCESS`;`Tests run: 425`;`target/es-rebuild-spring-boot-starter-2.2.7.RELEASE.jar` 生成。

**禁止**跑 `mvn deploy` —— 2.2.7 已在 nexus,重复 deploy 会覆盖已发布制品。

- [ ] **Step 7: 核字节 —— jar 里有 console 前端与 adhoc 持久化类**

```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter
JAR=target/es-rebuild-spring-boot-starter-2.2.7.RELEASE.jar
unzip -l "$JAR" | grep -cE "static/console/assets/.*\.js" | xargs echo "console js 资源数(应 >0):"
unzip -l "$JAR" | grep -E "adhoc/(AdhocJobStore|EsAdhocJobStore|JdbcAdhocJobStore|InMemoryAdhocJobStore)\.class" | wc -l | xargs echo "AdhocJobStore 四实现(应为 4):"
unzip -l "$JAR" | grep -c "BOOT-INF/" | xargs echo "BOOT-INF 条目数(必须为 0,否则被 repackage 成 fat jar):"
```
Expected: console js 资源数 > 0;四实现 = 4;**BOOT-INF 条目数 = 0**(约定 2 的看守)。

- [ ] **Step 8: 提交**

```bash
cd /d/idea_project/spring-starter-integration-platform
git add es-rebuild-spring-boot-starter
git commit -m "feat: 迁入 es-rebuild-spring-boot-starter 2.2.7(自 onshore-bond-basic)

零改造迁入,坐标不变 com.innodealing.es:es-rebuild-spring-boot-starter:2.2.7.RELEASE。
不带原仓 226 提交历史。验证:后端 425 passed / 前端 823 passed / vue-tsc 0 错 /
mvn clean package BUILD SUCCESS / jar 无 BOOT-INF(未被 repackage)。"
```

---

## Task 3: 迁入 e2e 脚本并修正相对路径

**Files:**
- Create(拷入): `D:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\.e2e\` —— 62 个脚本
- Modify: 上述目录中引用 `es-rebuild-spring-boot-starter/` 路径前缀的 9 个脚本
- Source: `D:\basic-analysis\onshore-bond-basic\.e2e\`

**Interfaces:**
- Consumes: Task 2 迁入的 starter 目录(脚本相对它定位 console 与静态页)。
- Produces: 新仓自带真页面验证能力;`.e2e/*.js` 入库、`*.png|*.json|*.txt` 被 Task 1 的 `.gitignore` 排除。

**层级变化的影响(实现前必读):** 脚本原在业务仓根 `.e2e/`,`__dirname` 的上一级是仓根,starter 在 `../es-rebuild-spring-boot-starter/`。迁入后脚本在 `starter/.e2e/`,`__dirname` 的上一级**就是 starter 根**,故所有 `es-rebuild-spring-boot-starter/` 前缀必须去掉。

- [ ] **Step 1: 拷入 62 个脚本(排除 3 个纯业务)**

```bash
SRC=/d/basic-analysis/onshore-bond-basic
DST=/d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/.e2e
mkdir -p "$DST"
cd "$SRC"
for f in $(git ls-files .e2e); do
  b=$(basename "$f")
  case "$b" in
    r76-patch-delegate.js|r93-drill-probe.js|r93-lock-race.sh) continue ;;
  esac
  cp "$f" "$DST"/
done
ls "$DST" | wc -l
```
Expected: `62`。

- [ ] **Step 2: 找出所有需改的路径前缀引用**

```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/.e2e
grep -rn "es-rebuild-spring-boot-starter/" . 2>/dev/null
```
Expected: 列出 9 个文件的具体行(`d2-mock-render.js`、`r100-console-paste.js`、`r101-hint-shatter.js`、`r101-layout-audit.js`、`r102-lab-layout.js`、`r103-search-highlight.js`、`r104-adhoc-fixes.js`、`r67-pwcheck.js`、`w2a-verify.sh`)。逐条记下是代码引用还是注释里的运行说明。

- [ ] **Step 3: 去掉路径前缀**

迁入后 starter 根就是 `.e2e/` 的上一级,前缀多余。逐文件替换 `es-rebuild-spring-boot-starter/` → 空串:

```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/.e2e
python -c "
import io, os, re
targets = ['d2-mock-render.js','r100-console-paste.js','r101-hint-shatter.js',
           'r101-layout-audit.js','r102-lab-layout.js','r103-search-highlight.js',
           'r104-adhoc-fixes.js','r67-pwcheck.js','w2a-verify.sh']
for t in targets:
    if not os.path.exists(t):
        print('SKIP(不存在):', t); continue
    s = io.open(t, encoding='utf-8').read()
    n = s.count('es-rebuild-spring-boot-starter/')
    if n:
        s = s.replace('es-rebuild-spring-boot-starter/', '')
        io.open(t, 'w', encoding='utf-8', newline='\n').write(s)
    print('%-28s 替换 %d 处' % (t, n))
"
```
Expected: 每个文件打印替换处数;总数与 Step 2 所见一致。

**注意** 写回时用 `newline='\n'` 保持 LF —— 业务仓约定 `.e2e/*.js` 必须 LF。

- [ ] **Step 4: 确认无残留、且 `d2-mock-render.js` 的关键行正确**

```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/.e2e
echo "--- 残留检查(应无输出)---"
grep -rn "es-rebuild-spring-boot-starter/" . 2>/dev/null || echo "无残留 ✓"
echo "--- d2-mock-render.js 第 13 行 ---"
sed -n '13p' d2-mock-render.js
echo "--- 该路径是否真实存在 ---"
ls -la ../src/main/resources/static/es-rebuild.html 2>&1 | head -1
```
Expected: 无残留;第 13 行为 `path.resolve(__dirname, '../src/main/resources/static/es-rebuild.html')` 形态;该文件真实存在。

- [ ] **Step 5: 确认 LF 换行未被破坏**

```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/.e2e
crlf=0
for f in *.js *.sh; do
  grep -qU $'\r' "$f" 2>/dev/null && { echo "CRLF: $f"; crlf=$((crlf+1)); }
done
echo "CRLF 文件数(应为 0):$crlf"
```
Expected: `CRLF 文件数(应为 0):0`。

- [ ] **Step 6: 实跑 `r104-adhoc-fixes.js` 验证脚本仍可用**

`.e2e` 里 4 个脚本用 `'.e2e/xxx.png'` 作输出路径(相对 CWD),故必须**从 starter 根**运行,不是从 `.e2e/` 内。

先起 dev server:
```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/console && npx vite --port 5174
```
(后台运行,等约 12 秒到就绪)

另一个 shell 跑脚本:
```bash
cd /d/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter && node .e2e/r104-adhoc-fixes.js ; echo "exit=$?"
```
Expected: 全部断言 PASS,`exit=0`,`.e2e/r104-adhoc-fixes.png` 生成。

跑完关掉 dev server。

- [ ] **Step 7: 提交(只提脚本,不提截图)**

`.e2e/*.png` 已被 Task 1 的 `.gitignore` 排除,但显式确认一次再提交:

```bash
cd /d/idea_project/spring-starter-integration-platform
git check-ignore es-rebuild-spring-boot-starter/.e2e/r104-adhoc-fixes.png && echo "png 已忽略 ✓"
git add es-rebuild-spring-boot-starter/.e2e
git status --short es-rebuild-spring-boot-starter/.e2e | grep -c "\.png" | xargs echo "暂存的 png 数(应为 0):"
git commit -m "test(e2e): 迁入 62 个 starter/console 验证脚本并修正相对路径

层级从「业务仓根 .e2e/」变为「starter/.e2e/」,9 个脚本里的
es-rebuild-spring-boot-starter/ 前缀已去掉(__dirname 的上一级现在就是 starter 根)。
3 个纯业务脚本(r76-patch-delegate/r93-drill-probe/r93-lock-race)留在业务仓。
实跑 r104-adhoc-fixes.js 全绿验证可用性。"
```
Expected: png 已忽略;暂存的 png 数为 0。

---

## Task 4: 设计文档纳管 + 新仓首提收尾

**Files:**
- Create(拷入): `D:\idea_project\spring-starter-integration-platform\docs\superpowers\specs\` 与 `...\plans\`
- Source: `D:\basic-analysis\onshore-bond-basic\docs\superpowers\`

**Interfaces:**
- Consumes: Task 1 的 `.gitignore`(刻意不忽略 `docs/`,使本 Task 能纳管文档)。
- Produces: 新仓自带设计文档;远程 GitLab 仓有完整内容(Step 6 需用户确认后执行)。

**背景:** 业务仓 `.gitignore` 第 62 行有 `docs/` 规则,导致 starter 的 specs/plans **从未入库**,只存在于本地磁盘。迁入新仓时纳入跟踪,让设计文档与代码同仓。

- [ ] **Step 1: 看清有哪些文档可迁**

```bash
ls -la /d/basic-analysis/onshore-bond-basic/docs/superpowers/specs/ /d/basic-analysis/onshore-bond-basic/docs/superpowers/plans/ 2>&1
```
Expected: 列出 specs 与 plans 下的 `.md` 文件(含本次迁移的 `2026-08-07-starter-platform-migration-design.md` 与 `-migration.md`,以及 es-rebuild 历次的设计/计划)。

- [ ] **Step 2: 拷入新仓**

```bash
SRC=/d/basic-analysis/onshore-bond-basic/docs/superpowers
DST=/d/idea_project/spring-starter-integration-platform/docs/superpowers
mkdir -p "$DST/specs" "$DST/plans"
cp "$SRC"/specs/*.md "$DST"/specs/ 2>/dev/null
cp "$SRC"/plans/*.md "$DST"/plans/ 2>/dev/null
echo "specs: $(ls "$DST"/specs | wc -l) 篇 ; plans: $(ls "$DST"/plans | wc -l) 篇"
```
Expected: 两个数字均 > 0 且与 Step 1 所见一致。

- [ ] **Step 3: 确认 docs 未被忽略(与业务仓的差异点)**

```bash
cd /d/idea_project/spring-starter-integration-platform
git check-ignore -v docs/superpowers/specs/2026-08-07-starter-platform-migration-design.md 2>&1 || echo "未被忽略 ✓ 可正常 git add"
```
Expected: 打印 `未被忽略 ✓ 可正常 git add`(**无需** `-f`,这正是新仓与业务仓的关键差异)。

- [ ] **Step 4: 提交文档**

```bash
cd /d/idea_project/spring-starter-integration-platform
git add docs
git commit -m "docs: 迁入 starter 设计文档与实施计划,纳入 git 跟踪

业务仓 .gitignore 有 docs/ 规则,这些 specs/plans 从未入库、只存在于本地磁盘。
新仓刻意不忽略 docs/,让设计文档与代码同仓。"
```

- [ ] **Step 5: 通读一遍新仓最终形态**

```bash
cd /d/idea_project/spring-starter-integration-platform
echo "=== 顶层 ==="; ls -la
echo "=== 入库文件总数 ==="; git ls-files | wc -l
echo "=== 确认无 node_modules / target / png 入库 ==="
git ls-files | grep -cE "node_modules/|/target/|\.png$" | xargs echo "违规入库数(必须为 0):"
echo "=== 提交历史 ==="; git log --oneline
```
Expected: 违规入库数 **0**;提交历史为 `Initial commit` + Task 1/2/3/4 各一提交。

- [ ] **Step 6: 推送 GitLab —— 需用户确认后执行**

⚠️ **这是外部动作,执行前必须向用户确认。** 远程 `git.innodealing.cn/dengmeiluan/spring-starter-integration-platform` 目前只有 `Initial commit`,本地领先 4 个提交,可 fast-forward。

确认后:
```bash
cd /d/idea_project/spring-starter-integration-platform
git remote -v
git push origin master
```
Expected: 推送成功,远程与本地一致。

若用户不同意推送,跳过本步 —— 后续 Task 不依赖它。

---

## Task 5: 业务仓清理(删旧目录 + 清 .gitignore)

**Files:**
- Delete: `D:\basic-analysis\onshore-bond-basic\es-rebuild-spring-boot-starter\`(整个目录)
- Delete: `D:\basic-analysis\onshore-bond-basic\.e2e\` 中除 3 个纯业务脚本外的全部
- Modify: `D:\basic-analysis\onshore-bond-basic\.gitignore`(删第 64-68 行区间的 starter 专属规则)

**Interfaces:**
- Consumes: Task 2/3/4 —— 新仓已验证可独立构建,旧目录才可删。
- Produces: 业务仓成为纯 nexus 消费者(依赖 `2.2.7.RELEASE`)。

**安全依据:** starter 不在业务仓 `<modules>` 内(根 pom 无 `<modules>` 段),业务仓经 nexus 拉 jar 消费它。故删除源码目录不影响 basic 构建 —— Step 5 实测证明。

⚠️ **前置条件:** 必须先完成 Task 2 的全部验证(425/823/package 通过)。删除是不可逆动作,新仓没验证通过之前不许执行本 Task。

- [ ] **Step 1: 确认新仓已就绪(删除前的最后一道闸)**

```bash
cd /d/idea_project/spring-starter-integration-platform
test -f es-rebuild-spring-boot-starter/pom.xml && echo "pom ✓"
test -d es-rebuild-spring-boot-starter/src/main/java && echo "src ✓"
test -d es-rebuild-spring-boot-starter/console/src && echo "console ✓"
test -d es-rebuild-spring-boot-starter/.e2e && echo "e2e ✓"
git log --oneline | wc -l | xargs echo "新仓提交数(应 ≥ 5:Initial + 4 个 Task):"
```
Expected: 四个 ✓ 全部打印,提交数 ≥ 5。**任一缺失则停止,回到对应 Task。**

- [ ] **Step 2: 删业务仓 starter 目录**

```bash
cd /d/basic-analysis/onshore-bond-basic
git rm -r --quiet es-rebuild-spring-boot-starter
git status --short | grep -c "^D  es-rebuild" | xargs echo "标记删除的文件数:"
```
Expected: 打印一个较大的数字(该目录下所有入库文件)。

工作区残留的未入库文件(`target/`、`console/node_modules/`、`static/console/`)`git rm` 不会碰,单独清:
```bash
rm -rf /d/basic-analysis/onshore-bond-basic/es-rebuild-spring-boot-starter
ls -d /d/basic-analysis/onshore-bond-basic/es-rebuild-spring-boot-starter 2>&1 || echo "目录已彻底移除 ✓"
```

- [ ] **Step 3: 删业务仓 e2e 里已迁走的 62 个脚本**

```bash
cd /d/basic-analysis/onshore-bond-basic
for f in $(git ls-files .e2e); do
  b=$(basename "$f")
  case "$b" in
    r76-patch-delegate.js|r93-drill-probe.js|r93-lock-race.sh) continue ;;
  esac
  git rm --quiet "$f"
done
echo "--- 保留的 e2e 脚本 ---"
git ls-files .e2e
```
Expected: 只剩 `.e2e/r76-patch-delegate.js`、`.e2e/r93-drill-probe.js`、`.e2e/r93-lock-race.sh` 三个。

- [ ] **Step 4: 清 `.gitignore` 的 starter 专属规则**

先看确切内容(第 64-68 行区间):
```bash
cd /d/basic-analysis/onshore-bond-basic
sed -n '62,70p' .gitignore | cat -n
```
Expected: 能看到 `docs/`(第 62 行,**保留**)、console 产物的两行注释 + 规则、`audit-report.md` 规则。

删除 starter 专属的三段(注释 + `es-rebuild-spring-boot-starter/src/main/resources/static/console/` + `es-rebuild-spring-boot-starter/console/scripts/audit-report.md`),**保留** `docs/`、`.superpowers/`、`node_modules/`:

```bash
cd /d/basic-analysis/onshore-bond-basic
python -c "
import io
p = '.gitignore'
s = io.open(p, encoding='utf-8').read()
drop = [
 '### console 构建产物不入库：同事只从 Nexus 拉 jar，产物由构建链（vite build → 拷贝进 starter）本地生成；\n',
 '### 打包时由 starter pom 的 enforcer 校验 index.html 存在，防止打出无控制台 UI 的空 jar ###\n',
 'es-rebuild-spring-boot-starter/src/main/resources/static/console/\n',
 'es-rebuild-spring-boot-starter/console/scripts/audit-report.md\n',
]
for d in drop:
    if d in s:
        s = s.replace(d, ''); print('删除:', d.strip()[:50])
    else:
        print('未找到(需手工核对):', d.strip()[:50])
io.open(p, 'w', encoding='utf-8', newline='\n').write(s)
"
grep -n "es-rebuild" .gitignore 2>/dev/null || echo "无 starter 残留规则 ✓"
grep -nE "^(docs/|node_modules/|\.superpowers/)" .gitignore
```
Expected: 四条打印"删除";无 starter 残留;`docs/`、`node_modules/`、`.superpowers/` 三条仍在。

- [ ] **Step 5: 验证业务仓仍能构建(证明只靠 nexus jar 即可)**

**不加 `clean`** —— `target/bond-basic-0.0.1-SNAPSHOT.jar` 被运行中的 8080 实例占用,`clean` 必失败。

```bash
cd /d/basic-analysis/onshore-bond-basic
mvn -o compile -DskipTests 2>&1 | grep -iE "BUILD (SUCCESS|FAILURE)|Could not resolve|ERROR" | head -5
mvn -o dependency:tree -Dincludes=com.innodealing.es:es-rebuild-spring-boot-starter 2>/dev/null | grep "es-rebuild-spring-boot-starter"
```
Expected: `BUILD SUCCESS`;依赖树打印 `com.innodealing.es:es-rebuild-spring-boot-starter:jar:2.2.7.RELEASE:compile`。

**这是本 Task 的核心断言** —— 源码目录已删,业务仓仍构建成功,证明它确实是纯 nexus 消费者。

- [ ] **Step 6: 提交**

```bash
cd /d/basic-analysis/onshore-bond-basic
git add .gitignore
git commit -m "chore: starter 迁出 —— 删源码目录与 62 个 e2e 脚本,清专属忽略规则

es-rebuild-spring-boot-starter 已迁至独立仓 spring-starter-integration-platform。
本仓改为纯 nexus 消费者(依赖 2.2.7.RELEASE),已实测删目录后 mvn -o compile 仍
BUILD SUCCESS、依赖树解析到 2.2.7.RELEASE。
.e2e 保留 3 个纯业务脚本(r76-patch-delegate/r93-drill-probe/r93-lock-race)。" \
  -- .gitignore .e2e es-rebuild-spring-boot-starter
git log --oneline -1
git status --short | head -5
```

---

## Self-Review

**1. Spec 覆盖**

| spec 要求 | 落地位置 |
|---|---|
| 不带 git 历史,干净首提 | Task 2 Step 8 提交信息;Task 4 Step 5 核对历史仅 Initial + 4 提交 |
| 并列目录、互不引用(仓根无 pom) | Task 1 File Structure 不含仓根 pom;README 明写"仓根不能跑 mvn" |
| 发布坐标不变 | Task 2 零改造拷入 `pom.xml`;Step 7 核字节确认 jar 名含 `2.2.7.RELEASE` |
| 迁完删业务仓旧目录 | Task 5 Step 2 |
| e2e 挑 starter 相关的搬(除 3 个纯业务) | Task 3 Step 1(拷入 62)+ Task 5 Step 3(删 62、留 3) |
| README 索引 | Task 1 Step 3 |
| CONTRIBUTING 7 条硬约定 | Task 1 Step 2(逐条含踩坑原因) |
| `_template/` 最小骨架 | Task 1 Step 4-7;Step 8 实跑 `mvn -o clean package` 证明非空壳 |
| `.gitignore` 含 node_modules、不忽略 docs | Task 1 Step 1 写入;Step 9 用探针文件实测两条都生效 |
| e2e 相对路径风险须逐个检查 + 实跑 r104 | Task 3 Step 2-6(Step 2 定位、Step 3 批量改、Step 4 逐条核对、Step 6 实跑) |
| docs specs/plans 拷入新仓并纳入跟踪 | Task 4 Step 2-4;Step 3 验证无需 `-f` |
| 新仓 425 / 823 / vue-tsc 0 / package 通 | Task 2 Step 3/4/5/6 |
| 禁跑 deploy | Global Constraints + Task 2 Step 6 显式禁止 |
| 业务仓删目录后 `mvn -o compile` 通过 | Task 5 Step 5 |

无缺口。

**2. 占位扫描**

无 "TBD/TODO/待补/类似 Task N"。所有代码步骤都给了完整可粘贴内容:`.gitignore`、`CONTRIBUTING.md`、`README.md`、`_template/pom.xml`、`ExampleAutoConfiguration.java`、`spring.factories`、`_template/README.md` 全文完整;路径修正与 `.gitignore` 清理给了完整可执行 python 脚本(含"未找到"分支的显式提示,不静默失败)。

**3. 类型/命名一致性**

- 坐标全文一致:`com.innodealing.es:es-rebuild-spring-boot-starter:2.2.7.RELEASE`(Task 1 README 索引、Task 2 Step 7 核字节、Task 5 Step 5 依赖树三处相同)。
- 模板包名一致:`io.github.dengmeiluan.example.ExampleAutoConfiguration`(java 类声明、`spring.factories`、`_template/README.md` 的改名指引三处一致)。
- 3 个纯业务 e2e 文件名在 Task 3 Step 1、Task 5 Step 3、Task 5 Step 6 提交信息中拼写一致。
- 目标路径 `es-rebuild-spring-boot-starter/.e2e/` 在 Task 3 各步一致。

**4. 顺序依赖**

Task 1 → 2 → 3 → 4 可顺序执行;**Task 5 必须最后**,且 Step 1 设了"新仓就绪"闸门 —— 删除不可逆,前置未验证通过即停止。
