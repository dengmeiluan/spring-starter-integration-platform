# 新增 starter 的约定

本仓采用**并列目录、互不引用**：仓根没有 Maven pom，每个 starter 一个顶层目录、
各自的 pom 直接继承 **Spring Boot 官方父 POM**（`spring-boot-starter-parent`，
只从 Maven Central 解析）。任何人 clone 下来都能构建，不需要任何私有仓库。
`_template/` 是**拷贝源**，不是父 pom。

新增 starter = 拷 `_template/` 改名，然后遵守下面 7 条。

## 1. 目录名 = artifactId

坐标 `io.github.dengmeiluan.*`。目录 `foo-spring-boot-starter/` 对应 artifactId
`foo-spring-boot-starter`。

> 2026-11-13 此前是 `com.innodealing.*`（内部组织坐标）。开源第一件事就是把它换掉：
> 一个公开项目用别人的组织域名做包名，等于把「这不是我的东西」写在每个 import 上。

## 2. 库 jar 必须明确关掉 repackage

`spring-boot-starter-parent` **不会**自动绑 `repackage`，所以默认已经是对的。但仍然
显式写 `<skip>true</skip>` —— 这是**防呆**，不是修复：将来有人把父 POM 换成会绑
repackage 的 BOM（内部 BOM、公司统一父 POM 都很常见），这条兜底还在。

库 jar 一旦被 repackage，类会被塞进 `BOOT-INF/classes/`，变成可执行 fat jar —— 宿主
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

用 `<configuration><skip>` 而非按 execution id 关闭 —— 对所有 execution 生效，不依赖父 pom 的 id 命名。

**自检**（写完必跑，别靠眼看 pom）：

```bash
unzip -l target/<artifactId>-<version>.jar | grep -c "BOOT-INF/"
# 必须输出 0
```

## 3. 版本形态 `x.y.z.RELEASE`

本仓历史版本形态，`2.0.100.RELEASE` 这类。**发布目标默认是内部 nexus thirdparty（保留）**，
但 `pom.xml` 里用属性 `deploy.repository.*` 参数化，所以换地方不用改 pom：

```bash
# 发布到默认（内部 nexus thirdparty，~/.m2/settings.xml 里配 nexus server 凭据）
mvn clean deploy

# 发布到 GitHub Packages（开源分发）
mvn clean deploy \
  -Ddeploy.repository.id=github \
  -Ddeploy.repository.name="GitHub Packages" \
  -Ddeploy.repository.url=https://maven.pkg.github.com/<owner>/<repo>
```

**依赖解析与发布通道是分开的两件事**：`<repositories>` 不再声明任何私有仓库（依赖全来自
Maven Central，`mvn test` / `install` 完全不碰 nexus）；`distributionManagement` 只在
`mvn deploy` 时才被读取。开源的可用性由前者决定，内部发布能力由后者保留。

`release` 与 `snapshot` 两个 repository 指向同一 url 是**有意**的：release-only
仓库会拒收 SNAPSHOT，与其让上传时莫名 400，不如在两处都写清楚。

## 4. 测试依赖的 version 由 BOM 仲裁

父 POM 是 `spring-boot-starter-parent:2.7.18`，`spring-boot-test`、`assertj-core`、
`h2`、`junit-jupiter` 的版本全部由它仲裁，**不写 version**。要写 version 的只有两类：

1. 本仓刻意钉住的（例：`junit:junit:4.13.2`，以及 `h2.version=1.4.200` ——
   H2 2.x 会改掉 SQL 执行探针的前提，见 `infrastructure-spring-boot-starter/pom.xml` 注释）；
2. 宿主栈的**编译期**版本（见第 6 条，`provided`）。

`spring-boot-test` 把 assertj 声明为 optional 不会传递，用 `ApplicationContextRunner`
时编译期必须显式补 `assertj-core`。

