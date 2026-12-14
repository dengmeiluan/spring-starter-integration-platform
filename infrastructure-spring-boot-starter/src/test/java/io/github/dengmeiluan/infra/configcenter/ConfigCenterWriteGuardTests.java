package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchPublishRequest;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.web.InfrastructureConfigCenterController;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 配置中心写侧红线矩阵（2026-11-21 用户红线 + 写侧闭环）。
 *
 * <p>用户原话：「配置中心即使提供写功能，生产public分组不允许提供写功能严格禁止」
 * 「默认生产其他也不可以写」。矩阵：
 * <ul>
 *   <li>public 命名空间 ×（allow-publish-production 开/关）→ 恒拒
 *       PUBLIC_WRITE_FORBIDDEN（无任何开关可放行，优先级高于生产开关）；</li>
 *   <li>public 判据三形态：namespaceId 空串 / 字面 'public' / 显示名 'public'；</li>
 *   <li>生产其他命名空间 × 默认拒（PRODUCTION_PUBLISH_FORBIDDEN）× 开关 true 放行；</li>
 *   <li>非生产命名空间可写；读路径（列表/原文）不受 public 禁写影响——public 仍可读；</li>
 *   <li>CREATE 哨兵（新建配置）：远端不存在 → 跳过 CAS 直发（casMd5=空内容 MD5）；
 *       远端已存在 → PUBLISH_CONFLICT（CREATE 不可当覆盖用）。</li>
 * </ul>
 * 数据面一律 mock（mock 环境无真实 Nacos）。
 */
class ConfigCenterWriteGuardTests {

    private MseNacosGateway gateway;
    private NacosDataPlaneClient client;
    private InfrastructureConfigPublishAuditService audit;
    private InfrastructureConfigCenterProperties props;
    private DefaultInfrastructureConfigCenterService service;

    @BeforeEach
    void setUp() {
        gateway = mock(MseNacosGateway.class);
        client = mock(NacosDataPlaneClient.class);
        audit = mock(InfrastructureConfigPublishAuditService.class);
        props = new InfrastructureConfigCenterProperties();
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        props.setNamespaces(Collections.singletonList(ns("ns-qa", "qa")));
        service = new DefaultInfrastructureConfigCenterService(
                props, module("qa"), gateway, client, audit);
    }

    // ── 红线矩阵：public 无条件禁写 ──────────────────────────────────────────

