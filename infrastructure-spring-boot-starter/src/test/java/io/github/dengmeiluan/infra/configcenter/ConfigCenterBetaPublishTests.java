package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
 * 灰度（beta）发布服务链（2026-11-22 betaIps 全链）的行为锁，风格与断言口径照
 * {@link ConfigCenterRollbackTest}：
 * <ul>
 *   <li>betaIps 校验矩阵：合法（含空白容忍/去重）透传数据面 10 参形态；非法 IP
 *       （字母段 / 段值 &gt;255 / 前导零 / 空条目 / 少段）与超上限 21 条一律
 *       {@link BizException}（REST→400），<b>绝不</b>碰写通道；</li>
 *   <li>守卫链<b>全量复用</b>：public 两道红线 / 组白名单 / 生产开关对灰度同样生效
 *       （灰度也是写），失败审计照记；</li>
 *   <li>CAS 语义：beta 下重读远端比对的是<b>正式内容</b>（v1 按「请求方 IP ∈ betaIps」
 *       分流，服务端出网 IP 不在灰度列表），baseMd5 不匹配 → PUBLISH_CONFLICT，
 *       灰度不下发；</li>
 *   <li>审计：灰度成功行 reason_code=PUBLISH_BETA；正式成功行仍为 null（旧行为不变）；
 *       失败行维持失败短码（灰度标记不抢失败语义的列）。</li>
 * </ul>
 * 数据面在服务测试里一律 mock（判例同 ConfigCenterPublishTests / ConfigCenterRollbackTest）。
 */