**Boot 2.7 的一个陷阱**：`spring-boot-starter-test` 从 Boot 2.4 起**不再自动带
junit-vintage-engine**。用 JUnit 4 写的测试不会报错，只会**静默不执行**——测试数
变少而全绿，是最危险的假绿。仓库里有 17 个 JUnit 4 测试类，所以 pom 显式声明了
`junit-vintage-engine`（版本由 BOM 仲裁）。改测试框架时先数测试数。

## 5. 显式声明 UTF-8

javac 默认平台编码（Windows 上是 GBK），中文注释会乱码编译失败：

```xml
<project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
<project.reporting.outputEncoding>UTF-8</project.reporting.outputEncoding>
```

## 6. 宿主可能自带的栈用 `provided`

凡宿主几乎必然自带的技术栈（ES、Kafka 等），依赖 scope 一律 `provided`，把版本决定权
交回宿主。若 starter 也用 `compile` 声明，两套版本会被 Maven 就近原则**静默**裁决，
错配只在运行时特定路径炸 —— 实案：`spring-data-elasticsearch 4.4.18` 配
`elasticsearch 7.10.2` → `NoSuchFieldError: INDEX_CONTENT_TYPE`，且炸在**建出目标
索引之后**，留下半拷贝。

代价是 starter 从「引入即可用」变成「引入后需自备该栈」，README 必须写明。

## 7. 自动配置用 `META-INF/spring.factories` 注册

```
org.springframework.boot.autoconfigure.EnableAutoConfiguration=\
io.github.dengmeiluan.example.ExampleAutoConfiguration
```

不用 Boot 2.7+ 专有的 `META-INF/spring/...AutoConfiguration.imports` —— `spring.factories`
在 Boot 2.3 / 2.7 都认，而接入方两个版本都有。

## 8. 前端结构债：三类问题、九条纪律

> console 连接页从 4k 行下来，一共下刀十余次。踩过的坑有一半不是「代码放错地方」，
> 而是**同一件事被写了两次、写得还不一样**。本节把判据与修法固定下来，
> 免得下一个加分支的人再漏第三次。

### 先分清是哪一类

| 症状 | 怎么发现 | 修法 | 用错修法的后果 |
|---|---|---|---|
| **执行体一字不差** | 找完全相同的语句序列 | 合并成一处 | —— |
| **时机不同、动作相同** | 看同一动作在多处出现的原因 | 合并成**幂等**动作（先跑的那次生效） | 删一处 → 留窗口或留泄漏路径 |
| **同义操作一处解释、一处不说** | 找相邻分支的做法差异 | 补齐 + 守卫写成**逐条遍历** | 只修那一条 → 下次加分支再漏 |

### 三个真实案例（都在 `console/` 里，守卫可查）

**① 执行体一字不差 → 合并**

快照过期的清理（置过期态 / 清在途键 / 作废凭据 / 丢预检）原来写了两遍：
「进入页面就过期」一遍、「挂着挂着到期」一遍，**字节级相同**。
挂得越长越容易只改一处 → 变成「刚进页面是好的，挂着就漏了」这种**不对称 bug**。
现在合并为 `useConnectionSnapshotExpiry` 的单一 `onExpired`
（守卫 `connectionSnapshotExpiryContract.test.ts`）。

**② 时机不同、动作相同 → 幂等**

导出流程里两处作废**时机不同**：`download` 回调（文件落地立刻清）与 `finally`（任何结局都清）。
看似重复，实则各有作用——只留 `finally` 会在文件落地到清理之间留窗口；
只留 `download` 则失败路径不清。正确修法是**幂等动作**：

```ts
const dispose = () => { if (ref.current.disposed) return; ref.current.disposed = true; doIt(); };
```

（守卫 `connectionExportSecretDisposal.test.ts`）

**③ 同义操作一处解释一处不说 → 补齐 + 逐条守卫**

`runPreflight` 里两句相邻分支：快照同步失败**有提示**，冻结选择失效**静默关闭抽屉**。
用户看到「点预检 → 抽屉开了 → 自己关掉 → 什么都没有」。
注意：**这类 bug 会复发**——历史上「TTL 静默关闭预检」修过一次，当时只补了那一条路径。
所以守卫必须**遍历所有实例**，而不是钉住刚修的那一个：

