package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentMatchers;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 配置删除服务链（2026-11-21 波10 DELETE 链）的行为锁：
 * <ul>
 *   <li>守卫链完整镜像 publish：public 两道红线（namespaceId 本身 + 登记表显示名）→
 *       requireVisibleNamespace → groupVisible → 生产拒删<b>独立开关</b>
 *       allow-delete-production（默认拒，与 allow-publish-production 互不代开）；</li>
 *   <li>乐观锁（Nacos v1 DELETE 无 casMd5 → service 层先重读 + MD5 比对）：
 *       expectedMd5 不符 → DELETE_CONFLICT 且绝不碰删通道；expectedMd5 空=跳过比对；</li>
 *   <li>删后回读 404 校验兜底：删除后远端仍读得到内容 → DELETE_REJECTED
 *       （没删掉却报成功是事故）；</li>
 *   <li>审计 opType=DELETE（成功带被删内容 MD5——事后对账「删掉的是哪个版本」）。</li>
 * </ul>
 * 数据面在服务测试里一律 mock（判例同 ConfigCenterPublishTests）。
 */
public class ConfigCenterDeleteTests {

    private MseNacosGateway gateway;
    private NacosDataPlaneClient client;
    private InfrastructureConfigCenterProperties props;
    private InfrastructureConfigPublishAuditService audit;
    private DefaultInfrastructureConfigCenterService service;

    @Before
    public void setUp() {
        gateway = mock(MseNacosGateway.class);
        client = mock(NacosDataPlaneClient.class);
        audit = mock(InfrastructureConfigPublishAuditService.class);
        props = new InfrastructureConfigCenterProperties();
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        props.setNamespaces(Collections.singletonList(ns("n-qa", "qa")));
        service = serviceFor("qa");
    }

