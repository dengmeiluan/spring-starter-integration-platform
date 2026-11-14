# 服务配置中心（Nacos 配置文件浏览）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新增「服务配置中心」——按 命名空间 → 分组 → Data ID 浏览 Nacos 配置文件并读取完整原文，同时提供页面与 MCP `infra_config_center` 两条访问路径。

**Architecture:** 后端新增独立的 `configcenter` 包：properties（`infrastructure.config-center.*`）+ service（编排 `MseNacosGateway.listNamespaces`、`NacosDataPlaneClient.listConfigs/getConfigContent`，**不经任何解析器**）+ controller（`/api/infrastructure/config-center/*`，只读，`infra:config:view`）+ 三个 VO；MCP 侧在 `McpToolRegistry` 注册 `infra_config_center` 并在 `McpToolInvoker` 分发到同一 service。前端新增 `#/config-center` 路由页，沿用坐标台三件套（页头/读数带/目录行列表 + 抽屉原文）。

**Tech Stack:** Java 8 / Spring Boot（starter 既有栈）、MyBatis 无关、JUnit4 + Mockito；React 19 + antd 6 + vite 7（console 既有栈）、`node --test` 契约测试。

**Spec:** `docs/superpowers/specs/2026-11-13-service-config-center-design.md`

## Global Constraints

- 版本形态 `x.y.z.RELEASE`；`spring-boot-maven-plugin` 必须保留 `<skip>true</skip>`。
- 只在 `infrastructure-spring-boot-starter/` 目录内 `mvn`；仓根无聚合 pom（有意设计）。
- console 产物不入库；构建前需 `npm run build`（或让 exec 代跑）。
- 源码编辑一律走 edit/write 工具或 Node 脚本，**绝不用 PowerShell 管道读写源码**（会毁中文）。
- 新增端点全部 `GET` + `@PreAuthorize("hasAuthority('infra:config:view')")` + `noStore(...)`。
- 配置项前缀固定 `infrastructure.config-center`，`enabled` 默认 `false`（`@ConditionalOnProperty` 装配）。
- 命名空间可见性默认 `scope: REGISTERED`；`ALL` 模式必须在响应里带 `scope` 字段。
- 失败语义：未登记/不存在 → `404 NAMESPACE_NOT_VISIBLE`；数据面超时 → `504 DATA_PLANE_TIMEOUT`；**绝不把失败渲染成空列表**。
- 原文不做打码（用户明确选择）；页面必须标出分组可见性（public / 非 public）。
- console 契约测试基线：`node --test tests/*.test.ts` 必须 904+ 全绿；每轮新增断言只能增加不能放宽既有断言强度。
- 提交信息用中文 `feat(infra): …` / `test(console): …` 格式（与仓内既有风格一致）。

## Review Focus

1. **数据面超时被渲染成「该命名空间没有配置」**——用户会得出「配置丢了」的错误结论；期望：显式的加载失败态 + 重试。
2. **某个 Data ID 在 Nacos 上存在但配置中心看不到**（被解析器过滤、被分组白名单误杀）——期望：只要是可见命名空间内的 Data ID 就一定列出来。
3. **`scope: ALL` 下未登记命名空间的内容出现在页面/MCP 响应里却没有任何标记**——期望：响应与页面都明确标出「范围=全部（含未登记）」。
4. **超大配置文件把抽屉卡死**——期望：超过阈值的原文被截断且页面明示「已截断」。
5. **`namespaceId` 被当作可信入参直接拼进数据面请求**——期望：只允许已解析出的可见命名空间，未登记的 id 一律 `404 NAMESPACE_NOT_VISIBLE`。

---

### Task 1: 配置中心 properties（开关 + 命名空间可见性 + 分组限制）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureConfigCenterProperties.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureModuleProperties.java`（挂上 `configCenter` 字段）
- Test: `src/test/java/io/github/dengmeiluan/infra/config/InfrastructureConfigCenterPropertiesTest.java`