```ts
// 遍历每一处 setPreflightOpen(false)，其后必须有 messageApi.* 解释，否则列出违例行号
```

（守卫 `connectionPreflightCloseContract.test.ts`）

### 前三条纪律

1. **先钉行为，再改结构**：改调用点之前，先用测试把「现在到底是什么行为」写成表
   （例：`connectionSecretInvalidationContract.test.ts` 的作废粒度表）。
   表变了就是行为变更，必须单独评审，不能混在重构里过去。
2. **调用点要说「为什么」，不要只说「做什么」**：`refreshList()` ×8 里有 4 种不同原因，
   读代码看不出来。改成 `invalidateForReload()` / `invalidateForFilterChange()` 之后，
   任何人读调用点都能一眼看到意图——**这是后来发现重复的前提**。
3. **守卫自己也会说谎**：本项目已经栽过四次——越界读取相邻接口、漏读 ES6 简写字段、
   把注释里的词算成实现、正则抓不全 JSX 属性。守卫红了先怀疑守卫的读取口径，
   确认是产品问题时再改产品；**但不要为了让守卫变绿而放宽断言**——
   要把断言从「形状」纠正回「它真正要保护的事实」（例：`discardPreflight…` 出现 2 次
   → 1 次 + 钩子里两条路径共用回调）。

### 第四条纪律：绿的守卫不算证据，**破坏它就红**才算

有了前三条，仍会漏掉最坏的一种：**守卫根本没在守**。它一直绿，因为它的判定条件恰好
总能成立——你只有在故意破坏一次时才发现。

所以本仓把「反向验证」做成常规测试：`guardsBite.test.ts` 对**每个关键守卫**各施加一次
**语义破坏**（删短路、改文案、去掉阻断、塞回 `scroll.y`、改回 `any`、改文档里的文件名…），
断言对应守卫**必须变红**，然后字节级还原。

> 这里刻意不写「共 N 条」：数字会漂（这个套件从 10 条长到 14 条只用了两天）。
> 想知道现在覆盖多少，去读 `guardsBite.test.ts` 的 `CASES`——它是唯一出处。

**脚本类守卫（`scripts/verify-*.mjs`）不在这个套件里**——它们不是 node 测试文件，
`guardsBite` 的 `node --test <guard>` 跑不起来。它们各自需要一份同等性质的破坏自检：
`scripts/verify-reachability-bite.mjs` 注入一条必然横滚的 CSS、重新构建、断言守卫变红，
再字节级还原并断言全绿。因为成本高（两次构建 + 两次守卫 ≈ 6 分钟），它不进 `npm test`，
也不进 CI 主流程——但**「它会不会咬」不能只靠人记得手动验**。

它自己踩过的坑也值得记：
- **`NODE_TEST_CONTEXT` 会让子进程「假绿」**：测试本身跑在 `node --test` 里，该环境变量被
  子进程继承后，子进程按测试子进程协议运行、不用退出码表达失败，于是 `execFileSync`
  永远看不到失败——表现是「明明破坏了，守卫仍然绿」。剥掉该变量才看得到真实结果。
- **路径算错会伪装成「守卫没生效」**：`join(ROOT, 绝对路径)` 会拼出畸形路径，
  报 `ENOENT` 又被当成「子进程失败」判成通过。
- **找不到破坏点必须直接失败**，不能跳过：那意味着重构后这条自检已不覆盖该文件，
  自检本身失效了。

### 第五条纪律：**读源码的测试证明不了「页面能打开」**

2026-11-14 的教训，代价最高的一次：

连接页**整页白屏**（`rootChildren=0`、`bodyText=""`），根因是 React #185
（Maximum update depth exceeded）——`messageApi`、`navigate`、内联对象字面量
这些**每次渲染都换引用**的值进了 `useMemo` / `useCallback` 依赖数组，形成
`render → setState → render` 无限循环。

**当时仓库里有 1059 个前端测试，全部通过。** 因为它们全部读源码文本：

