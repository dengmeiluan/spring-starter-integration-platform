# infrastructure-demo-host

最小宿主示例：证明 **「接入 infrastructure starter = 引依赖 + 配置」**，且可 **独立运行**
（mode=console + H2 + flyway 关闭），无需其他业务宿主即可跑基础设施控制台与 MCP 外部接入。

> 参考 ES 工作台的 `examples/demo-host` 教学形态。

## 文件教学表（每文件教什么）

| 文件 | 教什么 |
|---|---|
| `pom.xml` | 使用 Java 21 与 `spring-boot-starter-parent:3.4.13`，依赖 `infrastructure-spring-boot-starter:3.0.0.RELEASE` + `spring-boot-starter-web` + `h2`；本模块是**可运行 app**（保留 repackage，区别于库 jar 的 `skip=true`） |
| `src/main/java/io/github/dengmeiluan/demohost/DemoHostApplication.java` | 普通 `@SpringBootApplication`；放在 **io.github.dengmeiluan.demohost**（不在 `io.github.dengmeiluan.infra` 下，避免被 starter 的 `@ComponentScan("io.github.dengmeiluan.infra")` 扫到主类） |
| `src/main/resources/application.yml` | `infrastructure.enabled=true` + `mode=console`（内置鉴权，见 仓库 [docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md)「运行模式」一节）+ `flyway.enabled=false`（用 H2，不跑 PG、不触发 pg_search 探针）+ H2 数据源 + `infrastructure.mcp.enabled=true` 与示例 key |
| `src/test/java/.../DemoHostBootTest.java` | 零接线启动冒烟：上下文加载、console 鉴权 bean 就位、MCP 端点就位 |

## 运行

```bash
# 从本目录（infrastructure-demo-host/）开始，逐条执行。

# 1) 先构建 console 产物（starter 的 process-resources 阶段会校验它存在）
cd ../infrastructure-spring-boot-starter/console && npm ci && npm run build

# 2) 安装 starter 到本地仓（本仓无聚合 pom，需各自构建）
#    参数名是 console.build.skip（点号），不是 console-build-skip——
#    写错会被 Maven 静默忽略，于是构建仍会去跑 npm run build。
cd .. && mvn -DskipTests -Dconsole.build.skip=true install

# 3) 回到本目录，跑启动冒烟（Java 21 + Spring Boot 3.4.13）
cd ../infrastructure-demo-host && mvn test
```

> **不要加 `-o`（离线）**：第一次跑时本地仓还没有 starter 的依赖，
> 离线模式会直接失败。这个坑很隐蔽——本机有缓存时看不出来，换台机器就炸。
>
> 想直接起服务用 `mvn spring-boot:run`，或先 `mvn package` 再 `java -jar target/*.jar`。
> 本模块的 pom **保留 repackage**（与库 jar 的 `skip=true` 相反），所以打出来是可执行的 fat jar。

启动后：
- 控制台：`http://localhost:8080/infrastructure-console/index.html#/platform-links`
- MCP 发现：`GET http://localhost:8080/mcp`
- MCP 调用（示例 key `demo-token`，权限见 application.yml）：
  ```bash
  curl -s -X POST http://localhost:8080/mcp -H 'content-type: application/json' \
    -H 'Authorization: Bearer demo-token' \
    -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
  ```

## 生产接入（mode=client）

把 `mode: console` 去掉（默认 `client`），宿主提供 `InfrastructureSecurityContext` 实现 Bean
（+ 可选 `InfrastructureAuditLogger` / `InfrastructureCache`），并配真实 PG + pg_search。详见 starter
`README.md` / `AGENTS.md`。

## 安全

`mode=console` 的内置鉴权授予全部 `infra:*` 权限，**仅限独立/本机/演示**。生产宿主一律 `mode=client`
并实现宿主 SPI。