    @Test
    void publicNamespaceIsRefusedEvenWithProductionSwitchEnabled() {
        setUpNamespace("public", "prod");
        // 开关显式打开：public 依然拒——红线优先级高于 allow-publish-production
        props.setAllowPublishProduction(true);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("public", "DEFAULT_GROUP", "app.properties",
                        "k=v\n", "0123abcd")));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                exception.getErrorCode(), "public 命名空间无条件禁写（开关 true 也拒）");
        verifyNoInteractions(client);
        verify(audit).recordPublish(eq("public"), eq("DEFAULT_GROUP"), eq("app.properties"),
                eq(null), eq(false), eq("PUBLIC_WRITE_FORBIDDEN"));
    }

    @Test
    void publicNamespaceIsRefusedWithSwitchOffToo() {
        setUpNamespace("public", "qa");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("public", "DEFAULT_GROUP", "app.properties",
                        "k=v\n", "0123abcd")));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                exception.getErrorCode(), "public 命名空间无条件禁写（非生产也一样拒）");
        verifyNoInteractions(client);
    }

    @Test
    void blankNamespaceIdIsTreatedAsPublicAndRefused() {
        // Nacos 语义：不带 tenant 的请求默认落 public 命名空间——空串同样是 public
        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("", "DEFAULT_GROUP", "app.properties",
                        "k=v\n", "0123abcd")));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                exception.getErrorCode(), "空 namespaceId（Nacos 默认 public）按 public 拒写");
        verifyNoInteractions(client);
    }

    @Test
    void namespaceWhoseDisplayNameIsPublicIsRefused() {
        // 登记表形态：namespaceId 是别的字面量、显示名叫 public——同样按 public 对待
        setUpNamespace("shared-1234", "qa");
        props.setNamespaces(Collections.singletonList(displayNameNs("shared-1234", "public", "qa")));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("shared-1234", "DEFAULT_GROUP", "app.properties",
                        "k=v\n", "0123abcd")));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                exception.getErrorCode(), "显示名 'public' 的命名空间同样禁写");
        verifyNoInteractions(client);
    }

    // ── 红线矩阵：生产其他命名空间（非 public）默认拒、开关放行 ─────────────

    @Test
    void productionNamespaceOtherThanPublicIsRefusedByDefault() {
        setUpNamespace("n-prd", "prod");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-prd", "DEFAULT_GROUP", "app.properties",
                        "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("k=v"))));

        assertEquals(InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN,
                exception.getErrorCode(), "生产其他命名空间默认禁写（复验：语义保持）");
        verifyNoInteractions(client);
        verify(audit).recordPublish(eq("n-prd"), eq("DEFAULT_GROUP"), eq("app.properties"),
                eq(null), eq(false), eq("PRODUCTION_PUBLISH_FORBIDDEN"));
    }

    @Test
    void nonWhitelistEnvironmentsAreTreatedAsProductionFailClosed() {
        for (String env : new String[]{"prd", "production", "intl-prd", "spider", "staging", "unknown"}) {
            props.setNamespaces(Collections.singletonList(ns("ns-" + env, env)));
            service = new DefaultInfrastructureConfigCenterService(
                    props, module("prod"), gateway, client, audit);
            InfrastructureConfigCenterException exception = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> service.publish(request("ns-" + env, "DEFAULT_GROUP", "app.properties",
                            "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("k=v"))),
                    env + " 必须按生产域 fail-closed 拒写");
            assertEquals(InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN,
                    exception.getErrorCode(), env);
            when(client.readConfig(any(), anyString(), anyString(), eq("ns-" + env),
                    eq("DEFAULT_GROUP"), eq("app.properties")))
                    .thenReturn("db.password=secret-" + env + "\n");
            InfrastructureConfigContentVO read = service.getConfig("ns-" + env, "DEFAULT_GROUP", "app.properties");
            assertTrue(read.isMasked(), env + " 读取配置原文必须默认脱敏");
            assertFalse(read.getContent().contains("secret-" + env));
        }
    }

    @Test
    void productionNamespaceOtherThanPublicIsAllowedWhenSwitchExplicitlyEnabled() {
        setUpNamespace("n-prd", "prod");
        props.setAllowPublishProduction(true);
        when(client.readConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v"))))
                .thenReturn("true");

        assertNotNull(service.publish(request("n-prd", "DEFAULT_GROUP", "app.properties",
                        "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("k=v"))),
                "开关显式打开时生产其他命名空间放行（复验：语义保持）");
        verify(audit).recordPublish(eq("n-prd"), eq("DEFAULT_GROUP"), eq("app.properties"),
                anyString(), eq(true), eq(null));
    }

    // ── 红线矩阵：非生产可写、public 读路径不受影响 ─────────────────────────

    @Test
    void nonProductionNamespaceIsWritable() {
        when(client.readConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v"))))
                .thenReturn("true");

        assertNotNull(service.publish(request("ns-qa", "DEFAULT_GROUP", "app.properties",
                "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("k=v"))),
                "非生产命名空间照常可写（红线只圈 public 与生产）");
    }

    @Test
    void publicNamespaceRemainsReadable() {
        // 读路径不受禁写影响：public 的列表与原文照常（禁的是写，不是读）
        setUpNamespace("public", "qa");
        when(client.browseConfigPage(any(), anyString(), anyString(), eq("public"),
                eq("*"), eq(null), eq(1), eq(50)))
                .thenReturn(pageOf(new io.github.dengmeiluan.infra.model.NacosConfigMetadata(
                        "shared.properties", "DEFAULT_GROUP", "PROPERTIES")));
        when(client.readConfig(any(), anyString(), anyString(), eq("public"),
                eq("DEFAULT_GROUP"), eq("shared.properties"))).thenReturn("k=v");

        PageResult<io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO> listed =
                service.listConfigs("public", null, null, 1, 50);
        assertEquals(1, listed.getRecords().size(), "public 命名空间列表照常可读");

        InfrastructureConfigContentVO content =
                service.getConfig("public", "DEFAULT_GROUP", "shared.properties");
        assertEquals("k=v", content.getContent(), "public 命名空间原文照常可读");
    }

    // ── CREATE 哨兵（新建配置） ──────────────────────────────────────────────

    @Test
    void createSentinelPublishesWithoutCasWhenRemoteAbsent() {
        when(client.readConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("brand-new.properties")))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.publishConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("brand-new.properties"), eq("k=v\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex(""))))
                .thenReturn("true");

        InfrastructureConfigPublishResult result = service.publish(request(
                "ns-qa", "DEFAULT_GROUP", "brand-new.properties", "k=v\n", "CREATE"));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v\n"), result.getMd5());
        verify(client).publishConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("brand-new.properties"), eq("k=v\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("")));
        verify(audit).recordPublish(eq("ns-qa"), eq("DEFAULT_GROUP"), eq("brand-new.properties"),
                eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v\n")), eq(true), eq(null));
    }

    @Test
    void createSentinelRefusesWhenRemoteAlreadyExists() {
        when(client.readConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("ns-qa", "DEFAULT_GROUP", "app.properties",
                        "k=v2\n", "CREATE")));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT,
                exception.getErrorCode(), "CREATE 不可当覆盖用：远端已存在 → 冲突");
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void createSentinelIsAlsoRefusedForPublicNamespace() {
        setUpNamespace("public", "qa");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("public", "DEFAULT_GROUP", "new.properties",
                        "k=v\n", "CREATE")));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                exception.getErrorCode(), "public 禁建同红线（新建也是写）");
        verifyNoInteractions(client);
    }

    // ── 判据单源 ─────────────────────────────────────────────────────────────

    @Test
    void createRejectsMaskedSecretPlaceholdersRegardlessOfEnvironmentMaskingSwitch() {
        for (boolean maskAll : new boolean[]{false, true}) {
            props.setMaskAllSecrets(maskAll);
            for (String content : new String[]{
                    "db.password=******\n",
                    "db.password=prefix-******-suffix\n",
                    "{\"db\":{\"password\":\"******\"}}",
                    "api.token: '[REDACTED]'\n",
                    "private-key: |\n  ******\n",
                    "redis.url=redis://:******@qa-redis:6379/0\n"}) {
                InfrastructureConfigCenterException exception = assertThrows(
                        InfrastructureConfigCenterException.class,
                        () -> service.publish(request("ns-qa", "DEFAULT_GROUP", "new.yaml", content, "CREATE")),
                        "CREATE 必须拒绝敏感字段脱敏占位符，maskAll=" + maskAll);
                assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN,
                        exception.getErrorCode());
            }
        }
        verifyNoInteractions(client);
        verify(audit, org.mockito.Mockito.times(12)).recordPublish(
                "ns-qa", "DEFAULT_GROUP", "new.yaml", null, false, "MASKED_CONFIG_WRITE_FORBIDDEN");
    }

    @Test
    void updateRejectsNewMaskedSecretsEvenWhenCurrentConfigContainsNoSecrets() {
        String current = "app.name=orders\n";
        when(client.readConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn(current);
        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("ns-qa", "DEFAULT_GROUP", "app.properties",
                        "app.name=orders\ndb.password=******\n",
                        DefaultInfrastructureConfigCenterService.md5Hex(current))));
        assertEquals(InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN,
                exception.getErrorCode());
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void batchPublishRejectsMaskedCreateAndUpdateWhilePublishingSafeItem() {
        String current = "app.name=orders\n";
        when(client.readConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("update.properties"))).thenReturn(current);
        InfrastructureConfigBatchPublishRequest body = new InfrastructureConfigBatchPublishRequest();
        body.setItems(Arrays.asList(
                request("ns-qa", "DEFAULT_GROUP", "create.properties", "db.password=******\n", "CREATE"),
                request("ns-qa", "DEFAULT_GROUP", "update.properties", "api.token=__REDACTED__\n",
                        DefaultInfrastructureConfigCenterService.md5Hex(current)),
                request("ns-qa", "DEFAULT_GROUP", "safe.properties", "app.name=orders\n", "CREATE")));
        InfrastructureConfigCenterController controller = new InfrastructureConfigCenterController(
                service, mock(InfrastructureAuditEnrichment.class),
                mock(InfrastructureAuditDigestService.class), audit);

        InfrastructureConfigBatchResult result = controller.batchPublish(body,
                new org.springframework.mock.web.MockHttpServletRequest(
                        "POST", "/api/infrastructure/config-center/batch-publish")).getBody().getData();

        assertEquals(3, result.getTotal());
        assertEquals(1, result.getSucceeded());
        assertEquals(2, result.getFailed());
        assertEquals("MASKED_CONFIG_WRITE_FORBIDDEN", result.getResults().get(0).getCode());
        assertEquals("MASKED_CONFIG_WRITE_FORBIDDEN", result.getResults().get(1).getCode());
        assertTrue(result.getResults().get(2).isSuccess());
        verify(client).publishConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("safe.properties"), eq("app.name=orders\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("")));
        verify(client, org.mockito.Mockito.times(1)).publishConfig(any(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void createAllowsRealTestSecretsAndNonSecretAsterisks() {
        String content = "db.password=real-qa-password\napp.banner=******\n# ****** separator\n";
        assertNotNull(service.publish(request("ns-qa", "DEFAULT_GROUP", "safe.properties", content, "CREATE")));
        verify(client).publishConfig(any(), anyString(), anyString(), eq("ns-qa"),
                eq("DEFAULT_GROUP"), eq("safe.properties"), eq(content),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("")));
    }

    @Test
    void isPublicNamespaceCoversAllThreeShapes() {
        assertTrue(DefaultInfrastructureConfigCenterService.isPublicNamespace(null, null),
                "空 namespaceId（Nacos 无 tenant 默认 public）");
        assertTrue(DefaultInfrastructureConfigCenterService.isPublicNamespace("  ", null));
        assertTrue(DefaultInfrastructureConfigCenterService.isPublicNamespace("public", null));
        assertTrue(DefaultInfrastructureConfigCenterService.isPublicNamespace("PUBLIC", null));
        assertTrue(DefaultInfrastructureConfigCenterService.isPublicNamespace(" Public ", null));
        assertTrue(DefaultInfrastructureConfigCenterService.isPublicNamespace("shared-1", "public"),
                "显示名 public 形态");
        assertFalse(DefaultInfrastructureConfigCenterService.isPublicNamespace("ns-qa", "qa"));
        assertFalse(DefaultInfrastructureConfigCenterService
                .isPublicNamespace("ns-qa", "qa-publications"), "显示名仅前缀含 public 不算");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────────

    private void setUpNamespace(String namespaceId, String environment) {
        props.setNamespaces(Collections.singletonList(ns(namespaceId, environment)));
        service = new DefaultInfrastructureConfigCenterService(
                props, module(environment), gateway, client, audit);
    }

    private static InfrastructureConfigCenterProperties.Namespace ns(
            String namespaceId, String environment) {
        return displayNameNs(namespaceId, environment, environment);
    }

    private static InfrastructureConfigCenterProperties.Namespace displayNameNs(
            String namespaceId, String namespaceName, String environment) {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId(namespaceId);
        namespace.setNamespaceName(namespaceName);
        namespace.setEnvironment(environment);
        return namespace;
    }

    private static InfrastructureModuleProperties module(String environment) {
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        instance.setEnabled(true);
        instance.setEnvironment(environment);
        instance.setInstanceId("mse-1");
        instance.setRegionId("cn-hangzhou");
        instance.setServerAddress("mse-" + environment + ".example.com:8848");
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map =
                new LinkedHashMap<String, InfrastructureModuleProperties.NacosDataPlaneInstance>();
        map.put(environment, instance);
        module.setNacosDataPlaneInstances(map);
        return module;
    }

    private static InfrastructureConfigPublishRequest request(
            String namespaceId, String group, String dataId, String content, String baseMd5) {
        InfrastructureConfigPublishRequest request = new InfrastructureConfigPublishRequest();
        request.setNamespaceId(namespaceId);
        request.setGroup(group);
        request.setDataId(dataId);
        request.setContent(content);
        request.setBaseMd5(baseMd5);
        return request;
    }

    private static NacosDataPlaneClient.ConfigPage pageOf(
            final io.github.dengmeiluan.infra.model.NacosConfigMetadata... items) {
        return new NacosDataPlaneClient.ConfigPage() {
            @Override
            public java.util.List<io.github.dengmeiluan.infra.model.NacosConfigMetadata> getItems() {
                return java.util.Arrays.asList(items);
            }

            @Override
            public long getTotalCount() {
                return items.length;
            }
        };
    }
}