| 当时的验证手段 | 为什么对白屏完全失明 |
|---|---|
| 1059 个契约测试 | 只 `readFileSync` + 正则匹配，**没有一个执行组件** |
| 36 张设计实拍 | 白屏也能**成功产出**一张空白 PNG，退出码还是 0 |
| 几何断言（row=64px / overflow=0） | 在空页面上恰好都成立 |
| `vite build` | 编译通过，运行时才炸 |
| 干净 clone 全量测试 | 跑的是 node 测试，不渲染页面 |

**「截图脚本退出码 0」不等于「页面渲染正常」** —— 一张全白的 PNG 和一张正常的
PNG 在退出码上没有任何区别。这是本仓最贵的一次验证盲区。

补救：`console/scripts/verify-pages-render.mjs`（`npm run verify:pages-render`）
真开 Chrome，对六个路由各断言 6 项：URL 落在被测路由上、root 有子元素、有可见文本、
关键面板节点存在、**存在有实际面积的元素**、无运行时异常。36 项全绿才算过。

它自己也踩过一次坑，值得同记：第一版把路由写成 `#/resources`、`#/links`（凭中文名臆测），
实际是 `#/resource-locator`、`#/platform-links`。hash 落到未知路由后被 ConsoleApp
回退到连接页，于是「有内容/有文本/无异常」三条全绿，**测的却是另一个页面**。
所以现在第一条断言就是「URL 必须落在被测路由上」。

由此得到一条可直接套用的判据：

> **凡「用户能看见」的东西，守卫必须真的看一眼。**
> 编译通过、类型通过、源码匹配通过，都不构成「它能显示」的证据。

### 第六条纪律：**读源码的断言必须先剥注释**

2026-11-18 的教训。本仓的注释文化是「把为什么推翻旧做法写清楚」，
而守卫是读源码文本做正则匹配的——于是同一段文字会同时出现在两处：
**代码里**（该算数）与**解释它的注释里**（不该算数）。

两个方向都会出错：

| 方向 | 表现 | 后果 |
|---|---|---|
| **误伤**（红得没道理） | 负向断言撞上「我们不再写 X」这类注释 | 守卫咬错人，改代码的人被迫删注释或改断言 |
| **假绿**（绿得没道理） | 正向断言只被注释满足 | 守卫给出「有契约」的错觉，真代码早已换写法 |

两天内误伤三次（`role="button"` / `配置路径` / `P3 补齐后可见`），
剥注释后**又暴露 5 条假契约**，其中两条最典型：

- `/label={resourceLocation.label}/` —— 该串只存在于一条 JSX 注释里，
  真代码走的是 `resourceLocation.label === '所在库'` 分支；
- `/重试/` —— 抽屉源里「重试」只出现在三处注释，真实按钮文案是「重新扫描全部来源」。
  守卫一直在拿注释当证据。

**做法**：`console/tests/helpers/sourceText.ts` 的 `stripComments(source)`，
处理整行 `//`、`{/* */}`（可跨行）、`/* */`（可跨行）、`*` 续行；
**不做行尾 `//` 切割**——那会把字符串里的 `http://` 切坏。
它自己有 6 条守卫（`tests/sourceTextHelper.test.ts`），含「行内块注释只摘注释、
不丢同行代码」与「URL 不被误切」——助手写错比不写更危险。

```ts
// 对：读一次，剥一次，全文断言都基于它
const page = stripComments(readFileSync(new URL('../src/pages/X.tsx', import.meta.url), 'utf8'));

// 错：直接拿原文断言——注释会参与匹配
const page = readFileSync(new URL('../src/pages/X.tsx', import.meta.url), 'utf8');
```

> **判据**：任何对源码文本的 `assert.match` / `assert.doesNotMatch`，
> 都要问一句「这段文字出现在注释里算不算数」。答案永远是「不算」——
> 那就先剥注释。写守卫时若发现剥完就红，先别改断言：很可能是它一直在断言注释。

### 第七条纪律：**允许清单与文档里的数字，只能靠「删掉 / 破坏一次」复核**

