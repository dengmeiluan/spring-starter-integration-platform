package io.github.dengmeiluan.infra.configcenter;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.audit.InMemoryInfraSecurityAuditStore;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterAutoConfiguration;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.mcp.McpAccessService;
import io.github.dengmeiluan.infra.mcp.McpCallContext;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpResourceReader;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.mcp.key.McpKeySpec;
import io.github.dengmeiluan.infra.mcp.key.McpSecretCipher;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureErrorVO;
import io.github.dengmeiluan.infra.web.InfrastructureConfigCenterController;
import io.github.dengmeiluan.infra.web.InfrastructureExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Task 3 (W3) 测试：服务配置中心全环境密钥脱敏与 {@code MASKED_CONFIG_WRITE_FORBIDDEN}。
 */
class ConfigCenterAllEnvMaskingTest {

    private static final String ALL_SECRET_TYPES_PROPERTIES =
            "app.name=orders\n"
                    + "mysql.host=10.10.1.5\n"
                    + "mysql.ro_passwd=RoSecret!11\n"
                    + "mysql.rw_passwd=RwSecret!22\n"
                    + "db.password=DbPass!33\n"
                    + "db.passwd=LegacyPass!44\n"
                    + "oss.accessKey=LTAI5tQaKey55\n"
                    + "oss.secretKey=SkSecret!66\n"
                    + "dingtalk.accessToken=TokSecret!77\n"
                    + "jwt.privateKey=PrivKey!88\n"
                    + "ds.jdbc.url=jdbc:mysql://app_rw:JdbcPass!99@10.10.1.5:3306/orders?useSSL=false\n"
                    + "ds.mssql.url=jdbc:sqlserver://10.10.1.6:1433;databaseName=app;user=sa;password=SqlSrv!10\n"
                    + "cache.redis.url=redis://:RedisPass!11@10.10.1.7:6379/0\n"
                    + "mq.amqp.url=amqp://mq_admin:AmqpPass!12@10.10.1.8:5672/vhost\n"
                    + "api.http.url=http://hook_u:HttpPass!13@10.10.1.9:8080/callback\n"
                    + "api.https.url=https://hook_s:HttpsPass!14@10.10.1.9:8443/callback\n"
                    + "safe.jdbc.url=jdbc:mysql://10.10.1.5:3306/orders?useSSL=false\n";

    private MseNacosGateway gateway;
    private NacosDataPlaneClient client;
    private InfrastructureConfigCenterProperties props;
    private InfrastructureConfigPublishAuditService publishAudit;
    private InMemoryInfraSecurityAuditStore securityAuditStore;
    private InfraSecurityAuditService securityAuditService;
    private DefaultInfrastructureConfigCenterService service;

    @BeforeEach
    void setUp() {
        gateway = mock(MseNacosGateway.class);
        client = mock(NacosDataPlaneClient.class);
        publishAudit = mock(InfrastructureConfigPublishAuditService.class);
        securityAuditStore = new InMemoryInfraSecurityAuditStore();
        InfrastructureAuditProperties auditProps = new InfrastructureAuditProperties();
        auditProps.setHmacKey("task3-masked-config-write-guard-hmac-key");
        securityAuditService = new InfraSecurityAuditService(
                securityAuditStore,
                new InfrastructureAuditDigestService(auditProps),
                new McpProperties(),
                null);

        props = new InfrastructureConfigCenterProperties();
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        props.setNamespaces(Arrays.asList(
                ns("n-qa", "qa", "qa"),
                ns("n-uat", "uat", "uat"),
                ns("n-prd", "prod", "prod")));

        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances());

