package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Service;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 面板数据面契约：{@code /api/infrastructure/mcp/keys} 六个端点的状态码、报文形状与安全口径
 * （docs/MCP.md §8.2；错误码 400/401/403/404/409/429）。
 *
 * <p>这里跑 MockMvc（standalone）而不是 @SpringBootTest：Web 绑定（路径变量、请求体、
 * 状态码）必须被真的走一遍，而 Spring 容器本身对这批断言没有增量——反而会引入
 * 「测试夹具被组件扫描收走」的经典事故（见 McpProductionWriteE2ETest 的类注释）。
 * {@code @PreAuthorize} 在 standalone 下不生效，故权限门禁由反射断言钉住（同 McpAdminControllerTest 口径）。
 */
class McpKeyAdminControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long T0 = 1_700_000_000_000L;

    /** 夹具：可登录的宿主安全上下文（MockMvc 下 currentUser 决定调用者）。 */
    private static InfrastructureSecurityContext securityContext(final String username,
                                                                 final String... permissions) {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(Long.valueOf(1L), username,
                        new HashSet<String>(Arrays.asList(permissions)));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return null;
            }
        };
    }

    private static InfrastructureSecurityContext anonymous() {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return null;
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return null;
            }
        };
    }

    private static McpKeyService service(McpKeyStore store) {
        return KeyFixtures.service(store, new KeyFixtures.TestClock(T0));
    }

    private static MockMvc mvc(McpKeyService service, InfrastructureSecurityContext context) {
        return MockMvcBuilders.standaloneSetup(new McpKeyAdminController(service, context)).build();
    }

    private static MockMvc adminMvc(McpKeyService service) {
        return mvc(service, securityContext(KeyFixtures.OP_USER,
                McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE,
                "infra:connection:view", "infra:resource-locator:view"));
    }

    private static String spec(String name, String... permissions) throws Exception {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<String, Object>();
        body.put("name", name);
        body.put("permissions", Arrays.asList(permissions));
        return JSON.writeValueAsString(body);
    }

    private static JsonNode body(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    // ───────────── 装配形态：不能是构造型 bean ─────────────

    @Test
    void controllerIsNotAComponentScannableStereotype() {
        assertNull(McpKeyAdminController.class.getAnnotation(Component.class),
                "不能是 @Component：组件扫描会绕过 infrastructure.mcp.enabled，关闭态宿主启动即失败");
        assertNotNull(McpKeyAdminController.class.getAnnotation(Controller.class),
                "Spring 6.2 MVC 需要 Controller stereotype 才能发现 RequestMapping");
        assertNull(McpKeyAdminController.class.getAnnotation(Service.class));
        assertNotNull(McpKeyAdminController.class.getAnnotation(
                org.springframework.web.bind.annotation.RequestMapping.class),
                "仍需类级 @RequestMapping 才能被 Spring MVC 识别成 handler");
    }

    @Test
    void endpointsCarryTheirOwnPermissionStrings() throws Exception {
        Method list = McpKeyAdminController.class.getMethod("list");
        assertTrue(list.getAnnotation(PreAuthorize.class).value().contains(McpKeyPermissions.OVERVIEW));
        Method create = McpKeyAdminController.class.getMethod("create", McpKeySpec.class);
        assertTrue(create.getAnnotation(PreAuthorize.class).value().contains(McpKeyPermissions.KEY_ISSUE),
                "签发走 infra:mcp:key:issue");
        Method revoke = McpKeyAdminController.class.getMethod("revoke", String.class);
        assertTrue(revoke.getAnnotation(PreAuthorize.class).value().contains(McpKeyPermissions.KEY_REVOKE),
                "撤销走独立的 infra:mcp:key:revoke（能发不能撤 = 事故时无人能止血）");
    }

    @Test
    void exportEndpointIsGuardedByOverviewAndCarriesItsOwnPermission() throws Exception {
        java.lang.reflect.Method export = McpKeyAdminController.class
                .getMethod("exportCalls", String.class, Integer.class, String.class, String.class, String.class, Integer.class, String.class);
        assertTrue(export.getAnnotation(PreAuthorize.class).value().contains(McpKeyPermissions.OVERVIEW),
                "导出复用 overview 权限，不另发明一个可能没人能授予的导出权限");
    }

    @Test
    void exportReturnsCsvAttachmentWithHonestRowCount() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);

        MvcResult created = mvc.perform(post("/api/infrastructure/mcp/keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(spec("cursor-readonly", "infra:connection:view")))
                .andExpect(status().isCreated()).andReturn();
        String id = body(created).path("data").path("key").path("id").asText();
        service.recordCall(service.findById(id), "infra_connections", true, 11L);

        MvcResult export = mvc.perform(get("/api/infrastructure/mcp/keys/calls/export"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().exists("Content-Disposition"))
                .andExpect(header().exists("X-MCP-Export-Rows"))
                .andExpect(header().string("X-MCP-Export-Schema", "1"))
                .andReturn();

        String csv = export.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("\uFEFF"), "CSV 必须带 UTF-8 BOM，否则 Excel 打开中文乱码");
        assertTrue(csv.contains("requestId,keyName,keyId"), "表头列顺序是对外口径");
        assertEquals("1", export.getResponse().getHeader("X-MCP-Export-Rows"),
                "响应头必须如实报条数，别让人以为导全了");
    }

    @Test
    void exportAppliesTheSameFiltersAsThePanel() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);

        MvcResult created = mvc.perform(post("/api/infrastructure/mcp/keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(spec("cursor-readonly", "infra:connection:view")))
                .andExpect(status().isCreated()).andReturn();
        String id = body(created).path("data").path("key").path("id").asText();
        service.recordCall(service.findById(id), "infra_connections", true, 5L);
        service.recordCall(service.findById(id), "infra_resources", false, 7L);

        MvcResult failedOnly = mvc.perform(get("/api/infrastructure/mcp/keys/calls/export")
                        .param("status", "fail"))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals("1", failedOnly.getResponse().getHeader("X-MCP-Export-Rows"),
                "status=fail 只该导出失败的那一条");
        assertEquals("2", failedOnly.getResponse().getHeader("X-MCP-Export-Scanned"),
                "同时要报出扫描了多少条，否则「1 条」看不出是被筛过还是本来就只有一条");
        assertEquals("true", failedOnly.getResponse().getHeader("X-MCP-Export-Filtered"));
    }

    @Test
    void exportSummaryAggregatesTheFilteredRowsNotTheWholeWindow() throws Exception {
        // 实测缺陷：导出端原先自己筛一遍、再把结果覆盖进 view，而 byKey/byTool/byHour
        // 仍是**未筛选**那份的聚合——带筛选导汇总时，汇总里会混进被筛掉的行。
        // 这类不一致不报错，只会让「导出的汇总」与「导出的明细」互相矛盾。
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);

        MvcResult created = mvc.perform(post("/api/infrastructure/mcp/keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(spec("cursor-readonly", "infra:connection:view")))
                .andExpect(status().isCreated()).andReturn();
        String id = body(created).path("data").path("key").path("id").asText();
        service.recordCall(service.findById(id), "infra_resources", true, 5L);
        service.recordCall(service.findById(id), "infra_resources", true, 7L);
        service.recordCall(service.findById(id), "infra_connections", false, 900L);

        MvcResult onlyFast = mvc.perform(get("/api/infrastructure/mcp/keys/calls/export")
                        .param("format", "summary")
                        .param("keyword", "infra_resources"))
                .andExpect(status().isOk())
                .andReturn();
        String csv = onlyFast.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.contains("infra_resources"), "筛到的工具该在汇总里");
        assertFalse(csv.contains("infra_connections"),
                "被筛掉的工具不该出现在汇总里——否则汇总与明细互相矛盾");
        // 三段各一行：byKey 1 + byTool 1 + byHour 1（筛后只剩同一 key / 同一工具 / 同一小时）
        assertEquals("3", onlyFast.getResponse().getHeader("X-MCP-Export-Rows"), "三段各一行");
    }

    @Test
    void exportLeavesATraceOfWhoExportedWhat() throws Exception {
        // 「把账导出去」本身也是审计对象：谁在什么时候导走了哪一批。
        // 这里用 logback 的 ListAppender 抓真实日志行——不是断言源码里有那么一句。
        // 日志现在发在 service（日志 + 宿主审计 SPI 一处写），所以挂 service 的 logger
        ch.qos.logback.classic.Logger serviceLogger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(McpKeyService.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        serviceLogger.addAppender(appender);
        // 必须**同时管级别**：只挂 appender 不改级别时，root 一旦被抬到 WARN，
        // 这条 INFO 就捕获不到——测试会假绿（守卫 ciContractTests 钉住了这条）。
        ch.qos.logback.classic.Level previousLevel = serviceLogger.getLevel();
        serviceLogger.setLevel(ch.qos.logback.classic.Level.INFO);
        try {
            McpKeyService service = service(new InMemoryMcpKeyStore());
            MockMvc mvc = adminMvc(service);
            MvcResult created = mvc.perform(post("/api/infrastructure/mcp/keys")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(spec("cursor-readonly", "infra:connection:view")))
                    .andExpect(status().isCreated()).andReturn();
            String id = body(created).path("data").path("key").path("id").asText();
            service.recordCall(service.findById(id), "infra_resources", false, 900L);

            mvc.perform(get("/api/infrastructure/mcp/keys/calls/export")
                            .param("status", "fail")
                            .param("format", "summary"))
                    .andExpect(status().isOk());

            String line = appender.list.stream()
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .filter(message -> message.startsWith("[mcp-export]"))
                    .findFirst()
                    .orElse("");
            assertTrue(line.contains("user=" + KeyFixtures.OP_USER), "必须记下是谁导的：" + line);
            assertTrue(line.contains("format=summary"), "必须记下导的是哪一种：" + line);
            assertTrue(line.contains("status=fail"), "必须记下筛选条件：" + line);
            assertTrue(line.contains("scanned="), "必须记下扫描了多少条：" + line);
            assertTrue(line.contains("schema=1"), "必须记下契约版本：" + line);
        } finally {
            serviceLogger.detachAppender(appender);
            serviceLogger.setLevel(previousLevel);
        }
    }

    // ───────────── 主链 ─────────────

    @Test
    void createReturnsSecretOnceAndListNeverCarriesIt() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);

        MvcResult created = mvc.perform(post("/api/infrastructure/mcp/keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(spec("cursor-readonly", "infra:connection:view")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.secret").exists())
                .andExpect(jsonPath("$.data.key.id").exists())
                .andReturn();
        String secret = body(created).path("data").path("secret").asText();
        String id = body(created).path("data").path("key").path("id").asText();
        assertTrue(secret.startsWith(McpKeyRecord.PLAINTEXT_PREFIX));

        MvcResult list = mvc.perform(get("/api/infrastructure/mcp/keys"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.caller.username").value(KeyFixtures.OP_USER))
                .andExpect(jsonPath("$.data.auditRetentionDays").value(30))
                .andExpect(jsonPath("$.data.limits.maxKeysPerOwner").value(10))
                .andExpect(jsonPath("$.data.availableTools").isArray())
                .andReturn();
        String rendered = list.getResponse().getContentAsString();
        assertFalse(rendered.contains(secret), "列表里出现了明文");
        assertFalse(rendered.contains("keyHash"), "列表里出现了 keyHash 字段名");
        assertFalse(rendered.contains("secretEncrypted"), "列表里出现了密文字段名");
        assertTrue(rendered.contains(id));
    }

    @Test
    void secretEndpointReturnsThePlaintext() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());

        mvc.perform(get("/api/infrastructure/mcp/keys/" + issued.getRecord().getId() + "/secret"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.secret").value(issued.getSecret()))
                .andExpect(jsonPath("$.data.secretSaved").value(true));
    }

    @Test
    void corruptedCiphertextIs409WithErrorCode() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        // 内存档共享实例：直接改记录即等于「密文被写坏/主密钥换了」
        service.findById(issued.getRecord().getId()).setSecretEncrypted("v1:bm90LXZhbGlk");

        mvc.perform(get("/api/infrastructure/mcp/keys/" + issued.getRecord().getId() + "/secret"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.errorCode")
                        .value(McpKeyException.SECRET_UNREADABLE));
    }

    @Test
    void updateOnRevokedKeyIs409() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.revoke(KeyFixtures.operator(), issued.getRecord().getId());

        mvc.perform(put("/api/infrastructure/mcp/keys/" + issued.getRecord().getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"whatever\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.REVOKED));
    }

    @Test
    void rotateAndRevokeFlow() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        String id = issued.getRecord().getId();

        MvcResult rotated = mvc.perform(post("/api/infrastructure/mcp/keys/" + id + "/rotate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secret").exists())
                .andReturn();
        String newSecret = body(rotated).path("data").path("secret").asText();
        assertFalse(newSecret.equals(issued.getSecret()), "轮换必须换明文");
        assertNull(service.authenticate(issued.getSecret()), "旧明文立即失效");
        assertNotNull(service.authenticate(newSecret));

        mvc.perform(post("/api/infrastructure/mcp/keys/" + id + "/revoke"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.key.enabled").value(false));

        assertNull(service.authenticate(newSecret), "撤销后认证失败");
    }

    @Test
    void unknownIdIs404() throws Exception {
        MockMvc mvc = adminMvc(service(new InMemoryMcpKeyStore()));
        mvc.perform(post("/api/infrastructure/mcp/keys/nope/revoke"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.NOT_FOUND));
    }

    @Test
    void quotaAboveRoleCapIs400WithTheCapInTheMessage() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);

        mvc.perform(post("/api/infrastructure/mcp/keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"huge\",\"permissions\":[\"infra:connection:view\"],"
                                + "\"requestsPerMinute\":99999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.QUOTA_INVALID));
    }

    @Test
    void keyLimitIs429() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);
        mvc.perform(post("/api/infrastructure/mcp/keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(spec("first", "infra:connection:view")))
                .andExpect(status().isCreated());
        // 上限默认 10：再签 9 把就满，第 11 把 429
        for (int index = 2; index <= 10; index++) {
            mvc.perform(post("/api/infrastructure/mcp/keys")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(spec("key-" + index, "infra:connection:view")))
                    .andExpect(status().isCreated());
        }
        mvc.perform(post("/api/infrastructure/mcp/keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(spec("key-11", "infra:connection:view")))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.KEY_LIMIT));
    }

    @Test
    void callsEndpointReportsSourceAndRetention() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_connections", true, 3L);

        mvc.perform(get("/api/infrastructure/mcp/keys/calls"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.source").value("key-recent-calls"))
                .andExpect(jsonPath("$.data.retentionDays").value(30))
                .andExpect(jsonPath("$.data.count").value(1));
    }

    @Test
    void missingLoginIs401() throws Exception {
        MockMvc mvc = mvc(service(new InMemoryMcpKeyStore()), anonymous());
        mvc.perform(get("/api/infrastructure/mcp/keys"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.UNAUTHORIZED));
    }

    @Test
    void missingSecurityContextFailsClosed() throws Exception {
        // MCP 可独立于核心开门（infrastructure.enabled=false + mcp.enabled=true）：
        // 此时没有 InfrastructureSecurityContext，面板必须 fail-closed 而不是炸启动
        MockMvc mvc = mvc(service(new InMemoryMcpKeyStore()), null);
        mvc.perform(get("/api/infrastructure/mcp/keys"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.FORBIDDEN));
    }

    @Test
    void otherOwnersKeyIsForbidden() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        MockMvc otherMvc = mvc(service, securityContext(KeyFixtures.OTHER_USER,
                McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_REVOKE));

        otherMvc.perform(post("/api/infrastructure/mcp/keys/" + issued.getRecord().getId() + "/revoke"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.FORBIDDEN));
        assertEquals(1, service.list(KeyFixtures.operator()).size(), "越权撤销不得真的生效");
    }

    @Test
    void roleTooHighIs403() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);
        mvc.perform(post("/api/infrastructure/mcp/keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"escalate\",\"role\":\"ADMIN\","
                                + "\"permissions\":[\"infra:connection:view\"]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.ROLE_TOO_HIGH));
    }

    // ───────────── 2026-11-21：口径试算 POST /keys/scope-preview ─────────────

    /** 权限门禁由反射钉住（standalone 下 @PreAuthorize 不生效，同本类既定口径）。 */
    @Test
    void scopePreviewCarriesKeyIssuePermission() throws Exception {
        java.lang.reflect.Method preview = McpKeyAdminController.class
                .getMethod("scopePreview", McpKeySpec.class);
        assertTrue(preview.getAnnotation(PreAuthorize.class).value()
                        .contains(McpKeyPermissions.KEY_ISSUE),
                "试算复用签发权限：能签 key 的人才能试算口径（看台账的 OVERVIEW 不该顺带拿到）");
    }

    @Test
    void scopePreviewReturnsDeterministicBeforeAfterWithSyntheticFixture() throws Exception {
        McpKeyService service = service(new InMemoryMcpKeyStore());
        MockMvc mvc = adminMvc(service);
        String body = "{\"credentialScope\":\"full\","
                + "\"fieldAllowlist\":[\"url\",\"username\"],"
                + "\"namespaces\":[\"ns-a\"]}";

        MvcResult first = mvc.perform(post("/api/infrastructure/mcp/keys/scope-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.credentialScope").value("full"))
                .andExpect(jsonPath("$.data.fieldVerdicts").isArray())
                .andExpect(jsonPath("$.data.notes").isArray())
                .andReturn();
        // 中文断言必须按 UTF-8 解码：standalone MockMvc 的默认响应编码是 ISO-8859-1，
        // 用无参 getContentAsString() 会把 notes 读成乱码导致假失败
        JsonNode data = JSON.readTree(first.getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).path("data");
        // 前后对照：after 只剩交集字段，两族交集皆非空 → 两摘要保留
        assertEquals(2, data.path("connectionAfter").path("detailFields").size());
        assertEquals("app_rw", data.path("connectionAfter").path("principalSummary").asText());
        assertFalse(data.path("connectionAfter").path("detailFields").has("host"),
                "不在 allowlist 的字段必须从 after 里消失");
        // 配置面同参打码：密码/秘钥类值 ******，url/username 原样（叶段 ∈ allowlist）
        String configAfter = data.path("configAfter").asText();
        assertTrue(configAfter.contains("jdbc.password=******"), "密码键恒打码");
        assertTrue(configAfter.contains("jdbc.username=app_rw"), "username ∈ allowlist 保留");
        assertTrue(configAfter.contains("jdbc.url=******"),
                "URL 值内嵌 password= 即使在 full 档也必须强制打码，绝不泄密");
        assertFalse(configAfter.contains("embedded-secret"),
                "URL 内嵌明文密码不得出现在试算结果中");
        // notes 必须含资源面诚实边界（不适用作用域不是说漏）
        boolean resourceFaceNoted = false;
        for (JsonNode note : data.path("notes")) {
            resourceFaceNoted |= note.asText().contains("资源面");
        }
        assertTrue(resourceFaceNoted, "notes 写明资源面不适用：实际=" + data.path("notes"));

        // 确定性 + 不触真实数据面：store 里签一把真 key 再试算，输出逐字节不变
        mvc.perform(post("/api/infrastructure/mcp/keys")
                .contentType(MediaType.APPLICATION_JSON)
                .content(spec("real-key", "infra:connection:view")))
                .andExpect(status().isCreated());
        MvcResult second = mvc.perform(post("/api/infrastructure/mcp/keys/scope-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk()).andReturn();
        assertEquals(first.getResponse().getContentAsString(),
                second.getResponse().getContentAsString(),
                "fixture 全合成：store 里有真实 key 也不得影响试算输出");
    }

    @Test
    void scopePreviewRejectsIllegalFieldsLikeIssue() throws Exception {
        MockMvc mvc = adminMvc(service(new InMemoryMcpKeyStore()));
        // 密码类字段：任何口径不可见，试算直接 400（与签发同一套校验）
        mvc.perform(post("/api/infrastructure/mcp/keys/scope-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialScope\":\"full\",\"fieldAllowlist\":[\"password\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.INVALID_REQUEST));
        // 未知字段：报文带合法全集
        mvc.perform(post("/api/infrastructure/mcp/keys/scope-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialScope\":\"endpoint\",\"fieldAllowlist\":[\"urls\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.INVALID_REQUEST));
        // 非法口径：照 requireCredentialScope 风格报四档全集
        mvc.perform(post("/api/infrastructure/mcp/keys/scope-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialScope\":\"everything\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.errorCode").value(McpKeyException.INVALID_REQUEST));
    }
}