2026-11-19 一天之内，同一种病走出三种形态：

| 形态 | 表现 | 后果 |
|---|---|---|
| 判据恒真 | 白名单匹配写成「取点之后的片段」，条目改成裸类名后片段成空串，`includes('')` 恒真 | 断言跑了、全绿、一条都没生效 |
| 条目写错 | 把纵向卡片列表 `mcp-key-list` 写成「列多的台账，横滚是常规交互」 | **替真缺陷挡枪**：390 实测溢出 82px 也判成「已知可接受」 |
| 清单说小 | 文档写「可达性四项 / 权限串 8 个」，实际五项 / 11 个 | 来者以为覆盖就这么点；宿主照 8 个接入 → 漏授 3 枚 → 死页 |

三条的共同点：**它们都是「凭印象写下的判断」，而且都长着一副正确的样子。**

做法（每条都可机械执行）：

1. **允许清单逐条删掉跑一次**：删掉后全绿 = 它从来不需要，保持删除；删掉后报红 = 它确实需要，
   把**实测数字**写进注释（哪一档、多少 px）。不要靠读注释或一次性量测——
   2026-11-19 我的探测脚本走错路由，得出「从未触发」的错误结论，删掉后守卫当场报红。
2. **文档里的数字一律由脚本算出**：断言条数 = 路由 × 档位 × 每条断言（`docsGuardListContracts`）；
   权限串个数 = 从 Java 源码扫出的真实集合（`permissionDocsDrift`）。
   人记的数字必然再漂一次——写进文档的那天就开始过期。
3. **判据必须显式拒绝「空输入」**：片段为空、集合为空、正则没匹配到，都要当成**失败**，
   不能当成「没有违规」。元守卫（`guardMetaContracts`）专盯这一类。

> **判据**：任何一条「已知可接受 / 已覆盖 / 共 N 条」的说法，问一句
> 「**把它删掉，守卫会红吗？把数字重算，还对得上吗？**」两个都答不上，它就还只是印象。

### 第八条纪律：**先怀疑自己的笔误，再怀疑判据**

2026-11-19 一天里，同一个症状（「守卫红了」或「该红却没红」）出现了六次，
**没有一次是判据本身写错**，全是我的笔误：

| 笔误 | 症状 | 真相 |
|---|---|---|
| `new URL('../../src/', import.meta.url)` 层级算错 | 判据恒不触发 | 从 `console/scripts/` 往上两级是 **starter 根**，扫的是 `starter/src` |
| `new URL(file, repoRoot)` 把 Windows 路径当 URL base | 判据恒不触发（被 catch 成 false） | base 非法直接抛错，被 `catch { return false }` 吞掉 |
| `read()` vs `READ()` | 测试红了，看着像判据有问题 | 这个文件里的 helper 叫 `READ` |
| PowerShell 里写 `\r\n` / 反引号 | 替换静默没生效，或整段脚本语法错 | 单引号串里反引号是字面量；反引号落进模板字符串会截断整段 |
| 按 `\n` 切 CRLF 文件 | 正则整行不匹配 | `.` **不匹配回车符**，而行尾锚点要求它在末尾之后 |
| `replace(pattern, string)` 的替换串里有美元符+反引号 | 文档被复制了一遍（300 行变 630 行） | 那是「匹配处之前的内容」的特殊模式，不是字面量 |

这六条合起来说明一件事：**判据的「红」与「绿」都可能是笔误造成的，而不是被测对象。**

做法：

1. **判据红了**：先打印它实际读到的值（路径、mtime、匹配到的字符串），确认输入对不对；
   对不上就是笔误，别急着改判据。