    private DefaultInfrastructureConfigCenterService serviceFor(String environment) {
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances(environment));
        return new DefaultInfrastructureConfigCenterService(props, module, gateway, client, audit);
    }

    @Test
    public void happyPathComparesMd5DeletesThenVerifiesByRereading404() {
        String contentMd5 = DefaultInfrastructureConfigCenterService.md5Hex("k=v");
        // 第一次读=删除前重读（比对用）；第二次读=删后回读兜底（读不到=删掉了）
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenReturn("k=v")
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("true");

        InfrastructureConfigDeleteResult result = service.deleteConfig(
                request("n-qa", null, "app.properties", contentMd5));

        assertEquals("n-qa", result.getNamespaceId());
        assertEquals("空分组归一为 DEFAULT_GROUP（与 getConfig/publish 同口径）",
                "DEFAULT_GROUP", result.getGroup());
        assertEquals("app.properties", result.getDataId());
        assertEquals("deletedMd5 = 被删内容（删除时刻远端原文）的 MD5——事后对账哪个版本被删",
                contentMd5, result.getDeletedMd5());
        assertTrue(result.getDeletedAtEpochMs() > 0);
        verify(client).deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"));
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties",
                contentMd5, true, null, InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
    }

    @Test
    public void staleExpectedMd5MeansDeleteConflictAndNeverTouchesDeleteChannel() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        DefaultInfrastructureConfigCenterService.md5Hex("别人改过的内容"))));

        assertEquals("想删的版本已被别人改：刷新后重试（或放弃），绝不盲删新版本",
                InfrastructureConfigCenterErrorCode.DELETE_CONFLICT, exception.getErrorCode());
        verify(client, never()).deleteConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "DELETE_CONFLICT", InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
    }

    @Test
    public void blankExpectedMd5SkipsComparisonAndDeletesBlindly() {
        // 可空=跳过比对（REST 契约允许；MCP 面刻意必填防误删——见 invoker 注释）
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenReturn("k=v")
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("true");

        InfrastructureConfigDeleteResult result =
                service.deleteConfig(request("n-qa", "DEFAULT_GROUP", "app.properties", " "));

        assertEquals("无锁删除也回被删内容 MD5（对账事实不因调用方省码而缺席）",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v"), result.getDeletedMd5());
        verify(client).deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"));
    }

    @Test
    public void postDeleteRereadStillFindingContentMeansRejectedNotSilentSuccess() {
        // 删除后回读仍拿得到内容：没删掉（或并发被重发）——如实 DELETE_REJECTED
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("true");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        DefaultInfrastructureConfigCenterService.md5Hex("k=v"))));

        assertEquals("删后回读兜底：内容仍在=没删掉，绝不报成功",
                InfrastructureConfigCenterErrorCode.DELETE_REJECTED, exception.getErrorCode());
        verify(audit).recordPublish(eq("n-qa"), eq("DEFAULT_GROUP"), eq("app.properties"),
                any(), eq(false), eq("DELETE_REJECTED"),
                eq(InfrastructureConfigPublishAuditService.OP_TYPE_DELETE));
    }

    @Test
    public void missingRemoteConfigSurfacesAsConfigNotFoundWithAudit() {
        // 预读读不到=没有可删的东西：如实 CONFIG_NOT_FOUND（不假装幂等成功——
        // 调用方坐标系里它应该存在，静默「删成功」会把「坐标写错」藏成「已清理」）
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("n-qa", "DEFAULT_GROUP", "app.properties", null)));

        assertEquals(InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND, exception.getErrorCode());
        verify(client, never()).deleteConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "CONFIG_NOT_FOUND", InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
    }

    @Test
    public void publicNamespaceIsRefusedUnconditionallyInBothShapes() {
        // 第一道：namespaceId 字面 public（必填守卫之前就拒）
        InfrastructureConfigCenterException literal = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("public", "DEFAULT_GROUP", "app.properties", null)));
        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                literal.getErrorCode());
        verify(audit).recordPublish("public", "DEFAULT_GROUP", "app.properties", null,
                false, "PUBLIC_WRITE_FORBIDDEN", InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
        verifyNoInteractions(client);

        // 第二道：namespaceId 非字面 public、登记表显示名叫 public
        props.setNamespaces(Collections.singletonList(publicNamedNs()));
        service = serviceFor("qa");
        InfrastructureConfigCenterException display = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("n-custom", "DEFAULT_GROUP", "app.properties", null)));
        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                display.getErrorCode());
        verify(client, never()).deleteConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString());
    }

    @Test
    public void productionNamespaceIsRefusedByDefaultAndIndependentFromPublishSwitch() {
        setUpProduction();

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("n-prd", "DEFAULT_GROUP", "app.properties", null)));

        assertEquals("生产默认拒删（fail-closed，独立开关）",
                InfrastructureConfigCenterErrorCode.PRODUCTION_DELETE_FORBIDDEN,
                exception.getErrorCode());
        // 拒删在读原文之前裁决——读/删通道都不该被碰
        verifyNoInteractions(client);
        verify(audit).recordPublish("n-prd", "DEFAULT_GROUP", "app.properties", null,
                false, "PRODUCTION_DELETE_FORBIDDEN",
                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);

        // 打开发布开关**不放行**删除：两开关刻意分开，敢发布≠敢删除
        props.setAllowPublishProduction(true);
        InfrastructureConfigCenterException still = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("n-prd", "DEFAULT_GROUP", "app.properties", null)));
        assertEquals(InfrastructureConfigCenterErrorCode.PRODUCTION_DELETE_FORBIDDEN,
                still.getErrorCode());
    }

    @Test
    public void productionNamespaceDeletesWhenDeleteSwitchIsExplicitlyEnabled() {
        setUpProduction();
        props.setAllowDeleteProduction(true);
        when(client.readConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenReturn("k=v")
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("true");

        InfrastructureConfigDeleteResult result = service.deleteConfig(
                request("n-prd", "DEFAULT_GROUP", "app.properties",
                        DefaultInfrastructureConfigCenterService.md5Hex("k=v")));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v"), result.getDeletedMd5());
        verify(audit).recordPublish("n-prd", "DEFAULT_GROUP", "app.properties",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v"), true, null,
                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
    }

    @Test
    public void invisibleGroupIsRefusedAsConfigNotFound() {
        props.setGroups(Collections.singletonList("ALLOWED_GROUP"));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("n-qa", "SECRET_GROUP", "app.properties", null)));

        // 可见性开关必须同时管住「删」（与列表/原文/历史/监听/发布同判例）
        assertEquals(InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND, exception.getErrorCode());
        verifyNoInteractions(client);
    }

    @Test
    public void dataPlaneFailureIsAuditedAndPropagated() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenReturn("k=v")
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.DELETE_REJECTED));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.deleteConfig(request("n-qa", "DEFAULT_GROUP", "app.properties", null)));

        assertEquals(InfrastructureConfigCenterErrorCode.DELETE_REJECTED, exception.getErrorCode());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "DELETE_REJECTED", InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
    }

    @Test
    public void missingRequiredFieldsRejectedAsBadRequest() {
        assertThrows(BizException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                service.deleteConfig(null);
            }
        });
        assertThrows(BizException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                service.deleteConfig(request(" ", "G", "a.properties", null));
            }
        });
        assertThrows(BizException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                service.deleteConfig(request("n-qa", "G", " ", null));
            }
        });
        verifyNoInteractions(client);
    }

    @Test
    public void quotedExpectedMd5FromEtagChannelIsEquivalentToBareHex() {
        // ETag 取码通道的引号归一判例（publish 链 P1 实锤同款）：前端原样回传
        // "hex" 形态必须与裸 hex 等价，否则删除恒 409 死循环
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenReturn("k=v")
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));
        when(client.deleteConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("true");

        String bare = DefaultInfrastructureConfigCenterService.md5Hex("k=v");
        InfrastructureConfigDeleteResult result = service.deleteConfig(
                request("n-qa", "DEFAULT_GROUP", "app.properties", "\"" + bare + "\""));

        assertEquals("带引号 expectedMd5 与裸 hex 等价（归一剥成对引号）",
                bare, result.getDeletedMd5());
    }

    // ── 夹具 ──────────────────────────────────────────────────────────────

    private void setUpProduction() {
        props.setNamespaces(Collections.singletonList(ns("n-prd", "prod")));
        service = serviceFor("prod");
    }

    private static InfrastructureConfigDeleteRequest request(
            String namespaceId, String group, String dataId, String expectedMd5) {
        InfrastructureConfigDeleteRequest request = new InfrastructureConfigDeleteRequest();
        request.setNamespaceId(namespaceId);
        request.setGroup(group);
        request.setDataId(dataId);
        request.setExpectedMd5(expectedMd5);
        return request;
    }

    private static InfrastructureConfigCenterProperties.Namespace ns(
            String namespaceId, String environment) {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId(namespaceId);
        namespace.setNamespaceName(environment);
        namespace.setEnvironment(environment);
        return namespace;
    }

    /** namespaceId 非字面 public、显示名是 public——第二道红线的覆盖形态。 */
    private static InfrastructureConfigCenterProperties.Namespace publicNamedNs() {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId("n-custom");
        namespace.setNamespaceName("public");
        namespace.setEnvironment("qa");
        return namespace;
    }

    private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances(
            String environment) {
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
        return map;
    }
}
