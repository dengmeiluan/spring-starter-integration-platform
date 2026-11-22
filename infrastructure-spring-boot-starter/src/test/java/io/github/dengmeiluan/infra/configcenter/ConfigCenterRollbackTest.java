package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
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
 * 配置回滚服务链（2026-11-22 一键回滚）的行为锁：
 * <ul>
 *   <li>成功链：守卫（public 两道红线/组白名单/生产开关，判据同 publish）→ 取历史
 *       <b>未脱敏</b>原文 → 重读远端与 expectedMd5 比对 → casMd5=当前远端 MD5 下发 →
 *       结果回填「回滚后内容」（历史原文）的 MD5；</li>
 *   <li>expectedMd5 不匹配 → ROLLBACK_CONFLICT，且<b>绝不</b>碰写通道；</li>
 *   <li>public 命名空间两形态无条件拒；生产命名空间与发布<b>同门开关</b>
 *       （allow-publish-production 默认拒，PRODUCTION_ROLLBACK_FORBIDDEN）；</li>
 *   <li>历史不可用（数据面 HISTORY_NOT_AVAILABLE）原样上抛（REST→409）+ null 原文兜底；</li>
 *   <li>审计 opType=ROLLBACK：成功行 reason_code=ROLLBACK_FROM_nid_&lt;nid&gt; 溯源码
 *       （审计表没有 nid 列），失败行 reason_code=失败短码。</li>
 * </ul>
 * 数据面在服务测试里一律 mock（判例同 ConfigCenterPublishTests / ConfigCenterDeleteTests）。
 */
class ConfigCenterRollbackTest {