2. **判据绿了**：立刻做一次**已知应为红**的破坏。破坏后仍绿，问题在判据或破坏手段，不在产品。
3. **改完判据必复跑两个方向**：一个已知该绿、一个已知该红。
4. 涉及路径时**别在脑子里算层级**——把 `new URL(..., import.meta.url).pathname` 打出来看一眼。
5. **查界面时先打印「容器清单」再断言**。2026-11-19 一个下午在这上面栽了三次：以为兜底是
   `.ant-modal`（其实是 `.ant-drawer`）、以为抽屉里的链接就地展开（其实开了**另一个**模态）、
   以为按钮叫「重新全选」（其实叫「全选 key」）。这三次的共同形状是：
   **`?.click()` 找不到就静默空转，看上去像"行为正确"**。做法：先 `querySelectorAll` 把候选容器
   和按钮文案打印出来，再写断言；`?.click()` 旁边必须有一条「按钮存在吗」的断言。

### 第九条纪律：**每条判据都要配一句「红了怎么办」，否则它会训练人忽略红灯**

2026-11-19 一个下午在「源码比产物新」这条判据上改了四版，前三版都不是「不红」或「不绿」，
而是**红了之后没人能做对的事**：

| 版本 | 用的信号 | 结果 |
|---|---|---|
| ① | `console/src` 最后一次**提交时间** | **假红**：提交不改内容、只推进时间，「先 build 后 commit」差 16 秒就红 |
| ② | 最后一次提交**涉及的文件**的 mtime | **假绿**：下一次提交一冲那些文件就不再被检查（touch 自己提交的文件，守卫照样绿）|
| ③ | 整个 `console/src` 里最新的文件 mtime | 判据对了，但链条**自己拒绝重建**却让人去重建——自相矛盾 |
| ④ | ③ **接进「要不要重建」的判断** | 自洽：源码比产物新 → 就读作「该重建」→ 重建后自然绿 |

判据要满足两件事，缺一条就会退化成噪音：

1. **盯事实本身，不盯它的影子**——文件内容什么时候产生的（mtime / 内容哈希）是事实；
   「提交时间」「提交涉及哪些文件」都是影子，会被无关动作推动。
2. **红了之后必须有一条「做对的事」的路径**，而且这条路径要是**机器能走的**。
   只喊「先 npm run build」而链条自己不 build，等于训练大家看见红灯就绕过去。

写新判据时顺手回答三个问题：**红了说明什么？谁去做？做完之后它会不会自然变绿？**
第三个问题答不上来，说明这条判据还缺一个动作，别急着合。

### 工作台三条禁令（Windows + PowerShell，2026-11-19 各踩三次以上）

上面那张表里的前五条，有一半是同一个原因：**我在这台机器上用 PowerShell 写代码**。
在这个工作台里，这三件事是硬规则——不是风格偏好，是「会静默出错」与「根本不执行」的区别：

| 禁令 | 为什么 | 怎么做 |
|---|---|---|
| **不内联多行 JS**（`node -e "…"` 里再套引号/模板字符串） | PowerShell 先解析一遍：反引号被当转义、`${}` 报空引用、嵌套引号直接语法错。**解析失败时整条命令一行都不执行**——包括你以为已经跑掉的 `npm run build` | 写成 `.mjs` 文件再 `node 文件`；要临时改代码就写一个一次性的改写脚本（本项目已多次这么干） |
| **不用管道截断长时间命令的输出**（`\| Select-Object -First N`） | 读到 N 行就关管道 → 子进程写 stdout 时 EPIPE 崩掉。**脚本被腰斩，而你以为它跑完了** | 输出重定向到文件，再 `Get-Content 文件 \| Select-String 关键字` 看 |
| **改文本不用 PowerShell 字符串替换**（尤其含反引号、`$`、`\r\n`） | 单引号串里的反引号是字面量、`\r\n` 也写字面量；替换串里的 `$` 还有特殊模式 | 用编辑器工具（本仓 AI 用 `edit`）或写 Node 脚本，并且替换串里避免 `$`，或改用替换**函数** |

> 判据：**在 PowerShell 里「看起来跑过了」不算跑过**——要么看退出码，要么看它留下的文件。
这三条之所以单列，是因为它们每次都表现为「结果不对」而不是「命令报错」，
最容易把排查引向错误的方向（我已经因此白查过一整轮）。