class ConfigCenterBetaPublishTests {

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
    void betaPublishPassesNormalizedIpsToDataPlaneAndAuditsBetaMarker() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v")),
                eq("10.0.0.1,10.0.0.2")))
                .thenReturn("true");

        InfrastructureConfigPublishResult result = service.publish(request("n-qa", null,
                "app.properties", "k=v2", DefaultInfrastructureConfigCenterService.md5Hex("k=v"),
                " 10.0.0.1 , 10.0.0.2 ,10.0.0.1 "));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2"), result.getMd5());
        // betaIps 归一后透传数据面（trim+去重保序）——写通道收到的是 10 参灰度形态
        verify(client).publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v")),
                eq("10.0.0.1,10.0.0.2"));
        // 灰度成功行 reason_code 落 PUBLISH_BETA（流水徽标依据）
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v2"), true,
                DefaultInfrastructureConfigCenterService.REASON_CODE_PUBLISH_BETA);
    }

    @Test
    void normalPublishWithoutBetaIpsKeepsLegacyShapeAndNullAuditReason() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v"))))
                .thenReturn("true");

        InfrastructureConfigPublishResult result = service.publish(request("n-qa", null,
                "app.properties", "k=v2", DefaultInfrastructureConfigCenterService.md5Hex("k=v"), null));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2"), result.getMd5());
        // 正式发布（betaIps=null）：数据面走 9 参旧签名（既有调用/替身零变化）；
        // 成功行 reason_code 仍为 null（灰度标记只落在灰度行，不污染正式流水的读取面）
        verify(client).publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v")));
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v2"), true, null);
    }

    @Test
    void blankBetaIpsMeansFormalPublishNotBeta() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v"))))
                .thenReturn("true");

        service.publish(request("n-qa", null, "app.properties", "k=v2",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v"), "   "));

        // 空白 betaIps 归一为 null = 正式发布（既有语义零变化），审计不落 BETA 标记
        verify(client).publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v")));
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v2"), true, null);
    }

    /**
     * 校验矩阵（非法形态）：字母段 / 段值超 255 / 前导零 / 三段形态 / 空条目（尾逗号）/
     * Unicode 数字段。全部 BizException（REST→400），守卫链与写通道都不该被碰。
     */
    @Test
    void malformedBetaIpsIsRejectedAsBadRequestWithoutTouchingGuardsOrWrites() {
        for (String malformed : new String[]{
                "10.0.0",                    // 少段
                "10.0.0.1.2",                // 多段
                "10.0.0.256",                // 段值超 255
                "10.0.0.abc",                // 非数字段
                "10.0.0.01",                 // 前导零（非规范 IPv4 点分形态）
                "10.0.0.1,",                 // 尾逗号 = 空条目
                ",10.0.0.1",                 // 首逗号 = 空条目
                "10.0.0.1,,10.0.0.2",        // 中间空条目
                "10.0.0.1,::1",              // IPv6 不收（v1 betaIps 语义是客户端 IPv4）
                "10.0.0.1/24",               // CIDR 形态不收
                "\u0661\u0669\u0662.168.0.1", // Unicode 数字（阿拉伯-印度 192）——Character.isDigit
                                             // 与 Integer.parseInt 都认，等价把非 ASCII 形态当
                                             // 192 放行；判据必须钉死 ASCII（与客户端/前端同口径）
                "10.0.0.\u0661\u0662\u0663",  // 段尾 Unicode 数字（123）同拒
        }) {
            assertThrows(BizException.class,
                    () -> service.publish(request("n-qa", null, "app.properties", "k=v2",
                            DefaultInfrastructureConfigCenterService.md5Hex("k=v"), malformed)),
                    "非法形态必须 400：" + malformed);
        }
        verifyNoInteractions(client);
        verifyNoInteractions(audit);
    }

    @Test
    void overLimitBetaIpsListIsRejectedAsBadRequest() {
        StringBuilder ips = new StringBuilder();
        for (int i = 1; i <= 21; i++) {
            if (i > 1) {
                ips.append(',');
            }
            ips.append("10.0.0.").append(i);
        }
        assertThrows(BizException.class, () -> service.publish(request("n-qa", null,
                "app.properties", "k=v2",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v"), ips.toString())));
        verifyNoInteractions(client);
        verifyNoInteractions(audit);
    }

    @Test
    void exactlyTwentyBetaIpsIsWithinTheLimit() {
        StringBuilder ips = new StringBuilder();
        for (int i = 1; i <= 20; i++) {
            if (i > 1) {
                ips.append(',');
            }
            ips.append("10.0.0.").append(i);
        }
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v")),
                eq(ips.toString())))
                .thenReturn("true");

        InfrastructureConfigPublishResult result = service.publish(request("n-qa", null,
                "app.properties", "k=v2",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v"), ips.toString()));

        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2"), result.getMd5());
    }

    /** 灰度也过 public 两道红线（字面 public / 显示名 public）——灰度也是写，红线一体。 */
    @Test
    void publicNamespaceIsRefusedUnconditionallyEvenForBeta() {
        // 第一道：namespaceId 字面 public（必填守卫之前就拒）
        InfrastructureConfigCenterException literal = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("public", "DEFAULT_GROUP", "app.properties",
                        "k=v2", "0a1b2c3d", "10.0.0.1")));
        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                literal.getErrorCode());
        verify(audit).recordPublish("public", "DEFAULT_GROUP", "app.properties", null,
                false, "PUBLIC_WRITE_FORBIDDEN");
        verifyNoInteractions(client);

        // 第二道：登记表显示名叫 public
        props.setNamespaces(Collections.singletonList(publicNamedNs()));
        service = serviceFor("qa");
        InfrastructureConfigCenterException display = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-custom", "DEFAULT_GROUP", "app.properties",
                        "k=v2", "0a1b2c3d", "10.0.0.1")));
        assertEquals(InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN,
                display.getErrorCode());
        verifyNoWriteChannelTouched();
    }

    /** 生产默认拒对灰度同样生效（同门开关 allow-publish-production）；开关显式开 → 灰度放行。 */
    @Test
    void productionNamespaceIsRefusedByDefaultEvenForBetaAndAllowedAfterSwitch() {
        setUpProduction();

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-prd", "DEFAULT_GROUP", "app.properties",
                        "k=v2", "0a1b2c3d", "10.0.0.1")));
        assertEquals(InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN,
                exception.getErrorCode(), "灰度也是写：生产默认拒（fail-closed）");
        verifyNoInteractions(client);
        verify(audit).recordPublish("n-prd", "DEFAULT_GROUP", "app.properties", null,
                false, "PRODUCTION_PUBLISH_FORBIDDEN");

        // 同门开关：显式打开后灰度放行（开关语义与正式发布一体，不为灰度另设门）
        props.setAllowPublishProduction(true);
        when(client.readConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-prd"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v")),
                eq("10.0.0.1")))
                .thenReturn("true");
        InfrastructureConfigPublishResult result = service.publish(request("n-prd",
                "DEFAULT_GROUP", "app.properties", "k=v2",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v"), "10.0.0.1"));
        assertEquals(DefaultInfrastructureConfigCenterService.md5Hex("k=v2"), result.getMd5());
        verify(audit).recordPublish("n-prd", "DEFAULT_GROUP", "app.properties",
                DefaultInfrastructureConfigCenterService.md5Hex("k=v2"), true,
                DefaultInfrastructureConfigCenterService.REASON_CODE_PUBLISH_BETA);
    }

    /** 组白名单对灰度同样生效：可见性开关必须同时管住「灰度写」。 */
    @Test
    void invisibleGroupIsRefusedAsConfigNotFoundEvenForBeta() {
        props.setGroups(Collections.singletonList("ALLOWED_GROUP"));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-qa", "SECRET_GROUP", "app.properties",
                        "k=v2", "0a1b2c3d", "10.0.0.1")));
        assertEquals(InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND,
                exception.getErrorCode());
        verifyNoInteractions(client);
    }

    /**
     * CAS 语义（beta 下）：重读远端读到的仍是<b>正式内容</b>（服务端出网 IP 不在灰度
     * 列表，v1 按 IP 分流），baseMd5 比对锁正式基线——不匹配 → PUBLISH_CONFLICT，
     * 灰度内容绝不下发。
     */
    @Test
    void staleBaseMd5MeansConflictEvenForBetaAndBetaIsNeverSent() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v3");

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        "k=v2", DefaultInfrastructureConfigCenterService.md5Hex("k=v"),
                        "10.0.0.1")));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT,
                exception.getErrorCode());
        verifyNoWriteChannelTouched();
        // 失败行 reason_code 维持失败短码（灰度标记不抢失败语义）
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "PUBLISH_CONFLICT");
    }

    /** 数据面 CAS 未命中（比对与落库间竞态）在灰度下同码上抛 + 审计失败短码。 */
    @Test
    void dataPlaneCasMissPropagatesWithFailureShortCodeForBeta() {
        when(client.readConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"))).thenReturn("k=v");
        when(client.publishConfig(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"), eq("k=v2"),
                eq("properties"), eq(DefaultInfrastructureConfigCenterService.md5Hex("k=v")),
                eq("10.0.0.1")))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.publish(request("n-qa", "DEFAULT_GROUP", "app.properties",
                        "k=v2", DefaultInfrastructureConfigCenterService.md5Hex("k=v"),
                        "10.0.0.1")));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT, exception.getErrorCode());
        verify(audit).recordPublish("n-qa", "DEFAULT_GROUP", "app.properties", null,
                false, "PUBLISH_CONFLICT");
    }

    /** 归一纯函数直测（供 REST/MCP 之外的调用方对照形态口径）。 */
    @Test
    void normalizeBetaIpsTrimsDedupesAndReturnsNullForBlank() {
        assertNull(DefaultInfrastructureConfigCenterService.normalizeBetaIps(null));
        assertNull(DefaultInfrastructureConfigCenterService.normalizeBetaIps("  "));
        assertEquals("10.0.0.2,10.0.0.1",
                DefaultInfrastructureConfigCenterService.normalizeBetaIps(" 10.0.0.2 , 10.0.0.1 ,10.0.0.2"),
                "trim + 去重保序（首见位置）");
        // Unicode 数字形态拒发（2026-11-22 终审 P2：isDigit/parseInt 都认 '١'，判据钉死 ASCII）
        assertThrows(BizException.class,
                () -> DefaultInfrastructureConfigCenterService.normalizeBetaIps("\u0661\u0669\u0662.168.0.1"),
                "Unicode 数字段不是 ASCII IPv4，必须拒（与客户端/前端同口径）");
        assertTrue(DefaultInfrastructureConfigCenterService.REASON_CODE_PUBLISH_BETA
                        .equals("PUBLISH_BETA"),
                "审计标记字面量（前端灰度徽标按 reason_code 精确等于 PUBLISH_BETA 判定，两端契约）");
    }

    // ── 夹具（照 ConfigCenterRollbackTest）────────────────────────────────

    /** 写通道两种形态（正式 9 参 / 灰度 10 参）都未被碰——守卫拒的「绝不碰写」双形态断言。 */
    private void verifyNoWriteChannelTouched() {
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString());
        verify(client, never()).publishConfig(any(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    private DefaultInfrastructureConfigCenterService serviceFor(String environment) {
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances(environment));
        return new DefaultInfrastructureConfigCenterService(props, module, gateway, client, audit);
    }

    private void setUpProduction() {
        props.setNamespaces(Collections.singletonList(ns("n-prd", "prod")));
        service = serviceFor("prod");
    }

    private static InfrastructureConfigPublishRequest request(
            String namespaceId, String group, String dataId,
            String content, String baseMd5, String betaIps) {
        InfrastructureConfigPublishRequest request = new InfrastructureConfigPublishRequest();
        request.setNamespaceId(namespaceId);
        request.setGroup(group);
        request.setDataId(dataId);
        request.setContent(content);
        request.setBaseMd5(baseMd5);
        request.setBetaIps(betaIps);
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
