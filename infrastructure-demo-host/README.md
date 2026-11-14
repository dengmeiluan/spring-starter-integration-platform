# infrastructure-demo-host

最小宿主示例：证明 **「接入 infrastructure starter = 引依赖 + 配置」**，且可 **独立运行**
（mode=console + H2 + flyway 关闭），免 quotehub 亦可跑三中心控制台与 MCP 外部接入。

> 参考 ES 工作台的 `examples/demo-host` 教学形态。

## 文件教学表（每文件教什么）

| 文件 | 教什么 |
|---|---|
| `pom.xml` | 继承 `spring-boot-starter-parent:2.7.18`，依赖 `infrastructure-spring-boot-starter` + `spring-boot-starter-web` + `h2`；本模块是**可运行 app**（保留 repackage，区别于库 jar 的 `skip=true`） |
| `src/main/java/io/github/dengmeiluan/demohost/DemoHostApplication.java` | 普通 `@SpringBootApplication`；放在 **io.github.dengmeiluan.demohost**（不在 `io.github.dengmeiluan.infra` 下，避免被 starter 的 `@ComponentScan("io.github.dengmeiluan.infra")` 扫到主类） |
| `src/main/resources/application.yml` | `infrastructure.enabled=true` + `mode=console`（内置鉴权，见 starter `docs/MODES.md`）+ `flyway.enabled=false`（用 H2，不跑 PG、不触发 pg_search 探针）+ H2 数据源 + `infrastructure.mcp.enabled=true` 与示例 key |
| `src/test/java/.../DemoHostBootTest.java` | 零接线启动冒烟：上下文加载、console 鉴权 bean 就位、MCP 端点就位 |

## 运行

```bash
# 先安装 starter 到本地仓（本仓无聚合 pom，需各自构建）
cd ../infrastructure-spring-boot-starter && mvn -o -DskipTests -Dconsole-build-skip=true install
# 再跑本示例
cd ../infrastructure-demo-host && mvn -o test        # 启动冒烟
mvn -o spring-boot:run                                # 独立运行
```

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
