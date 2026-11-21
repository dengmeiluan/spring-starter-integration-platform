package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * 配置发布服务链（2026-11-21 配置写路径）的行为锁：
 * <ul>
 *   <li>成功链：重读远端原文 → baseMd5 比对 → casMd5=当前远端 MD5 下发 →
 *       结果回填「发布后内容」的 MD5（下一次发布的 baseMd5）；</li>
 *   <li>baseMd5 不匹配 → PUBLISH_CONFLICT，且<b>绝不</b>碰写通道；</li>
 *   <li>生产命名空间：开关默认关 → PRODUCTION_PUBLISH_FORBIDDEN（读通道都不碰）；
 *       开关显式开 → 放行；</li>
 *   <li>每次发布决策都落 starter 内部审计（verify mock），坐标摘要式。</li>
 * </ul>
 * 数据面在服务测试里一律 mock（mock 环境无真实 Nacos）。
 */
class ConfigCenterPublishTests {

    private MseNacosGateway gateway;
    private NacosDataPlaneClient client;
    private InfrastructureConfigCenterProperties props;
    private InfrastructureConfigPublishAuditService audit;
    private DefaultInfrastructureConfigCenterService service;

    @BeforeEach
    void setUp() {
        gateway = mock(MseNacosGateway.class);
        client = mock(NacosDataPlaneClient.class);
        audit = mock(InfrastructureConfigPublishAuditService.class);
        props = new InfrastructureConfigCenterProperties();
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        props.setNamespaces(Collections.singletonList(ns("n-qa", "qa")));
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances("qa"));
        service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client, audit);
    }

    @Test
    void publishSendsCasEqualToCurrentRemoteMd5AndReturnsNewContentMd5() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v"))))
                .thenReturn("true");

        InfrastructureConfigPublishRequest request = request("n-qa", null, "app.properties",
                "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("k=v"));
        InfrastructureConfigPublishResult result = service.publish(request);

        assertEquals("n-qa", result.getNamespaceId());
        assertEquals("DEFAULT_GROUP", result.getGroup(), "空分组归一为 DEFAULT_GROUP（与 getConfig 同口径）");
        assertEquals("app.properties", result.getDataId());
        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2\n"), result.getMd5(),
                "结果 md5 必须是发布后内容（请求 content）的 MD5，供编辑器做下一次 baseMd5");
        assertTrue(result.getPublishedAtEpochMs() > 0);
        verify(client).publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v")));
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v2\n"), true, null);
    }

    /**
     * 2026-11-21 波9 兵蚁 P1 实锤修复的回归锁：GET /config 的 ETag 头按 RFC 7232 带引号
     * （Controller {@code "\"" + etag + "\""}），前端取码通道原样回传 baseMd5——service
     * 归一剥成对引号后必须与裸 hex 等价，否则编辑模式首次发布恒 409（重新拉取拿到的
     * 还是带引号 ETag，死循环）。此前分层盲区：service 测试传裸值、前端契约只断言透传，
     * 「带引号回传→裸值比对」闭环无人测。
     */
    @Test
    void quotedBaseMd5FromEtagChannelIsEquivalentToBareHex() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v"))))
                .thenReturn("true");

        // 带引号形态（HTTP ETag 头原样回传）
        String bare = DefaultInfrastructureConfigCenterService.md5Hex("k=v");
        InfrastructureConfigPublishResult result = service.publish(
                request("n-qa", "DEFAULT_GROUP", "app.properties", "k=v2\n", "\"" + bare + "\""));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2\n"), result.getMd5(),
                "带引号 baseMd5 必须与裸 hex 等价（归一剥成对引号）");
        // 半截/单侧引号不是合法取码形态：不剥、CAS 自然不命中（fail-closed 方向安全）
        assertThrows(InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        "k=v2\n", bare + "\"")),
                "单侧引号不归一——CAS 不命中即冲突，不是剥了再比");
    }

    @Test
    void staleBaseMd5MeansConflictAndNeverTouchesTheWriteChannel() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("别人改过的内容"))));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT, exception.getErrorCode(),
                "远端内容已被修改：语义是「刷新后重试」，绝不无锁覆盖");
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "PUBLISH_CONFLICT");
    }

    @Test
    void productionNamespaceIsRefusedByDefaultBeforeAnyDataPlaneCall() {
        setUpProduction();

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-prd", "DEFAULT_GROUP", "app.properties",
                        "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("k=v"))));

        assertEquals(InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN,
                exception.getErrorCode(), "生产命名空间默认拒发（fail-closed）");
        // 生产拒发在读原文之前裁决——读通道都不该被碰
        verifyNoInteractions(client);
        verify(audit).recordPublish("n-prd", "DEFAULT_GROUP", "app.properties", null,
                false, "PRODUCTION_PUBLISH_FORBIDDEN");
    }

    @Test
    void productionNamespacePublishesWhenSwitchIsExplicitlyEnabled() {
        setUpProduction();
        props.setAllowPublishProduction(true);
        when(client.readConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(AliyunCredentialDomain.class), anyString(), anyString(),
                eq("n-prd"), eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v"))))
                .thenReturn("true");

        InfrastructureConfigPublishResult result = service.publish(
                request("n-prd", "DEFAULT_GROUP", "app.properties",
                        "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("k=v")));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2\n"), result.getMd5());
        verify(audit).recordPublish("n-prd", "DEFAULT_GROUP", "app.properties",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v2\n"), true, null);
    }

    @Test
    void dataPlaneConflictPropagatesWithAudit() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2\n"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v"))))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        "k=v2\n", DefaultInfrastructureConfigCenterService.md5Hex("k=v"))));

        // 本地比对通过、数据面 casMd5 未命中（比对与落库之间的竞态窗口）：同码上抛 + 审计
        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT, exception.getErrorCode());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "PUBLISH_CONFLICT");
    }

    // ── 夹具 ──────────────────────────────────────────────────────────────

    private void setUpProduction() {
        props.setNamespaces(Collections.singletonList(ns("n-prd", "prod")));
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances("prod"));
        service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client, audit);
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

    private static InfrastructureConfigCenterProperties.Namespace ns(
            String namespaceId, String environment) {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId(namespaceId);
        namespace.setNamespaceName(environment);
        namespace.setEnvironment(environment);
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
