# 贡献者

## 维护者

| 角色 | 人 | 关注面 |
|---|---|---|
| 维护者 | 邓美銮（[@dengmeiluan](https://github.com/dengmeiluan)） | 全部 |

## 贡献方式

欢迎任何形式的贡献：报告问题、提建议、改文档、写测试、加来源接入。
动手前请读 [CONTRIBUTING.md](./CONTRIBUTING.md)——那里不是「格式要求」，
而是**这个仓踩过的坑与对应约定**，读完能省掉大量返工。

### 三条特别值得先读的

1. **仓根没有 Maven pom，这是有意设计**。在本仓根跑 `mvn` 一定失败。
   每个 starter 是并列目录、互不引用，各自继承 `spring-boot-starter-parent`。
   请 `cd <starter>` 再跑，不要「顺手」建聚合 pom。
2. **库 jar 必须关掉 repackage**（`<skip>true</skip>`）。
   一旦被 repackage，类会被塞进 `BOOT-INF/classes/`，宿主引入后**一个类都找不到**。
   CI 的 `jar-contract` 作业会拦住这种提交。
3. **前端结构债：三类问题、五条纪律**（CONTRIBUTING §8）。
   那里写着本仓最贵的一类 bug 是怎么产生的，以及为什么「绿的守卫不算证据」。

### 加一个新来源

多数情况下**不需要改核心代码**：写一个 `InfrastructureConnectionProvider`
（能解析连接坐标）与可选的一个 `ResourceScanner`（能枚举资源），
再在 yml 里登记来源与匹配规则即可。见 [docs/SPI-CONTRACT.md](./docs/SPI-CONTRACT.md)。

### 提 PR 前请确认

```bash
cd infrastructure-spring-boot-starter
mvn -o clean test                              # 后端
cd console && node --test tests/*.test.ts      # 前端契约
```

- 后端当前 **3456** 个测试、console 当前 **1029** 个契约测试，都应为 0 失败
- 新增守卫请附带**破坏它就红**的实证（见 `console/tests/guardsBite.test.ts` 的写法）
- 不要提交截图、日志、压缩包、凭据文件（pre-commit 钩子会拦）

## 设计来源

本项目的分层与约定受以下工作影响：

- Spring Boot 的 **auto-configuration + starter** 模式（约定优先于配置）
- MCP（Model Context Protocol）的工具面设计
- Nacos / Kubernetes 式的**声明式来源登记**思路
- 《Designing Data-Intensive Applications》里关于「目录与发现」的讨论

## 感谢

如果你用了这个项目并发现了问题，那个 issue 本身就是贡献——
这个仓里几乎每条「为什么这么写」的注释，背后都是一次真实故障。