**Interfaces:**
- Produces:
  - `InfrastructureConfigCenterProperties`（`@Getter @Setter`）：`boolean enabled`（默认 `false`）、
    `ConfigCenterScope scope`（默认 `REGISTERED`）、`List<Namespace> namespaces`、`List<String> groups`
  - 嵌套静态类 `InfrastructureConfigCenterProperties.Namespace`：`String namespaceId`、`String namespaceName`、`String environment`
  - `enum ConfigCenterScope { REGISTERED, ALL }`（同文件内 public 枚举）
  - `InfrastructureModuleProperties#getConfigCenter()` 返回上述类型

- [ ] **Step 1: Write the failing test**

```java
public class InfrastructureConfigCenterPropertiesTest {
    @Test
    public void defaultsToDisabledAndRegisteredScope() {
        InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
        assertFalse(props.isEnabled());
        assertEquals(ConfigCenterScope.REGISTERED, props.getScope());
        assertTrue(props.getNamespaces().isEmpty());
        assertTrue(props.getGroups().isEmpty());
    }

    @Test
    public void nullCollectionsNeverEscapeAsNull() {
        InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
        props.setNamespaces(null);
        props.setGroups(null);
        assertNotNull(props.getNamespaces());
        assertNotNull(props.getGroups());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=InfrastructureConfigCenterPropertiesTest test`
Expected: 编译失败，`InfrastructureConfigCenterProperties` 不存在

- [ ] **Step 3: 实现 properties**

字段与 setter 语义：`setNamespaces(null)` / `setGroups(null)` 归一化为空列表（沿用 `InfrastructureModuleProperties` 既有写法）。
在 `InfrastructureModuleProperties` 增加：

```java
private InfrastructureConfigCenterProperties configCenter = new InfrastructureConfigCenterProperties();

public InfrastructureConfigCenterProperties getConfigCenter() { return configCenter; }

public void setConfigCenter(InfrastructureConfigCenterProperties configCenter) {
    this.configCenter = configCenter == null ? new InfrastructureConfigCenterProperties() : configCenter;
}
```

同时在 `InfrastructureModuleProperties#validateNacosDataPlaneInstances` 之后补一个
`validateConfigCenter()`：当 `configCenter.enabled && scope == REGISTERED && namespaces.isEmpty()`
时抛 `IllegalStateException`，报文 `"infrastructure.config-center 已启用但未登记任何命名空间；请配置 namespaces 或将 scope 置为 ALL"`。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=InfrastructureConfigCenterPropertiesTest test`
Expected: PASS（tests run 2, failures 0）

- [ ] **Step 5: Commit**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureConfigCenterProperties.java \
        infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureModuleProperties.java \
        infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/config/InfrastructureConfigCenterPropertiesTest.java
git commit -m "feat(infra): 服务配置中心配置项与命名空间可见性开关"
```

---

### Task 2: 三个 VO + 错误码

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureConfigNamespaceVO.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureConfigEntryVO.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureConfigContentVO.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureConfigCenterErrorCode.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/vo/InfrastructureConfigCenterVoTest.java`

**Interfaces:**
- Produces:
  - `InfrastructureConfigNamespaceVO { String namespaceId; String namespaceName; String environment; int configCount; String scope; }`（Lombok `@Value @Builder` 或 `@Data`，与包内既有 VO 一致）
  - `InfrastructureConfigEntryVO { String dataId; String group; String format; boolean publicGroup; Long sizeBytes; }`
  - `InfrastructureConfigContentVO { String namespaceId; String group; String dataId; String format; String content; long sizeBytes; boolean truncated; boolean publicGroup; }`
  - `InfrastructureConfigCenterErrorCode` 枚举：`NAMESPACE_NOT_VISIBLE("NAMESPACE_NOT_VISIBLE")`、`DATA_PLANE_TIMEOUT("DATA_PLANE_TIMEOUT")`、`CONFIG_NOT_FOUND("CONFIG_NOT_FOUND")`，带 `getCode()`

- [ ] **Step 1: Write the failing test**

```java
public class InfrastructureConfigCenterVoTest {
    @Test
    public void namespaceVoCarriesScopeSoCallersKnowIfTheySeeEverything() {
        InfrastructureConfigNamespaceVO vo = InfrastructureConfigNamespaceVO.builder()
                .namespaceId("n1").namespaceName("qa").environment("qa")
                .configCount(12).scope("REGISTERED").build();
        assertEquals("REGISTERED", vo.getScope());
        assertEquals(12, vo.getConfigCount());
    }