> **判据**：这条与第四条纪律是一对——第四条说「绿的守卫不算证据」，
> 这条说「**红的守卫也不算证据**」。两个方向都要用已知答案校准。

---

## 9. 产品化纪律（改 console 前端 / web 端点 / core·catalog 服务必读）

> 源自产品化四轮迭代定下的规约（原文档随 2.0.100 清档，结论常驻于此）。
> 每条都可对照代码锚点。

**下一步可达性（最高原则）**——任何界面状态不允许是死胡同：

- 空态要解释**为什么空**（目录构成 / 来源停用 / 权限不足）并给出动作（调整筛选、刷新、
  去登记来源）；错误态必须有**真的能重试**的入口；终态必须带「重试 / 关闭」动作
  （锚点：`connectionProgress.ts` 的 `retryAction`）。
- **文案承诺必须真实**：写了「已按最新结果更新」就必须真的更新了；做不到的不写。

**兜底渲染三问**——新增任何兜底 / 默认渲染分支，先自问「它会不会掩盖失败」：

1. 拿不准就把未知状态渲染为「未知状态 + 原始枚举值」，禁止美化成成功样。
2. 终态文案必须区分 COMPLETED / PARTIAL / FAILED / CANCELLED 四态，非成功终态一律带
   `retryAction`。
3. 新增状态枚举时，必须审查它落入哪个渲染分支（写进 checklist）。

**测试锁定形态**：

- 契约测试锚定**完整语句**（含结构特征）而非散片段；同一断言点 `assert.match` +
  `assert.doesNotMatch` **双锁防回退**；断言绑定 helper 名而非字面表达式。
- **元验证必做**：新增断言后临时回退被测代码确认测试变红再恢复——不变红的断言是假命中。
- 后端对应物：mapper / 配置的 `*ContractTest`（读资源文件锚定关键片段）。

**浏览器验收方法论**：

- MutationObserver 帧取证优先于截图；PASS 必须附帧序列证据，不允许「我看了眼没问题」。
- 环境限制必须声明（只能给代码级证据时写明「仅代码级证据 + 锚点行号」）。
- 验收清单必须包含**至少一次真实长任务全生命周期观察**（QUEUED → RUNNING → 终态 →
  重试链路）——「功能从未可用但被 UI 掩盖」类缺陷只能靠真实点击发现。

## 10. 提交纪律：**验证与提交分开两步**

2026-11-19 我违反了这条，写法是这样的：

```bash
npm test | tail -5 ; git commit -m "..."   # ← 把跑测试和提交写进同一条命令
```

输出里明明有 `fail 3`，我还是提交了——因为**「顺手跑一下」不是「验证」**。
三条红在下一个提交里才被看见，而那三条正好都在指我前一版改漏的地方
（死锚点、跨文档叫法、断言原文）。

**做法**：跑全量 → **看结果** → 再提交。写进一条命令，就等于把中间那步删掉。

**为什么不自动化**：本机 git-bash 里 `node` 不在 PATH（实测 `command -v node` 为空），
在 pre-commit 里跑测试会**静默跳过**——那比没有钩子更糟，因为它给出「已验证」的假象。
现有 pre-commit 只做红线文件拦截（日志/截图/凭据），那是它能可靠做的事。
真要自动化，得先解决钩子里的 node 解析（绝对路径 + 版本探测 + 缺依赖时降级为警告），
在那之前这条只能是纪律，不能假装是门禁。

> **判据**：提交前问一句「我**看过**测试结果了吗？」——不是「我跑过」。
## 发布

```bash
cd <starter-目录>
mvn clean deploy
```

自带全量测试。上传后核字节 —— 查刚打出的产物，确认你改的类/资源真在里面：

```bash
unzip -l target/<artifactId>-<version>.jar | grep <你改的类或资源>
```

也可核本地仓里的副本。**注意本地仓不一定在 `~/.m2/repository`** —— 以
`~/.m2/settings.xml` 的 `<localRepository>` 为准；`~/.m2/repository` 常是过期残留，
拿它核字节会误判「字节没更新」。