        service = new DefaultInfrastructureConfigCenterService(
                props, module, gateway, client, publishAudit);
        service.setSecurityAuditService(securityAuditService);
        service.setSecurityContext(new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(42L, "alice",
                        new HashSet<String>(Arrays.asList("infra:config:view", "infra:config:write")));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        });
    }

    @AfterEach
    void cleanUpContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void maskAllSecretsDefaultsToFalseWhilePreservingMaskProductionSecrets() {
        InfrastructureConfigCenterProperties defaults = new InfrastructureConfigCenterProperties();
        assertFalse(defaults.isMaskAllSecrets(), "默认仅脱敏生产命名空间，maskAllSecrets 默认必须为 false");
        assertTrue(defaults.isMaskProductionSecrets(), "既有 maskProductionSecrets 默认保持 true");
    }

    @Test
    void defaultProdOnlyMaskingKeepsQaMysqlUnmaskedAndEditableWhileProdStaysMaskedAndWriteLocked() {
        // Review Focus #5：默认配置（maskAllSecrets=false, maskProductionSecrets=true）下：
        // 1) qa 的 mysql_innodealing_conn.properties 读取 masked=false 且可正常 publish/rollback/delete；
        // 2) prod 的配置继续 masked=true（含 YAML 块标量/PEM/JSON/转义补丁）且禁写。
        assertFalse(props.isMaskAllSecrets());
        assertTrue(props.isMaskProductionSecrets());

        String qaV1 = "mysql.host=10.10.1.5\nmysql.ro_passwd=QaRoPass!11\nmysql.rw_passwd=QaRwPass!22\n";
        String qaV2 = "mysql.host=10.10.1.6\nmysql.ro_passwd=QaRoPass!11\nmysql.rw_passwd=QaRwPass!22\n";
        String qaMd5V1 = DefaultInfrastructureConfigCenterService.md5Hex(qaV1);
        String qaMd5V2 = DefaultInfrastructureConfigCenterService.md5Hex(qaV2);

        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_innodealing_conn.properties")))
                .thenReturn(qaV1, qaV1, qaV2, qaV2)
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_innodealing_conn.properties"), eq(301L)))
                .thenReturn(qaV1);
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_innodealing_conn.properties"), anyString(),
                eq("properties"), anyString())).thenReturn("true");
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_innodealing_conn.properties"))).thenReturn("true");

        InfrastructureConfigContentVO qaGot =
                service.getConfig("n-qa", "DEFAULT_GROUP", "mysql_innodealing_conn.properties");
        assertFalse(qaGot.isMasked(), "默认配置下 qa 含密配置必须 masked=false");
        assertEquals(qaV1, qaGot.getContent());

        InfrastructureConfigPublishRequest pubReq = new InfrastructureConfigPublishRequest();
        pubReq.setNamespaceId("n-qa");
        pubReq.setGroup("DEFAULT_GROUP");
        pubReq.setDataId("mysql_innodealing_conn.properties");
        pubReq.setContent(qaV2);
        pubReq.setBaseMd5(qaMd5V1);
        assertEquals(qaMd5V2, service.publish(pubReq).getMd5());

        InfrastructureConfigRollbackRequest rbReq = new InfrastructureConfigRollbackRequest();
        rbReq.setNamespaceId("n-qa");
        rbReq.setGroup("DEFAULT_GROUP");
        rbReq.setDataId("mysql_innodealing_conn.properties");
        rbReq.setNid(301L);
        rbReq.setExpectedMd5(qaMd5V2);
        assertEquals(qaMd5V1, service.rollback(rbReq).getMd5());

        InfrastructureConfigDeleteRequest delReq = new InfrastructureConfigDeleteRequest();
        delReq.setNamespaceId("n-qa");
        delReq.setGroup("DEFAULT_GROUP");
        delReq.setDataId("mysql_innodealing_conn.properties");
        delReq.setExpectedMd5(qaMd5V2);
        assertEquals(qaMd5V2, service.deleteConfig(delReq).getDeletedMd5());

        // prod 默认依然强制脱敏且禁写
        when(client.readConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("mysql_innodealing_conn.properties")))
                .thenReturn(ALL_SECRET_TYPES_PROPERTIES);
        InfrastructureConfigContentVO prodGot =
                service.getConfig("n-prd", "DEFAULT_GROUP", "mysql_innodealing_conn.properties");
        assertTrue(prodGot.isMasked(), "prod 命名空间必须继续 masked=true");
        assertNoSecretsLeaked(prodGot.getContent(), "prod default getConfig");

        InfrastructureConfigPublishRequest prodPub = new InfrastructureConfigPublishRequest();
        prodPub.setNamespaceId("n-prd");
        prodPub.setGroup("DEFAULT_GROUP");
        prodPub.setDataId("mysql_innodealing_conn.properties");
        prodPub.setContent("x=1");
        prodPub.setBaseMd5("abc");
        InfrastructureConfigCenterException prodPubEx = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(prodPub));
        assertEquals(InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN, prodPubEx.getErrorCode());

        // 即便显式放开 allowPublishProduction=true，含脱敏密钥的 prod 配置仍触发 MASKED_CONFIG_WRITE_FORBIDDEN
        props.setAllowPublishProduction(true);
        InfrastructureConfigCenterException prodMaskedEx = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(prodPub));
        assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN, prodMaskedEx.getErrorCode());
    }

    @Test
    void qaAndUatMaskAllSecretKeysAndUrlCredentialsAcrossGetDiffHistorySearchAndMcp() {
        props.setMaskAllSecrets(true);
        for (String envNs : Arrays.asList("n-qa", "n-uat")) {
            when(client.readConfig(any(), anyString(), anyString(), eq(envNs),
                    eq("DEFAULT_GROUP"), eq("mysql_conn.properties")))
                    .thenReturn(ALL_SECRET_TYPES_PROPERTIES);
            when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq(envNs),
                    eq("DEFAULT_GROUP"), eq("mysql_conn.properties"), eq(101L)))
                    .thenReturn(ALL_SECRET_TYPES_PROPERTIES);
            when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq(envNs),
                    eq("DEFAULT_GROUP"), eq("mysql_conn.properties"), eq(102L)))
                    .thenReturn("app.name=orders\ndb.password=HistoryV2!99\n");

            InfrastructureConfigContentVO got =
                    service.getConfig(envNs, "DEFAULT_GROUP", "mysql_conn.properties");
            assertTrue(got.isMasked(), envNs + " 读取含密钥配置必须 masked=true");
            assertNoSecretsLeaked(got.getContent(), envNs + " getConfig");
            assertTrue(got.getContent().contains("app.name=orders"));
            assertTrue(got.getContent().contains("mysql.host=10.10.1.5"));
            assertTrue(got.getContent().contains("safe.jdbc.url=jdbc:mysql://10.10.1.5:3306/orders?useSSL=false"));

            InfrastructureConfigHistoryContentVO hist =
                    service.getHistoryContent(envNs, "DEFAULT_GROUP", "mysql_conn.properties", 101L);
            assertTrue(hist.isMasked(), envNs + " 历史原文读取必须 masked=true");
            assertNoSecretsLeaked(hist.getContent(), envNs + " getHistoryContent");

            InfrastructureConfigHistoryDiffVO histDiff =
                    service.diffHistory(envNs, "DEFAULT_GROUP", "mysql_conn.properties", "101", "102");
            assertTrue(histDiff.isMasked(), envNs + " diffHistory 必须标 masked=true");
            assertNotNull(histDiff.getHonestNote());
            for (InfrastructureConfigDiffVO.DiffLineVO line : histDiff.getLines()) {
                if (line.getLeft() != null) {
                    assertNoSecretsLeaked(line.getLeft(), envNs + " diffHistory.left");
                }
                if (line.getRight() != null) {
                    assertNoSecretsLeaked(line.getRight(), envNs + " diffHistory.right");
                }
            }
        }

        // qa vs uat 跨环境 diff：行级与结构化 keyDiff 全程脱敏，且不同密码报告 valueDiffMasked=true
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app_conn.properties")))
                .thenReturn("app.name=orders\ndb.password=qa-diff-secret\nredis.url=redis://:qa-redis-pw@10.0.0.1:6379/0\n");
        when(client.readConfig(any(), anyString(), anyString(), eq("n-uat"),
                eq("DEFAULT_GROUP"), eq("app_conn.properties")))
                .thenReturn("app.name=orders\ndb.password=uat-diff-secret\nredis.url=redis://:uat-redis-pw@10.0.0.2:6379/0\n");

        InfrastructureConfigDiffVO diff = service.diffConfig(
                "n-qa", "DEFAULT_GROUP", "app_conn.properties",
                "n-uat", "DEFAULT_GROUP", "app_conn.properties");
        assertTrue(diff.isPaired());
        for (InfrastructureConfigDiffVO.DiffLineVO line : diff.getLines()) {
            if (line.getLeft() != null) {
                assertFalse(line.getLeft().contains("qa-diff-secret"));
                assertFalse(line.getLeft().contains("qa-redis-pw"));
            }
            if (line.getRight() != null) {
                assertFalse(line.getRight().contains("uat-diff-secret"));
                assertFalse(line.getRight().contains("uat-redis-pw"));
            }
        }
        assertNotNull(diff.getKeyDiff());
        assertEquals(2, diff.getKeyDiff().getChanged().size());
        for (InfrastructureConfigDiffVO.ChangedKeyEntryVO changed : diff.getKeyDiff().getChanged()) {
            assertEquals(ConfigSecretMasker.MASK, changed.getLeftValue());
            assertEquals(ConfigSecretMasker.MASK, changed.getRightValue());
            assertTrue(changed.isValueDiffMasked());
        }

        // 全文搜索（ConfigContentSearcher）不得透出 qa 明文口令
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("n-qa"),
                anyString(), isNull(), anyInt(), anyInt()))
                .thenReturn(page(Collections.singletonList(
                        new NacosConfigMetadata("mysql_conn.properties", "DEFAULT_GROUP", "PROPERTIES"))));
        ConfigContentSearchResult secretValueSearch =
                service.searchContent("DbPass!33", "n-qa", null);
        assertTrue(secretValueSearch.getMatches().isEmpty(),
                "已脱敏配置不能通过搜索密码明文反推命中");
        ConfigContentSearchResult secretKeySearch =
                service.searchContent("db.password", "n-qa", null);
        assertEquals(1, secretKeySearch.getMatches().size());
        assertTrue(secretKeySearch.getMatches().get(0).isMasked());
        assertTrue(secretKeySearch.getMatches().get(0).isSecretLine());
        assertNull(secretKeySearch.getMatches().get(0).getPreview());

        // MCP infra://configs/* 资源面与 infra_config_center.get-config（即使 FULL 档）同样全量打码
        McpPrincipal fullViewer = new McpPrincipal("full-key",
                new HashSet<String>(Collections.singletonList("infra:config:view")),
                false, McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(),
                "kid-full", McpCredentialScope.FULL);
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class),
                service,
                new ObjectMapper());
        Map<String, Object> resourceResp = reader.read(
                fullViewer, "infra://configs/n-qa/mysql_conn.properties");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> contents = (List<Map<String, Object>>) resourceResp.get("contents");
        assertEquals(Boolean.TRUE, contents.get(0).get("masked"));
        assertNoSecretsLeaked(String.valueOf(contents.get(0).get("text")), "MCP infra://configs/*");

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);
        Map<String, Object> getArgs = new LinkedHashMap<String, Object>();
        getArgs.put("namespaceId", "n-qa");
        getArgs.put("dataId", "mysql_conn.properties");
        InfrastructureConfigContentVO mcpVo = (InfrastructureConfigContentVO) invoker.invoke(
                fullViewer, "infra_config_center", "get-config", getArgs);
        assertTrue(mcpVo.isMasked());
        assertNoSecretsLeaked(mcpVo.getContent(), "MCP get-config FULL");
    }

    @Test
    void qaMaskedConfigBlocksPublishRollbackAndDeleteWith403GuardAndHmacAudit() {
        props.setMaskAllSecrets(true);
        String rawSecretConfig = "mysql.host=10.10.1.5\nmysql.ro_passwd=real-qa-secret\n";
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_conn.properties"))).thenReturn(rawSecretConfig);
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_conn.properties"), eq(501L)))
                .thenReturn("mysql.host=10.10.1.5\nmysql.ro_passwd=older-qa-secret\n");

        InfrastructureConfigContentVO readVo =
                service.getConfig("n-qa", "DEFAULT_GROUP", "mysql_conn.properties");
        assertTrue(readVo.isMasked());
        String maskedMd5 = DefaultInfrastructureConfigCenterService.md5Hex(readVo.getContent());
        String rawMd5 = DefaultInfrastructureConfigCenterService.md5Hex(rawSecretConfig);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/infrastructure/config-center/publish");
        req.setRemoteAddr("127.0.0.1");
        req.addHeader("X-Forwarded-For", "192.168.10.99");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        // 1) publish 编辑模式（无论传 maskedMd5 还是 rawMd5）必须抛 MASKED_CONFIG_WRITE_FORBIDDEN，而非 409 CONFLICT
        for (String baseMd5 : Arrays.asList(maskedMd5, rawMd5)) {
            InfrastructureConfigPublishRequest pubReq = new InfrastructureConfigPublishRequest();
            pubReq.setNamespaceId("n-qa");
            pubReq.setGroup("DEFAULT_GROUP");
            pubReq.setDataId("mysql_conn.properties");
            pubReq.setContent("mysql.host=10.10.1.5\nmysql.ro_passwd=******\n");
            pubReq.setBaseMd5(baseMd5);

            InfrastructureConfigCenterException ex = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.publish(pubReq));
            assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN, ex.getErrorCode());
        }

        // 2) rollback（无论传 maskedMd5 还是 rawMd5）必须抛 MASKED_CONFIG_WRITE_FORBIDDEN，而非 ROLLBACK_CONFLICT
        for (String expectedMd5 : Arrays.asList(maskedMd5, rawMd5)) {
            InfrastructureConfigRollbackRequest rbReq = new InfrastructureConfigRollbackRequest();
            rbReq.setNamespaceId("n-qa");
            rbReq.setGroup("DEFAULT_GROUP");
            rbReq.setDataId("mysql_conn.properties");
            rbReq.setNid(501L);
            rbReq.setExpectedMd5(expectedMd5);

            InfrastructureConfigCenterException ex = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.rollback(rbReq));
            assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN, ex.getErrorCode());
        }

        // 3) deleteConfig（含 expectedMd5=null 无锁删除、maskedMd5、rawMd5）全部抛 MASKED_CONFIG_WRITE_FORBIDDEN
        for (String expectedMd5 : Arrays.asList(null, "", maskedMd5, rawMd5)) {
            InfrastructureConfigDeleteRequest delReq = new InfrastructureConfigDeleteRequest();
            delReq.setNamespaceId("n-qa");
            delReq.setGroup("DEFAULT_GROUP");
            delReq.setDataId("mysql_conn.properties");
            delReq.setExpectedMd5(expectedMd5);

            InfrastructureConfigCenterException ex = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.deleteConfig(delReq));
            assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN, ex.getErrorCode());
        }

        // 写通道一次都不得被触碰
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(client, never()).deleteConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString());

        // 验证内部审计落账 MASKED_CONFIG_WRITE_FORBIDDEN
        verify(publishAudit, org.mockito.Mockito.times(2)).recordPublish(
                "n-qa", "DEFAULT_GROUP", "mysql_conn.properties", null, false,
                "MASKED_CONFIG_WRITE_FORBIDDEN");
        verify(publishAudit, org.mockito.Mockito.times(2)).recordPublish(
                "n-qa", "DEFAULT_GROUP", "mysql_conn.properties", null, false,
                "MASKED_CONFIG_WRITE_FORBIDDEN", InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);
        verify(publishAudit, org.mockito.Mockito.times(4)).recordPublish(
                "n-qa", "DEFAULT_GROUP", "mysql_conn.properties", null, false,
                "MASKED_CONFIG_WRITE_FORBIDDEN", InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);

        // 验证统一安全审计落 HIGH 级 HMAC 封签记录，且不含明文密钥
        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setGuardTriggered(InfraSecurityAuditService.GUARD_MASKED_CONFIG_WRITE_FORBIDDEN);
        List<InfraSecurityAuditRecord> records = securityAuditService.query(filter);
        assertEquals(8, records.size());
        for (InfraSecurityAuditRecord rec : records) {
            assertEquals(InfraSecurityAuditRecord.CHANNEL_UI, rec.getChannel());
            assertEquals(InfraSecurityAuditRecord.ACTOR_HUMAN, rec.getActorType());
            assertEquals("42", rec.getActorId());
            assertEquals("alice", rec.getActorName());
            assertEquals(InfraSecurityAuditRecord.DOMAIN_CONFIG_CENTER, rec.getDomain());
            assertEquals("qa", rec.getEnvironment());
            assertEquals(InfraSecurityAuditRecord.OUTCOME_DENIED, rec.getOutcome());
            assertEquals(InfraSecurityAuditRecord.RISK_HIGH, rec.getRiskLevel());
            assertEquals("192.168.10.99", rec.getClientIp());
            assertTrue(securityAuditService.verifyIntegrity(rec), "安全守卫审计必须带有效 HMAC 封签");
            assertFalse(rec.toMap().toString().contains("real-qa-secret"), "审计绝不可带明文口令");
            assertFalse(rec.toMap().toString().contains("older-qa-secret"), "审计绝不可带历史明文口令");
        }
    }

    @Test
    void qaOrdinaryBusinessConfigWithoutSecretsRemainsFullyEditableRollbackableAndDeletable() {
        props.setMaskAllSecrets(true);
        String v1 = "app.timeout=3000\napp.retries=2\n";
        String v2 = "app.timeout=5000\napp.retries=3\n";
        String md5V1 = DefaultInfrastructureConfigCenterService.md5Hex(v1);
        String md5V2 = DefaultInfrastructureConfigCenterService.md5Hex(v2);

        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenReturn(v1, v1, v2, v2)
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(201L)))
                .thenReturn(v1);
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), anyString(),
                eq("properties"), anyString())).thenReturn("true");
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("true");

        InfrastructureConfigContentVO content =
                service.getConfig("n-qa", "DEFAULT_GROUP", "app.properties");
        assertFalse(content.isMasked(), "不含密钥的普通配置必须 masked=false");
        assertEquals(v1, content.getContent());

        InfrastructureConfigPublishRequest pubReq = new InfrastructureConfigPublishRequest();
        pubReq.setNamespaceId("n-qa");
        pubReq.setGroup("DEFAULT_GROUP");
        pubReq.setDataId("app.properties");
        pubReq.setContent(v2);
        pubReq.setBaseMd5(md5V1);
        InfrastructureConfigPublishResult pubResult = service.publish(pubReq);
        assertEquals(md5V2, pubResult.getMd5());

        InfrastructureConfigRollbackRequest rbReq = new InfrastructureConfigRollbackRequest();
        rbReq.setNamespaceId("n-qa");
        rbReq.setGroup("DEFAULT_GROUP");
        rbReq.setDataId("app.properties");
        rbReq.setNid(201L);
        rbReq.setExpectedMd5(md5V2);
        InfrastructureConfigRollbackResult rbResult = service.rollback(rbReq);
        assertEquals(md5V1, rbResult.getMd5());

        InfrastructureConfigDeleteRequest delReq = new InfrastructureConfigDeleteRequest();
        delReq.setNamespaceId("n-qa");
        delReq.setGroup("DEFAULT_GROUP");
        delReq.setDataId("app.properties");
        delReq.setExpectedMd5(null);
        InfrastructureConfigDeleteResult delResult = service.deleteConfig(delReq);
        assertEquals(md5V2, delResult.getDeletedMd5());
    }

    @Test
    void exceptionHandlerAndBatchEndpointsAndMcpToolInvokerMapMaskedWriteForbiddenTo403AndMinus32003()
            throws Exception {
        props.setMaskAllSecrets(true);
        String rawSecret = "db.password=qa-secret\n";
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_conn.properties"))).thenReturn(rawSecret);
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenReturn("app.timeout=3000\n")
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("true");
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_conn.properties"), eq(101L)))
                .thenReturn(rawSecret);

        // 1) ExceptionHandler 直测 + MockMvc 403 + Cache-Control: no-store
        InfrastructureAuditEnrichment enrichment = mock(InfrastructureAuditEnrichment.class);
        InfrastructureExceptionHandler handler = new InfrastructureExceptionHandler(enrichment);
        ResponseEntity<Result<InfrastructureErrorVO>> direct = handler.handleConfigCenterException(
                new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN));
        assertEquals(HttpStatus.FORBIDDEN, direct.getStatusCode());
        assertEquals("MASKED_CONFIG_WRITE_FORBIDDEN", direct.getBody().getData().getErrorCode());
        assertEquals("Config containing masked secrets is read-only from console/MCP to prevent overwriting or deleting real credentials",
                direct.getBody().getData().getMessage());
        assertEquals("no-store", direct.getHeaders().getCacheControl());
        verify(enrichment).setErrorCode("MASKED_CONFIG_WRITE_FORBIDDEN");

        InfrastructureAuditDigestService digestService = mock(InfrastructureAuditDigestService.class);
        when(digestService.digestKeyword(anyString())).thenReturn("digest");
        InfrastructureConfigCenterController controller = new InfrastructureConfigCenterController(
                service, enrichment, digestService, publishAudit);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(handler)
                .build();

        mockMvc.perform(post("/api/infrastructure/config-center/publish")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"namespaceId\":\"n-qa\",\"group\":\"DEFAULT_GROUP\","
                                + "\"dataId\":\"mysql_conn.properties\",\"content\":\"x=1\",\"baseMd5\":\"abc\"}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code", is(403)))
                .andExpect(jsonPath("$.data.errorCode", is("MASKED_CONFIG_WRITE_FORBIDDEN")));

        mockMvc.perform(post("/api/infrastructure/config-center/delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"namespaceId\":\"n-qa\",\"group\":\"DEFAULT_GROUP\","
                                + "\"dataId\":\"mysql_conn.properties\"}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.errorCode", is("MASKED_CONFIG_WRITE_FORBIDDEN")));

        // 2) batch-delete 逐项：含密钥文件单条报 MASKED_CONFIG_WRITE_FORBIDDEN，普通文件正常删除
        InfrastructureConfigBatchDeleteRequest batchDel = new InfrastructureConfigBatchDeleteRequest();
        InfrastructureConfigDeleteRequest secretDel = new InfrastructureConfigDeleteRequest();
        secretDel.setNamespaceId("n-qa");
        secretDel.setGroup("DEFAULT_GROUP");
        secretDel.setDataId("mysql_conn.properties");
        InfrastructureConfigDeleteRequest plainDel = new InfrastructureConfigDeleteRequest();
        plainDel.setNamespaceId("n-qa");
        plainDel.setGroup("DEFAULT_GROUP");
        plainDel.setDataId("app.properties");
        batchDel.setItems(Arrays.asList(secretDel, plainDel));
        InfrastructureConfigBatchResult batchDelRes =
                controller.batchDelete(batchDel, new MockHttpServletRequest("POST", "/api/infrastructure/config-center/batch-delete"))
                        .getBody().getData();
        assertEquals(2, batchDelRes.getTotal());
        assertEquals(1, batchDelRes.getSucceeded());
        assertEquals(1, batchDelRes.getFailed());
        assertEquals("MASKED_CONFIG_WRITE_FORBIDDEN", batchDelRes.getResults().get(0).getCode());
        assertTrue(batchDelRes.getResults().get(1).isSuccess());

        // batch-publish 含密钥文件单条报 MASKED_CONFIG_WRITE_FORBIDDEN
        InfrastructureConfigBatchPublishRequest batchPub = new InfrastructureConfigBatchPublishRequest();
        InfrastructureConfigPublishRequest secretPub = new InfrastructureConfigPublishRequest();
        secretPub.setNamespaceId("n-qa");
        secretPub.setGroup("DEFAULT_GROUP");
        secretPub.setDataId("mysql_conn.properties");
        secretPub.setContent("x=1");
        secretPub.setBaseMd5("abc");
        batchPub.setItems(Collections.singletonList(secretPub));
        InfrastructureConfigBatchResult batchPubRes =
                controller.batchPublish(batchPub, new MockHttpServletRequest("POST", "/api/infrastructure/config-center/batch-publish"))
                        .getBody().getData();
        assertEquals(1, batchPubRes.getFailed());
        assertEquals("MASKED_CONFIG_WRITE_FORBIDDEN", batchPubRes.getResults().get(0).getCode());

        // 3) McpToolInvoker：publish-config / delete-config / rollback-config 全部映射为 -32003
        McpPrincipal writer = new McpPrincipal("writer",
                new HashSet<String>(Arrays.asList("infra:config:view", "infra:config:write")),
                true, McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(),
                "kid-writer", McpCredentialScope.FULL);
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);

        McpCallContext previous = McpCallContext.enter(new McpCallContext());
        try {
            Map<String, Object> pubArgs = new LinkedHashMap<String, Object>();
            pubArgs.put("namespaceId", "n-qa");
            pubArgs.put("group", "DEFAULT_GROUP");
            pubArgs.put("dataId", "mysql_conn.properties");
            pubArgs.put("content", "x=1");
            pubArgs.put("baseMd5", "abc");
            pubArgs.put("confirm", Boolean.TRUE);
            McpException pubEx = assertThrows(McpException.class,
                    () -> invoker.invoke(writer, "infra_config_center", "publish-config", pubArgs));
            assertEquals(-32003, pubEx.getCode());
            assertTrue(pubEx.getMessage().contains("MASKED_CONFIG_WRITE_FORBIDDEN"));

            Map<String, Object> delArgs = new LinkedHashMap<String, Object>();
            delArgs.put("namespaceId", "n-qa");
            delArgs.put("group", "DEFAULT_GROUP");
            delArgs.put("dataId", "mysql_conn.properties");
            delArgs.put("expectedMd5", "abc");
            delArgs.put("confirm", Boolean.TRUE);
            McpException delEx = assertThrows(McpException.class,
                    () -> invoker.invoke(writer, "infra_config_center", "delete-config", delArgs));
            assertEquals(-32003, delEx.getCode());
            assertTrue(delEx.getMessage().contains("MASKED_CONFIG_WRITE_FORBIDDEN"));

            Map<String, Object> rbArgs = new LinkedHashMap<String, Object>();
            rbArgs.put("namespaceId", "n-qa");
            rbArgs.put("group", "DEFAULT_GROUP");
            rbArgs.put("dataId", "mysql_conn.properties");
            rbArgs.put("nid", Long.valueOf(101L));
            rbArgs.put("expectedMd5", "abc");
            rbArgs.put("confirm", Boolean.TRUE);
            McpException rbEx = assertThrows(McpException.class,
                    () -> invoker.invoke(writer, "infra_config_center", "rollback-config", rbArgs));
            assertEquals(-32003, rbEx.getCode());
            assertTrue(rbEx.getMessage().contains("MASKED_CONFIG_WRITE_FORBIDDEN"));
        } finally {
            McpCallContext.restore(previous);
        }

        // MCP 调用触发的拦截在统一安全审计里归类为 CHANNEL_MCP / ACTOR_AI_AGENT
        InfraSecurityAuditFilter mcpFilter = new InfraSecurityAuditFilter();
        mcpFilter.setChannel(InfraSecurityAuditRecord.CHANNEL_MCP);
        mcpFilter.setGuardTriggered(InfraSecurityAuditService.GUARD_MASKED_CONFIG_WRITE_FORBIDDEN);
        List<InfraSecurityAuditRecord> mcpAudits = securityAuditService.query(mcpFilter);
        assertEquals(3, mcpAudits.size());
        for (InfraSecurityAuditRecord rec : mcpAudits) {
            assertEquals(InfraSecurityAuditRecord.ACTOR_AI_AGENT, rec.getActorType());
            assertTrue(securityAuditService.verifyIntegrity(rec));
        }
    }

    @Test
    void autoConfigurationWiresSecurityAuditServiceAndSecurityContextIntoService() {
        InMemoryInfraSecurityAuditStore auditStore = new InMemoryInfraSecurityAuditStore();
        InfrastructureAuditProperties auditProps = new InfrastructureAuditProperties();
        auditProps.setHmacKey("autoconfig-hmac-key");
        InfraSecurityAuditService auditBean = new InfraSecurityAuditService(
                auditStore,
                new InfrastructureAuditDigestService(auditProps),
                new McpProperties(),
                null);
        InfrastructureSecurityContext secCtxBean = new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(7L, "bob", Collections.<String>emptySet());
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        };

        InfrastructureModuleProperties moduleProps = new InfrastructureModuleProperties();
        moduleProps.getConfigCenter().setEnabled(true);
        moduleProps.getConfigCenter().setMaskAllSecrets(true);
        moduleProps.getConfigCenter().setScope(
                InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        moduleProps.getConfigCenter().setNamespaces(
                Collections.singletonList(ns("n-qa", "qa", "qa")));
        moduleProps.setNacosDataPlaneInstances(instances());

        NacosDataPlaneClient dataPlaneMock = mock(NacosDataPlaneClient.class);
        when(dataPlaneMock.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("secret_conn.properties")))
                .thenReturn("password=auto-secret\n");

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(InfrastructureConfigCenterAutoConfiguration.class))
                .withPropertyValues(
                        "infrastructure.enabled=true",
                        "infrastructure.config-center.enabled=true")
                .withBean(InfrastructureModuleProperties.class, () -> moduleProps)
                .withBean(MseNacosGateway.class, () -> mock(MseNacosGateway.class))
                .withBean(NacosDataPlaneClient.class, () -> dataPlaneMock)
                .withBean(InfrastructureConfigPublishAuditService.class,
                        () -> mock(InfrastructureConfigPublishAuditService.class))
                .withBean(InfraSecurityAuditService.class, () -> auditBean)
                .withBean(InfrastructureSecurityContext.class, () -> secCtxBean)
                .run(ctx -> {
                    InfrastructureConfigCenterService bean =
                            ctx.getBean(InfrastructureConfigCenterService.class);
                    InfrastructureConfigDeleteRequest delReq = new InfrastructureConfigDeleteRequest();
                    delReq.setNamespaceId("n-qa");
                    delReq.setGroup("DEFAULT_GROUP");
                    delReq.setDataId("secret_conn.properties");
                    InfrastructureConfigCenterException ex = assertThrows(
                            InfrastructureConfigCenterException.class,
                            () -> bean.deleteConfig(delReq));
                    assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN,
                            ex.getErrorCode());

                    InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
                    filter.setGuardTriggered(InfraSecurityAuditService.GUARD_MASKED_CONFIG_WRITE_FORBIDDEN);
                    List<InfraSecurityAuditRecord> rows = auditBean.query(filter);
                    assertEquals(1, rows.size());
                    assertEquals("7", rows.get(0).getActorId());
                    assertEquals("bob", rows.get(0).getActorName());
                    assertTrue(auditBean.verifyIntegrity(rows.get(0)));
                });
    }

    @Test
    void newlyCoveredSecretShapesMaskCompletelyAndTriggerWriteLockInQaAndUat() {
        props.setMaskAllSecrets(true);
        List<String> payloads = Arrays.asList(
                "jwt:\n  privateKey: |\n    line-a-secret\n    line-b-secret\n  issuer: orders\n",
                "tls:\n  cert: |\n    -----BEGIN PRIVATE KEY-----\n    MIIEvgIBADANBgkqhkiG9w0_PEM_SECRET\n    -----END PRIVATE KEY-----\n",
                "db.password=partA_secret\\\n  partB_secret\napp.name=orders\n",
                "endpoints:\n  - https://user:listCommentSecret@api.example.com/hook # qa\n",
                "[\"https://user:jsonArrSecret@api.example.com/hook\"]\n",
                "{\"password\": \"ab\\\"escapedJsonPass\"}\n"
        );
        List<String> expectedLeaks = Arrays.asList(
                "line-a-secret",
                "MIIEvgIBADANBgkqhkiG9w0_PEM_SECRET",
                "partB_secret",
                "listCommentSecret",
                "jsonArrSecret",
                "escapedJsonPass"
        );

        for (String envNs : Arrays.asList("n-qa", "n-uat")) {
            for (int i = 0; i < payloads.size(); i++) {
                String dataId = "shape-" + i + ".txt";
                String raw = payloads.get(i);
                String secretMarker = expectedLeaks.get(i);

                when(client.readConfig(any(), anyString(), anyString(), eq(envNs),
                        eq("DEFAULT_GROUP"), eq(dataId))).thenReturn(raw);
                when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq(envNs),
                        eq("DEFAULT_GROUP"), eq(dataId), eq(800L + i))).thenReturn(raw);

                InfrastructureConfigContentVO got = service.getConfig(envNs, "DEFAULT_GROUP", dataId);
                assertTrue(got.isMasked(), envNs + " " + dataId + " 读取必须 masked=true");
                assertFalse(got.getContent().contains(secretMarker),
                        envNs + " " + dataId + " 不得泄露明文: " + secretMarker);

                InfrastructureConfigPublishRequest pubReq = new InfrastructureConfigPublishRequest();
                pubReq.setNamespaceId(envNs);
                pubReq.setGroup("DEFAULT_GROUP");
                pubReq.setDataId(dataId);
                pubReq.setContent(got.getContent());
                pubReq.setBaseMd5("any");
                InfrastructureConfigCenterException pubEx = assertThrows(
                        InfrastructureConfigCenterException.class,
                        () -> service.publish(pubReq),
                        envNs + " " + dataId + " publish 必须触发 MASKED_CONFIG_WRITE_FORBIDDEN");
                assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN, pubEx.getErrorCode());

                InfrastructureConfigRollbackRequest rbReq = new InfrastructureConfigRollbackRequest();
                rbReq.setNamespaceId(envNs);
                rbReq.setGroup("DEFAULT_GROUP");
                rbReq.setDataId(dataId);
                rbReq.setNid(800L + i);
                rbReq.setExpectedMd5("any");
                InfrastructureConfigCenterException rbEx = assertThrows(
                        InfrastructureConfigCenterException.class,
                        () -> service.rollback(rbReq),
                        envNs + " " + dataId + " rollback 必须触发 MASKED_CONFIG_WRITE_FORBIDDEN");
                assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN, rbEx.getErrorCode());

                InfrastructureConfigDeleteRequest delReq = new InfrastructureConfigDeleteRequest();
                delReq.setNamespaceId(envNs);
                delReq.setGroup("DEFAULT_GROUP");
                delReq.setDataId(dataId);
                delReq.setExpectedMd5(null);
                InfrastructureConfigCenterException delEx = assertThrows(
                        InfrastructureConfigCenterException.class,
                        () -> service.deleteConfig(delReq),
                        envNs + " " + dataId + " deleteConfig 必须触发 MASKED_CONFIG_WRITE_FORBIDDEN");
                assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN, delEx.getErrorCode());
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void mcpJsonRpcHandlerMaskedWriteForbiddenRecordsRealActorKeyIdIpsAndRequestIdInHmacAudit() {
        props.setMaskAllSecrets(true);
        String rawSecret = "db.password=mcp-qa-secret\n";
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("mysql_conn.properties"))).thenReturn(rawSecret);

        McpProperties mcpProps = new McpProperties();
        McpKeyService keyService = new McpKeyService(
                mcpProps, new InMemoryMcpKeyStore(), new McpSecretCipher(null),
                new McpToolRegistry(), new NoOpInfrastructureAuditLogger());
        McpKeySpec spec = new McpKeySpec();
        spec.setName("qa-config-agent");
        spec.setRole("ADMIN");
        spec.setAllowWrite(true);
        spec.setPermissions(Arrays.asList("infra:config:view", "infra:config:write"));
        McpKeyService.Caller adminCaller = new McpKeyService.Caller("admin",
                new HashSet<String>(Arrays.asList("infra:mcp:key:manage-all", "infra:config:view", "infra:config:write")));
        McpKeyService.Issued issued = keyService.issue(adminCaller, spec);
        String expectedKeyId = issued.getRecord().getId();
        String authHeader = "Bearer " + issued.getSecret();

        McpAccessService accessService = new McpAccessService(
                mcpProps, new NoOpInfrastructureAuditLogger(), keyService);
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(),
                accessService,
                invoker::invoke,
                new ObjectMapper());

        // 1) 经本机可信反代 127.0.0.1 转发真实来源 IP 172.16.21.230
        McpCallContext proxiedCtx = new McpCallContext();
        proxiedCtx.setRequestId("req-mcp-w3-proxied");
        proxiedCtx.setIp("172.16.21.230");
        proxiedCtx.setRemoteIp("127.0.0.1");
        proxiedCtx.setHttp("POST /mcp");

        Map<String, Object> pubResp = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{"
                        + "\"name\":\"infra_config_write\",\"arguments\":{"
                        + "\"action\":\"publish-config\",\"namespaceId\":\"n-qa\","
                        + "\"group\":\"DEFAULT_GROUP\",\"dataId\":\"mysql_conn.properties\","
                        + "\"content\":\"x=1\",\"baseMd5\":\"abc\",\"confirm\":true}}}",
                authHeader, proxiedCtx);
        Map<?, ?> pubErr = (Map<?, ?>) pubResp.get("error");
        assertEquals(-32003, pubErr.get("code"));
        assertTrue(String.valueOf(pubErr.get("message")).contains("MASKED_CONFIG_WRITE_FORBIDDEN"));

        Map<String, Object> delResp = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{"
                        + "\"name\":\"infra_config_write\",\"arguments\":{"
                        + "\"action\":\"delete-config\",\"namespaceId\":\"n-qa\","
                        + "\"group\":\"DEFAULT_GROUP\",\"dataId\":\"mysql_conn.properties\","
                        + "\"expectedMd5\":\"abc\",\"confirm\":true}}}",
                authHeader, proxiedCtx);
        Map<?, ?> delErr = (Map<?, ?>) delResp.get("error");
        assertEquals(-32003, delErr.get("code"));
        assertTrue(String.valueOf(delErr.get("message")).contains("MASKED_CONFIG_WRITE_FORBIDDEN"));

        // 2) 非反代直连（ip == remoteIp），不得误判 XFF 伪造或虚增为 CRITICAL
        McpCallContext directCtx = new McpCallContext();
        directCtx.setRequestId("req-mcp-w3-direct");
        directCtx.setIp("172.16.21.230");
        directCtx.setRemoteIp("172.16.21.230");
        directCtx.setHttp("POST /mcp");

        Map<String, Object> directDelResp = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{"
                        + "\"name\":\"infra_config_write\",\"arguments\":{"
                        + "\"action\":\"delete-config\",\"namespaceId\":\"n-qa\","
                        + "\"group\":\"DEFAULT_GROUP\",\"dataId\":\"mysql_conn.properties\","
                        + "\"expectedMd5\":\"abc\",\"confirm\":true}}}",
                authHeader, directCtx);
        assertEquals(-32003, ((Map<?, ?>) directDelResp.get("error")).get("code"));

        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setChannel(InfraSecurityAuditRecord.CHANNEL_MCP);
        filter.setGuardTriggered(InfraSecurityAuditService.GUARD_MASKED_CONFIG_WRITE_FORBIDDEN);
        List<InfraSecurityAuditRecord> records = securityAuditService.query(filter);
        assertEquals(3, records.size());
        for (InfraSecurityAuditRecord rec : records) {
            assertEquals("qa-config-agent", rec.getActorName());
            assertEquals(expectedKeyId, rec.getKeyId());
            assertEquals(expectedKeyId, rec.getActorId());
            assertEquals("172.16.21.230", rec.getClientIp());
            assertNotNull(rec.getRemoteIp());
            assertNotNull(rec.getRequestId());
            assertEquals("/mcp", rec.getPath());
            assertEquals(InfraSecurityAuditRecord.RISK_HIGH, rec.getRiskLevel());
            assertFalse(rec.isXffSpoofSuspected(), "正常反代与直连同源场景绝不可误报 XFF 伪造");
            assertTrue(securityAuditService.verifyIntegrity(rec));
        }

        InfraSecurityAuditRecord proxiedRecord = records.stream()
                .filter(r -> "req-mcp-w3-proxied".equals(r.getRequestId()) && "CONFIG_PUBLISH".equals(r.getAction()))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals("127.0.0.1", proxiedRecord.getRemoteIp());
        assertEquals("172.16.21.230", proxiedRecord.getClientIp());

        InfraSecurityAuditRecord directRecord = records.stream()
                .filter(r -> "req-mcp-w3-direct".equals(r.getRequestId()))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals("172.16.21.230", directRecord.getRemoteIp());
        assertEquals("172.16.21.230", directRecord.getClientIp());

        // 3) 自定义 infrastructure.audit.trusted-proxies（如 10.0.0.5）经 securityAuditService.getClientIpResolver() 复用
        securityAuditService.setClientIpResolver(
                new io.github.dengmeiluan.infra.security.TrustedClientIpResolver(Arrays.asList("127.0.0.1", "10.0.0.5")));
        McpCallContext customProxyCtx = new McpCallContext();
        customProxyCtx.setRequestId("req-mcp-w3-custom-proxy");
        customProxyCtx.setIp("172.16.21.230");
        customProxyCtx.setRemoteIp("10.0.0.5");
        customProxyCtx.setHttp("POST /mcp");
        Map<String, Object> customResp = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{"
                        + "\"name\":\"infra_config_write\",\"arguments\":{"
                        + "\"action\":\"delete-config\",\"namespaceId\":\"n-qa\","
                        + "\"group\":\"DEFAULT_GROUP\",\"dataId\":\"mysql_conn.properties\","
                        + "\"expectedMd5\":\"abc\",\"confirm\":true}}}",
                authHeader, customProxyCtx);
        assertEquals(-32003, ((Map<?, ?>) customResp.get("error")).get("code"));

        List<InfraSecurityAuditRecord> afterCustom = securityAuditService.query(filter);
        InfraSecurityAuditRecord customRecord = afterCustom.stream()
                .filter(r -> "req-mcp-w3-custom-proxy".equals(r.getRequestId()))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals("10.0.0.5", customRecord.getRemoteIp());
        assertEquals("172.16.21.230", customRecord.getClientIp());
        assertFalse(customRecord.isXffSpoofSuspected());
    }

    private static void assertNoSecretsLeaked(String text, String where) {
        assertNotNull(text, where + " 文本不得为 null");
        for (String secret : Arrays.asList(
                "RoSecret!11", "RwSecret!22", "DbPass!33", "LegacyPass!44",
                "LTAI5tQaKey55", "SkSecret!66", "TokSecret!77", "PrivKey!88",
                "JdbcPass!99", "SqlSrv!10", "RedisPass!11", "AmqpPass!12",
                "HttpPass!13", "HttpsPass!14", "HistoryV2!99")) {
            assertFalse(text.contains(secret), where + " 泄露明文凭据: " + secret);
        }
    }

    private static InfrastructureConfigCenterProperties.Namespace ns(
            String id, String name, String env) {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId(id);
        namespace.setNamespaceName(name);
        namespace.setEnvironment(env);
        return namespace;
    }

    private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances() {
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map =
                new LinkedHashMap<String, InfrastructureModuleProperties.NacosDataPlaneInstance>();
        for (String env : Arrays.asList("qa", "uat", "prod")) {
            InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            instance.setEnabled(true);
            instance.setEnvironment(env);
            instance.setInstanceId("mse-" + env);
            instance.setRegionId("cn-hangzhou");
            instance.setServerAddress("mse-" + env + ".example.com:8848");
            map.put(env, instance);
        }
        return map;
    }

    private static NacosDataPlaneClient.ConfigPage page(final List<NacosConfigMetadata> items) {
        return new NacosDataPlaneClient.ConfigPage() {
            @Override
            public List<NacosConfigMetadata> getItems() {
                return items;
            }

            @Override
            public long getTotalCount() {
                return items.size();
            }
        };
    }
}