    @Test
    public void errorCodesAreStableIdentifiers() {
        assertEquals("NAMESPACE_NOT_VISIBLE", InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE.getCode());
        assertEquals("DATA_PLANE_TIMEOUT", InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT.getCode());
        assertEquals("CONFIG_NOT_FOUND", InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND.getCode());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=InfrastructureConfigCenterVoTest test`
Expected: 编译失败，VO 不存在

- [ ] **Step 3: 实现三个 VO 与错误码枚举**

`sizeBytes` 在 `InfrastructureConfigEntryVO` 用包装类型 `Long`（数据面不返回时为 `null`，**不得填 0**）；
`InfrastructureConfigContentVO.sizeBytes` 用 `long`（读到内容后必定可知）。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=InfrastructureConfigCenterVoTest test`
Expected: PASS（tests run 2, failures 0）

- [ ] **Step 5: Commit**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureConfig*.java \
        infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureConfigCenterErrorCode.java \
        infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/vo/InfrastructureConfigCenterVoTest.java
git commit -m "feat(infra): 服务配置中心 VO 与错误码"
```

---

### Task 3: service 接口 + 命名空间解析（scope 两模式）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/configcenter/InfrastructureConfigCenterService.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/configcenter/DefaultInfrastructureConfigCenterService.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureModuleProperties.java`（如尚缺 `getNacosDataPlaneInstances` 的默认实例键约定，按既有 `nacosDataPlaneInstances` 取第一个实例；**不新增实例来源**）
- Test: `src/test/java/io/github/dengmeiluan/infra/configcenter/ConfigCenterNamespaceResolutionTest.java`

**Interfaces:**
- Consumes: `InfrastructureConfigCenterProperties`（Task 1）、`InfrastructureConfigNamespaceVO`（Task 2）、`MseNacosGateway#listNamespaces(AliyunCredentialDomain, String regionId, String instanceId)`、`InfrastructureModuleProperties#getNacosDataPlaneInstances()`
- Produces:
  - `InfrastructureConfigCenterService` 三方法：
    - `List<InfrastructureConfigNamespaceVO> listNamespaces()`
    - `PageResult<InfrastructureConfigEntryVO> listConfigs(String namespaceId, String group, String keyword, int pageNum, int pageSize)`
    - `InfrastructureConfigContentVO getConfig(String namespaceId, String group, String dataId)`
  - `DefaultInfrastructureConfigCenterService` 构造器注入 `InfrastructureConfigCenterProperties`、`InfrastructureModuleProperties`、`MseNacosGateway`、`NacosDataPlaneClient`

- [ ] **Step 1: Write the failing test**

```java
public class ConfigCenterNamespaceResolutionTest {
    private MseNacosGateway gateway;
    private DefaultInfrastructureConfigCenterService service;
    private InfrastructureConfigCenterProperties props;

    @Before
    public void setUp() {
        gateway = mock(MseNacosGateway.class);
        props = new InfrastructureConfigCenterProperties();
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(singleInstance("mse-1", "cn-hangzhou"));
        service = new DefaultInfrastructureConfigCenterService(props, module, gateway, mock(NacosDataPlaneClient.class));
    }

    @Test
    public void registeredScopeOnlyReturnsRegisteredNamespaces() {
        props.setEnabled(true);
        props.setScope(ConfigCenterScope.REGISTERED);
        props.setNamespaces(Arrays.asList(ns("n-qa", "qa", "qa")));

        List<InfrastructureConfigNamespaceVO> result = service.listNamespaces();

        assertEquals(1, result.size());
        assertEquals("n-qa", result.get(0).getNamespaceId());
        assertEquals("REGISTERED", result.get(0).getScope());
        verifyNoInteractions(gateway);   // 登记制不查控制面
    }

    @Test
    public void allScopeDiscoversFromGatewayAndMarksResponseAsAll() {
        props.setEnabled(true);
        props.setScope(ConfigCenterScope.ALL);
        when(gateway.listNamespaces(any(), anyString(), anyString()))
                .thenReturn(Arrays.asList(new MseNamespace("n1", "qa"), new MseNamespace("n2", "prd")));

        List<InfrastructureConfigNamespaceVO> result = service.listNamespaces();

        assertEquals(2, result.size());
        assertEquals("ALL", result.get(0).getScope());
    }

    @Test
    public void unregisteredNamespaceIdIsRejectedWithNamespaceNotVisible() {
        props.setEnabled(true);
        props.setScope(ConfigCenterScope.REGISTERED);
        props.setNamespaces(Arrays.asList(ns("n-qa", "qa", "qa")));

        try {
            service.listConfigs("n-not-registered", null, null, 1, 50);
            fail("expected InfrastructureCatalogException");
        } catch (InfrastructureCatalogException ex) {
            assertEquals("NAMESPACE_NOT_VISIBLE", ex.getCode());
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=ConfigCenterNamespaceResolutionTest test`
Expected: 编译失败，service 不存在

- [ ] **Step 3: 实现 service 的命名空间解析与校验**

要点（不写具体方法体，实现者按签名写）：
- `listNamespaces()`：`REGISTERED` 只映射 props 里的登记项（`configCount` 先填 0，Task 4 补计数）；`ALL` 调 `gateway.listNamespaces` 并把 `showName` 映射到 `namespaceName`；
- 所有方法入口先调私有 `requireVisibleNamespace(namespaceId)`：不在可见集合内抛
  `new InfrastructureCatalogException(InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE)`；
- `pageNum <= 0` 归一为 1，`pageSize` 夹到 `[1, 200]`。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=ConfigCenterNamespaceResolutionTest test`
Expected: PASS（tests run 3, failures 0）

- [ ] **Step 5: Commit**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/configcenter/ \
        infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/configcenter/ConfigCenterNamespaceResolutionTest.java
git commit -m "feat(infra): 服务配置中心命名空间解析（登记制/自动发现）"
```

---

### Task 4: 列文件 + 读原文（直通，不解析）

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/configcenter/DefaultInfrastructureConfigCenterService.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/configcenter/ConfigCenterReadTest.java`

**Interfaces:**
- Consumes: `NacosDataPlaneClient#listConfigs(AliyunCredentialDomain, String, String, String, String, int, int)`、`#getConfigContent(AliyunCredentialDomain, String, String, String, String, String)`
- Produces: `listConfigs` / `getConfig` 的完整实现；`getConfig` 对超过 `512 * 1024` 字符的内容截断并置 `truncated=true`

- [ ] **Step 1: Write the failing test**

```java
public class ConfigCenterReadTest {
    // 复用 Task 3 的 setUp 形状
    @Test
    public void everyDataIdOnTheServerIsListedEvenIfNoParserUnderstandsIt() {
        when(client.listConfigs(any(), anyString(), anyString(), eq("n-qa"), isNull(), anyInt(), anyInt()))
                .thenReturn(Arrays.asList(new NacosConfigMetadata("weird.bin", "DEFAULT_GROUP", "UNKNOWN")));
        PageResult<InfrastructureConfigEntryVO> page = service.listConfigs("n-qa", null, null, 1, 50);
        assertEquals(1, page.getRecords().size());
        assertEquals("weird.bin", page.getRecords().get(0).getDataId());
    }

    @Test
    public void publicGroupIsFlaggedSoThePageCanLabelVisibility() {
        when(client.listConfigs(any(), anyString(), anyString(), eq("n-qa"), isNull(), anyInt(), anyInt()))
                .thenReturn(Arrays.asList(
                        new NacosConfigMetadata("a.properties", "DEFAULT_GROUP", "PROPERTIES"),
                        new NacosConfigMetadata("b.properties", "ORDER_GROUP", "PROPERTIES")));
        List<InfrastructureConfigEntryVO> records = service.listConfigs("n-qa", null, null, 1, 50).getRecords();
        assertTrue(records.get(0).isPublicGroup());
        assertFalse(records.get(1).isPublicGroup());
    }

    @Test
    public void oversizedContentIsTruncatedAndSaysSo() {
        char[] big = new char[600 * 1024];
        Arrays.fill(big, 'x');
        when(client.getConfigContent(any(), anyString(), anyString(), eq("n-qa"), eq("DEFAULT_GROUP"), eq("big.yml")))
                .thenReturn(new String(big));
        InfrastructureConfigContentVO vo = service.getConfig("n-qa", "DEFAULT_GROUP", "big.yml");
        assertTrue(vo.isTruncated());
        assertEquals(512 * 1024, vo.getContent().length());
    }

    @Test
    public void dataPlaneTimeoutSurfacesAsTimeoutNotEmptyList() {
        when(client.listConfigs(any(), anyString(), anyString(), eq("n-qa"), isNull(), anyInt(), anyInt()))
                .thenThrow(new InfrastructureCatalogException(InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT));
        try {
            service.listConfigs("n-qa", null, null, 1, 50);
            fail("expected exception");
        } catch (InfrastructureCatalogException ex) {
            assertEquals("DATA_PLANE_TIMEOUT", ex.getCode());
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=ConfigCenterReadTest test`
Expected: FAIL（`listConfigs` 尚未实现 / 直接返回空）

- [ ] **Step 3: 实现 listConfigs / getConfig**

`publicGroup` 判定：分组名等于 `DEFAULT_GROUP`（忽略大小写）即 `true`。
超时映射：捕获数据面 `IOException`/`RuntimeException` 中的超时类型，转
`InfrastructureCatalogException(DATA_PLANE_TIMEOUT)`；其他数据面错误转 `CONFIG_NOT_FOUND`（单份读取）或原样上抛（列表）。
**不得 catch 后返回空集合**。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=ConfigCenterReadTest test`
Expected: PASS（tests run 4, failures 0）

- [ ] **Step 5: Commit**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/configcenter/ \
        infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/configcenter/ConfigCenterReadTest.java
git commit -m "feat(infra): 服务配置中心列文件与原文读取（直通不解析）"
```

---

### Task 5: controller（三个只读端点 + 审计）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/web/InfrastructureConfigCenterController.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/*AutoConfiguration.java`（装配 service bean，`@ConditionalOnProperty(prefix="infrastructure.config-center", name="enabled", havingValue="true")`）
- Test: `src/test/java/io/github/dengmeiluan/infra/web/InfrastructureConfigCenterControllerTest.java`

**Interfaces:**
- Consumes: `InfrastructureConfigCenterService`（Task 3/4）、`InfrastructureAuditEnrichment`、`InfrastructureAuditDigestService`
- Produces: 三个端点
  - `GET /api/infrastructure/config-center/namespaces` → `Result<List<InfrastructureConfigNamespaceVO>>`
  - `GET /api/infrastructure/config-center/configs?namespaceId&group&keyword&pageNum&pageSize` → `Result<PageResult<InfrastructureConfigEntryVO>>`
  - `GET /api/infrastructure/config-center/config?namespaceId&group&dataId` → `Result<InfrastructureConfigContentVO>`

- [ ] **Step 1: Write the failing test**

```java
public class InfrastructureConfigCenterControllerTest {
    @Test
    public void namespacesRequiresConfigViewAuthority() {
        // 断言类上有 @PreAuthorize("hasAuthority('infra:config:view')")，三个方法各自也有
        assertTrue(InfrastructureConfigCenterController.class
                .getAnnotation(PreAuthorize.class) == null
                || InfrastructureConfigCenterController.class.getAnnotation(PreAuthorize.class).value().contains("infra:config:view"));
        for (Method m : InfrastructureConfigCenterController.class.getDeclaredMethods()) {
            if (!m.isAnnotationPresent(GetMapping.class)) continue;
            assertNotNull(m.getAnnotation(PreAuthorize.class), m.getName() + " 缺少权限注解");
            assertTrue(m.getAnnotation(PreAuthorize.class).value().contains("infra:config:view"));
        }
    }

    @Test
    public void auditResourceNeverCarriesConfigContent() {
        // getConfig 的审计串只含命名空间/分组/Data ID，不含原文
        when(service.getConfig("n-qa", "DEFAULT_GROUP", "a.properties"))
                .thenReturn(contentVo("n-qa", "DEFAULT_GROUP", "a.properties", "secret=xyz"));
        controller.config("n-qa", "DEFAULT_GROUP", "a.properties", request());
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(enrichment, atLeastOnce()).setResource(captor.capture());
        for (String resource : captor.getAllValues()) {
            assertFalse(resource.contains("secret=xyz"), "审计串泄露了配置原文");
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=InfrastructureConfigCenterControllerTest test`
Expected: 编译失败，controller 不存在

- [ ] **Step 3: 实现 controller**

每个方法：`InfrastructureRequestFieldGuard.requireOnly(request, ...)` → 设 `auditEnrichment.setResource("action=…;status=STARTED")`
→ 调 service → 设 `...;status=SUCCESS` → `noStore(Result.ok(result))`。
`getConfig` 的审计串形如 `action=CONFIG;namespace=n-qa;group=DEFAULT_GROUP;dataId=a.properties;status=SUCCESS`，
**Data ID 过长时用 `auditDigestService.digestKeyword(dataId)` 摘要**，绝不带 content。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=InfrastructureConfigCenterControllerTest test`
Expected: PASS（tests run 2, failures 0）

- [ ] **Step 5: Commit**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructureConfigCenterController.java \
        infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/ \
        infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/web/InfrastructureConfigCenterControllerTest.java
git commit -m "feat(infra): 服务配置中心只读端点与审计"
```

---

### Task 6: MCP 工具 `infra_config_center`

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/mcp/McpToolRegistry.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/mcp/McpToolInvoker.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureMcpAutoConfiguration.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/mcp/McpConfigCenterToolTest.java`

**Interfaces:**
- Consumes: `InfrastructureConfigCenterService`（Task 3/4）
- Produces: `infra_config_center` 工具，actions `list-namespaces` / `list-configs` / `get-config`，`readOnly=true`
  - 权限：三个 action 都要求 `infra:config:view`（常量 `McpToolInvoker.CONFIG_CENTER_VIEW`）
  - 无写动作（`requireWrite` 一次都不出现在该工具分支）

- [ ] **Step 1: Write the failing test**

```java
public class McpConfigCenterToolTest {
    @Test
    public void registryExposesThreeReadOnlyActions() {
        McpToolDefinition def = new McpToolRegistry().get("infra_config_center");
        assertNotNull(def);
        assertTrue(def.isReadOnly());
        assertEquals(new LinkedHashSet<>(Arrays.asList("list-namespaces", "list-configs", "get-config")),
                new LinkedHashSet<>(def.getActions()));
    }

    @Test
    public void invokingWithoutConfigViewPermissionIsDenied() {
        try {
            invoker.invoke(principal(/* 无 infra:config:view */), "infra_config_center", "list-namespaces", new LinkedHashMap<>());
            fail("expected McpException");
        } catch (McpException ex) {
            // fail-closed
        }
    }

    @Test
    public void listNamespacesCarriesScopeFromService() {
        Object result = invoker.invoke(principalWith("infra:config:view"), "infra_config_center", "list-namespaces", new LinkedHashMap<>());
        assertTrue(String.valueOf(result).contains("scope"));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=McpConfigCenterToolTest test`
Expected: FAIL（工具未注册）

- [ ] **Step 3: 实现注册与分发**

`McpToolRegistry` 构造器末尾按既有 `register(...)` 形状追加一条；`McpToolInvoker` 构造器多一个
`InfrastructureConfigCenterService` 参数并对 `infra_platform_links`/`infra_connections`/`infra_resources`
分支之后追加 `infra_config_center` 分支；`InfrastructureMcpAutoConfiguration#mcpToolDispatcher` 同步传参。
**向后兼容**：为 `McpToolInvoker` 保留一个「不含 configCenter」的旧构造器（委托给新构造器，传 `null`），
`infra_config_center` 分支在 service 为 null 时抛 `McpException.actionUnsupported`——避免宿主自定义 dispatcher 编译断裂。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd infrastructure-spring-boot-starter && mvn -o -q -Dtest=McpConfigCenterToolTest test`
Expected: PASS（tests run 3, failures 0）

- [ ] **Step 5: Commit**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/ \
        infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureMcpAutoConfiguration.java \
        infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/McpConfigCenterToolTest.java
git commit -m "feat(infra): MCP infra_config_center 工具（三个只读 action）"
```

---

### Task 7: 前端 API 客户端 + 类型

**Files:**
- Create: `console/src/api/configCenter.ts`
- Test: `console/tests/configCenterApi.test.ts`

**Interfaces:**
- Produces:
  - `interface ConfigNamespace { namespaceId: string; namespaceName: string; environment: string | null; configCount: number; scope: 'REGISTERED' | 'ALL' }`
  - `interface ConfigEntry { dataId: string; group: string; format: string; publicGroup: boolean; sizeBytes: number | null }`
  - `interface ConfigContent { namespaceId: string; group: string; dataId: string; format: string; content: string; sizeBytes: number; truncated: boolean; publicGroup: boolean }`
  - `listConfigNamespaces(): Promise<ConfigNamespace[]>`
  - `listConfigEntries(params: { namespaceId: string; group?: string; keyword?: string; pageNum: number; pageSize: number }): Promise<{ records: ConfigEntry[]; total: number }>`
  - `getConfigContent(params: { namespaceId: string; group: string; dataId: string }): Promise<ConfigContent>`
  - 三者都走既有 `request` 封装（`console/src/api/request.ts`），路径前缀 `/api/infrastructure/config-center`

- [ ] **Step 1: Write the failing test**

```ts
test('config center endpoints use their own prefix, never the connections prefix', () => {
  const source = readFileSync(new URL('../src/api/configCenter.ts', import.meta.url), 'utf8');
  assert.match(source, /\/api\/infrastructure\/config-center\/namespaces/);
  assert.match(source, /\/api\/infrastructure\/config-center\/configs/);
  assert.match(source, /\/api\/infrastructure\/config-center\/config\b/);
  assert.doesNotMatch(source, /\/connections\//);
});

test('listConfigEntries sends paging params and omits empty filters', () => {
  const source = readFileSync(new URL('../src/api/configCenter.ts', import.meta.url), 'utf8');
  assert.match(source, /pageNum/);
  assert.match(source, /pageSize/);
  assert.match(source, /keyword/);
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/configCenterApi.test.ts`
Expected: FAIL（文件不存在）

- [ ] **Step 3: 实现 api/configCenter.ts**

- [ ] **Step 4: Run test to verify it passes**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/configCenterApi.test.ts`
Expected: PASS（tests 2, failures 0）

- [ ] **Step 5: Commit**

```bash
git add infrastructure-spring-boot-starter/console/src/api/configCenter.ts \
        infrastructure-spring-boot-starter/console/tests/configCenterApi.test.ts
git commit -m "feat(console): 服务配置中心 API 客户端"
```

---

### Task 8: 页面 `#/config-center`（目录 + 读数带 + 原文抽屉，三态）

**Files:**
- Create: `console/src/pages/ConfigCenterPage.tsx`
- Create: `console/src/features/config-center/ConfigNamespaceTree.tsx`
- Create: `console/src/features/config-center/ConfigEntryList.tsx`
- Create: `console/src/features/config-center/ConfigContentDrawer.tsx`
- Create: `console/src/styles/config-center.css`
- Modify: `console/src/shell/routes.tsx`（或既有路由注册处）新增 `#/config-center`
- Modify: `console/src/ConsoleApp.tsx`（导航第 5 项「服务配置」+ CSS 切片导入）
- Test: `console/tests/configCenterPage.test.ts`

**Interfaces:**
- Consumes: `api/configCenter.ts`（Task 7）
- Produces: 页面组件，读数带四格：`命名空间 N` / `配置文件 M` / `分组 K` / `当前范围`（REGISTERED|ALL）

- [ ] **Step 1: Write the failing test（契约级）**

```ts
test('config center page renders a readout band and three explicit load states', () => {
  const src = readFileSync(new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url), 'utf8');
  assert.match(src, /infra-readout-band/);
  assert.match(src, /命名空间/);
  assert.match(src, /配置文件/);
  // 三态：加载中骨架 / 失败可重试 / 真空
  assert.match(src, /Skeleton/);
  assert.match(src, /重新加载/);
  assert.match(src, /没有匹配/);
});

test('all-scope shows a standing banner so nobody mistakes a subset for everything', () => {
  const src = readFileSync(new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url), 'utf8');
  assert.match(src, /全部命名空间/);
});

test('drawer shows truncation and public-group visibility explicitly', () => {
  const src = readFileSync(new URL('../src/features/config-center/ConfigContentDrawer.tsx', import.meta.url), 'utf8');
  assert.match(src, /已截断/);
  assert.match(src, /public/);
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/configCenterPage.test.ts`
Expected: FAIL（页面不存在）

- [ ] **Step 3: 实现页面与三个组件 + CSS**

设计约束（照 spec 第 7 节）：页头身份 → 读数带 → 左栏命名空间/分组目录 + 右栏 Data ID 目录行 → 抽屉原文。
原文等宽字体、无语法高亮、带「软换行」开关，顶部元信息行含 public 徽标。
`scope === 'ALL'` 时读数带下方常驻横幅「范围=全部命名空间（含未登记）」。

- [ ] **Step 4: Run test to verify it passes**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/configCenterPage.test.ts`
Expected: PASS（tests 3, failures 0）

- [ ] **Step 5: 跑全量契约与构建**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/*.test.ts && node node_modules/vite/bin/vite.js build`
Expected: 全绿（既有 904 + 新增），`built in` 成功

- [ ] **Step 6: 实拍取证**

Run: `cd infrastructure-spring-boot-starter/console && npm run design-review -- --route config-center`（或临时把 `ROUTES` 设为 `config-center`）
Expected: 1440/1024/390 × 亮暗 6 张，`manifest.json` 无横向溢出，读数带与行高与既有页一致

- [ ] **Step 7: Commit**

```bash
git add infrastructure-spring-boot-starter/console/src/pages/ConfigCenterPage.tsx \
        infrastructure-spring-boot-starter/console/src/features/config-center/ \
        infrastructure-spring-boot-starter/console/src/styles/config-center.css \
        infrastructure-spring-boot-starter/console/src/ConsoleApp.tsx \
        infrastructure-spring-boot-starter/console/tests/configCenterPage.test.ts
git commit -m "feat(console): 服务配置中心页面（多命名空间浏览 + 原文抽屉）"
```

---

### Task 9: 文档与收口

**Files:**
- Modify: `infrastructure-spring-boot-starter/README.md`（端点清单 + 配置项 `infrastructure.config-center.*` + 权限点 `infra:config:view`）
- Modify: `infrastructure-spring-boot-starter/MCP.md`（新增 `infra_config_center` 一节：三 action、权限、scope 字段）
- Modify: `docs/superpowers/STATE-2026-11-12-infra-flat-mcp.md`（追加本轮实施记录）

- [ ] **Step 1: 补 README 端点与配置表**（照 spec 第 6.1 节表逐行写）

- [ ] **Step 2: 补 MCP.md**（工具名、三 action、权限 `infra:config:view`、响应含 `scope`）

- [ ] **Step 3: STATE 追加实施记录**（含测试数与证据）

- [ ] **Step 4: 全栈验证**

Run: `cd infrastructure-spring-boot-starter && mvn -o "-Dconsole.build.skip=true" test`
Expected: BUILD SUCCESS，测试数 ≥ 3331 且 0 failures

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/*.test.ts`
Expected: 全绿

- [ ] **Step 5: Commit**

```bash
git add infrastructure-spring-boot-starter/README.md infrastructure-spring-boot-starter/MCP.md docs/superpowers/STATE-2026-11-12-infra-flat-mcp.md
git commit -m "docs(infra): 服务配置中心端点、配置项与 MCP 工具说明"
```