    private static final long NID = 101L;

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
        service = serviceFor("qa");
    }

    @Test
    void happyPathRollsBackHistoryContentWithCasAndReturnsNewMd5() {
        // 远端当前=k=v2（被改坏的内容），历史版本 nid=101 的原文=k=v（要回去的版本）
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(NID))).thenReturn("k=v");
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v2");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v2"))))
                .thenReturn("true");

        InfrastructureConfigRollbackResult result = service.rollback(
                request("n-qa", null, "app.properties", NID,
                        DefaultInfrastructureConfigCenterService.md5Hex("k=v2")));

        assertEquals("n-qa", result.getNamespaceId());
        assertEquals("DEFAULT_GROUP", result.getGroup(),
                "空分组归一为 DEFAULT_GROUP（与 getConfig/publish/delete 同口径）");
        assertEquals("app.properties", result.getDataId());
        assertEquals(NID, result.getNid(), "结果带回滚源 nid——对账「这次回滚落到哪版」");
        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v"), result.getMd5(),
                "结果 md5 必须是回滚后内容（历史原文）的 MD5，供编辑器做下一次 baseMd5");
        assertTrue(result.getRolledBackAtEpochMs() > 0);
        // casMd5=回滚前远端当前内容的 MD5（不是历史版本 md5——CAS 锁的是「现在」，publish 同构）
        verify(client).publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v2")));
        // 审计行：op_type=ROLLBACK；成功行 reason_code 落 nid 溯源码（表没有 nid 列）
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v"), true,
                "ROLLBACK_FROM_nid_" + NID,
                InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);
    }

    @Test
    void staleExpectedMd5MeansRollbackConflictAndNeverTouchesTheWriteChannel() {
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(NID))).thenReturn("k=v");
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v3");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        NID, DefaultInfrastructureConfigCenterService.md5Hex("k=v2"))));

        assertEquals(InfrastructureConfigCenterErrorCode.ROLLBACK_CONFLICT,
                exception.getErrorCode(),
                "想覆盖的基线已被别人改：语义是「刷新后重试」，绝不无锁盲滚盖掉新版本");
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "ROLLBACK_CONFLICT",
                InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);
    }

    @Test
    void publicNamespaceIsRefusedUnconditionallyInBothShapes() {
        // 第一道：namespaceId 字面 public（必填守卫之前就拒）
        InfrastructureConfigCenterException literal = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("public", "DEFAULT_GROUP", "app.properties",
                        NID, "0a1b2c3d")));
        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                literal.getErrorCode());
        verify(audit).recordPublish("public", "DEFAULT_GROUP", "app.properties", null,
                false, "PUBLIC_WRITE_FORBIDDEN",
                InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);
        verifyNoInteractions(client);

        // 第二道：namespaceId 非字面 public、登记表显示名叫 public
        props.setNamespaces(Collections.singletonList(publicNamedNs()));
        service = serviceFor("qa");
        InfrastructureConfigCenterException display = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("n-custom", "DEFAULT_GROUP", "app.properties",
                        NID, "0a1b2c3d")));
        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                display.getErrorCode());
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void productionNamespaceIsRefusedByDefaultAndSharesThePublishSwitch() {
        setUpProduction();

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("n-prd", "DEFAULT_GROUP", "app.properties",
                        NID, "0a1b2c3d")));

        assertEquals(InfrastructureConfigCenterErrorCode.PRODUCTION_ROLLBACK_FORBIDDEN,
                exception.getErrorCode(),
                "生产默认拒回滚（fail-closed，与发布同门开关）");
        // 拒回滚在取历史/读原文之前裁决——读/写通道都不该被碰
        verifyNoInteractions(client);
        verify(audit).recordPublish("n-prd", "DEFAULT_GROUP", "app.properties", null,
                false, "PRODUCTION_ROLLBACK_FORBIDDEN",
                InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);

        // 同门开关：allow-publish-production 显式打开 → 回滚放行（回滚就是覆盖写，一体决策）
        props.setAllowPublishProduction(true);
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(NID))).thenReturn("k=v");
        when(client.readConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v2");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v2"))))
                .thenReturn("true");

        InfrastructureConfigRollbackResult result = service.rollback(
                request("n-prd", "DEFAULT_GROUP", "app.properties", NID,
                        DefaultInfrastructureConfigCenterService.md5Hex("k=v2")));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v"), result.getMd5());
    }

    @Test
    void historyNotAvailablePropagatesWithAuditBeforeAnyWrite() {
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(NID)))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        NID, "0a1b2c3d")));

        // 与 /history 端点同语义（REST→409）：数据面不具备历史能力时绝不伪造「回滚成功」
        assertEquals(InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE,
                exception.getErrorCode());
        verify(client, never()).readConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString());
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "HISTORY_NOT_AVAILABLE",
                InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);
    }

    @Test
    void nullHistoryContentIsRefusedAsNotAvailableInsteadOfPublishingEmpty() {
        // 形态兜底：null 原文不可发布（发布 null=清空配置，那不是回滚语义）
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(NID))).thenReturn(null);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        NID, "0a1b2c3d")));

        assertEquals(InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE,
                exception.getErrorCode());
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void dataPlaneCasMissPropagatesWithAudit() {
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(NID))).thenReturn("k=v");
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v2");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v2"))))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        NID, DefaultInfrastructureConfigCenterService.md5Hex("k=v2"))));

        // 本地比对通过、数据面 casMd5 未命中（比对与落库之间的竞态窗口）：原码上抛 + 审计
        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT, exception.getErrorCode());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "PUBLISH_CONFLICT",
                InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);
    }

    /**
     * ETag 取码通道的引号归一判例（publish/delete 链同款）：前端原样回传 "hex" 形态
     * 必须与裸 hex 等价，否则回滚恒 409 死循环（重新拉取拿到的还是带引号 ETag）。
     */
    @Test
    void quotedExpectedMd5FromEtagChannelIsEquivalentToBareHex() {
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(NID))).thenReturn("k=v");
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v2");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v2"))))
                .thenReturn("true");

        String bare = DefaultInfrastructureConfigCenterService.md5Hex("k=v2");
        InfrastructureConfigRollbackResult result = service.rollback(
                request("n-qa", "DEFAULT_GROUP", "app.properties", NID, "\"" + bare + "\""));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v"), result.getMd5(),
                "带引号 expectedMd5 与裸 hex 等价（归一剥成对引号）");
    }

    @Test
    void missingCurrentRemoteConfigSurfacesAsConfigNotFound() {
        when(client.getConfigHistoryContent(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq(NID))).thenReturn("k=v");
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn(null);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        NID, "0a1b2c3d")));

        // 当前配置已不存在：没有可回滚的坐标，如实 CONFIG_NOT_FOUND（不假装成功）
        assertEquals(InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND,
                exception.getErrorCode());
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void invisibleGroupIsRefusedAsConfigNotFound() {
        props.setGroups(Collections.singletonList("ALLOWED_GROUP"));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.rollback(request("n-qa", "SECRET_GROUP", "app.properties",
                        NID, "0a1b2c3d")));

        // 可见性开关必须同时管住「回滚」（与列表/原文/历史/发布/删除同判例）
        assertEquals(InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND,
                exception.getErrorCode());
        verifyNoInteractions(client);
    }

    @Test
    void missingRequiredFieldsRejectedAsBadRequest() {
        assertThrows(BizException.class, () -> service.rollback(null));
        assertThrows(BizException.class, () -> service.rollback(
                request(" ", "G", "a.properties", NID, "md5")));
        assertThrows(BizException.class, () -> service.rollback(
                request("n-qa", "G", " ", NID, "md5")));
        // nid 缺失/≤0 无版本语义
        assertThrows(BizException.class, () -> service.rollback(
                request("n-qa", "G", "a.properties", null, "md5")));
        assertThrows(BizException.class, () -> service.rollback(
                request("n-qa", "G", "a.properties", 0L, "md5")));
        // expectedMd5 必填：回滚没有「可空=无锁」契约位（覆盖写不允许盲滚）
        assertThrows(BizException.class, () -> service.rollback(
                request("n-qa", "G", "a.properties", NID, " ")));
        verifyNoInteractions(client);
    }

    // ── 夹具 ──────────────────────────────────────────────────────────────

    private DefaultInfrastructureConfigCenterService serviceFor(String environment) {
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances(environment));
        return new DefaultInfrastructureConfigCenterService(props, module, gateway, client, audit);
    }

    private void setUpProduction() {
        props.setNamespaces(Collections.singletonList(ns("n-prd", "prod")));
        service = serviceFor("prod");
    }

    private static InfrastructureConfigRollbackRequest request(
            String namespaceId, String group, String dataId, Long nid, String expectedMd5) {
        InfrastructureConfigRollbackRequest request = new InfrastructureConfigRollbackRequest();
        request.setNamespaceId(namespaceId);
        request.setGroup(group);
        request.setDataId(dataId);
        request.setNid(nid);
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
