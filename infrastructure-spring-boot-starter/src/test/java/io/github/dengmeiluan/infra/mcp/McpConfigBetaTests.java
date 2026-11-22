package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * publish-config 的灰度（betaIps）行为锁（2026-11-22 betaIps 全链，风格照
 * McpConfigDeleteTests——独立成类不动 McpToolingTests，避免与并行改动撞文件）：
 * <ul>
 *   <li>透传：betaIps 原样进 {@code InfrastructureConfigPublishRequest}（形态校验/守卫链/
 *       审计 BETA 标记全在 service 层——MCP 面与 REST 同一条链，不重复裁决）；</li>
 *   <li>缺省：不带 betaIps → request.betaIps=null（正式发布，既有语义零变化）；</li>
 *   <li>白名单：betaIps 进 KNOWN_ARGUMENTS（不触发「未知参数」拦截）；拼错形态
 *       （betaIp 单数）→ -32602 且不触 service——参数名打错被静默忽略才是事故；</li>
 *   <li>Registry schema：inputSchema.properties 声明 betaIps（zcode 严格校验
 *       structuredContent/inputSchema 一致性的判例——漏声明会被官方 SDK 拒）。</li>
 * </ul>
 */
public class McpConfigBetaTests {

    private InfrastructureConfigCenterService service;
    private McpToolInvoker invoker;

    @Before
    public void setUp() {
        service = mock(InfrastructureConfigCenterService.class);
        invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);
    }

    /** 合法写者：allow-write + 双权（与 publish-config/REST /publish 同构）。 */
    private static McpPrincipal writer() {
        return new McpPrincipal("beta-key",
                new HashSet<String>(Arrays.asList(
                        "infra:config:view", "infra:config:write")), true);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    /** publish-config 的灰度形态入参（坐标三件 + 全文 + 乐观锁码 + 灰度 IP 串 + 确认）。 */
    private static Map<String, Object> betaPublishArgs() {
        return args("namespaceId", "ns-qa", "group", "DEFAULT_GROUP", "dataId", "app.yaml",
                "content", "k: v\n", "baseMd5", "0123abcd",
                "betaIps", "10.0.0.1,10.0.0.2", "confirm", Boolean.TRUE);
    }

    @Test
    public void betaIpsIsPassedThroughToTheServiceRequestUntouched() {
        when(service.publish(any())).thenReturn(new InfrastructureConfigPublishResult(
                "ns-qa", "DEFAULT_GROUP", "app.yaml", "9a8b7c", 1732200000000L));

        Object result = invoker.invoke(writer(), "infra_config_center", "publish-config",
                betaPublishArgs());

        // 回执形状不变（坐标三件 + 新 md5 + 时刻；灰度不加回执位——审计 reason_code 承担标记）
        assertTrue(result instanceof Map);
        assertFalse("content 绝不回显", ((Map<?, ?>) result).containsKey("content"));

        ArgumentCaptor<InfrastructureConfigPublishRequest> captor =
                ArgumentCaptor.forClass(InfrastructureConfigPublishRequest.class);
        verify(service).publish(captor.capture());
        assertEquals("betaIps 必须原样透传（MCP 层不校验不清洗——service 层与 REST 同一条链裁决）",
                "10.0.0.1,10.0.0.2", captor.getValue().getBetaIps());
        assertEquals("k: v\n", captor.getValue().getContent());
    }

    @Test
    public void absentBetaIpsMeansNullOnTheRequest() {
        when(service.publish(any())).thenReturn(new InfrastructureConfigPublishResult(
                "ns-qa", "DEFAULT_GROUP", "app.yaml", "9a8b7c", 1732200000000L));
        Map<String, Object> formal = betaPublishArgs();
        formal.remove("betaIps");

        invoker.invoke(writer(), "infra_config_center", "publish-config", formal);

        ArgumentCaptor<InfrastructureConfigPublishRequest> captor =
                ArgumentCaptor.forClass(InfrastructureConfigPublishRequest.class);
        verify(service).publish(captor.capture());
        assertNull("缺省 betaIps=null=正式发布（既有语义零变化）",
                captor.getValue().getBetaIps());
    }

    @Test
    public void misspelledBetaParameterIsRejectedAsUnknownArgument() {
        // 白名单双向锁：betaIps 合法放行（上面的透传测试即证）；拼错（betaIp 单数）在
        // 分派前被 KNOWN_ARGUMENTS 拦下 -32602——打错的参数名若被静默忽略，灰度会
        // 悄悄退化成正式全量发布（本链最怕的事故形态）。
        Map<String, Object> typo = betaPublishArgs();
        typo.remove("betaIps");
        typo.put("betaIp", "10.0.0.1");
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(writer(), "infra_config_center", "publish-config", typo));
        assertEquals(-32602, ex.getCode());
        assertTrue("报错要点名非法参数，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("betaIp"));
        verify(service, never()).publish(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void registrySchemaDeclaresBetaIpsOnConfigCenterTool() {
        Map<String, Object> inputSchema = new McpToolRegistry()
                .find("infra_config_center").getInputSchema();
        Map<String, Object> properties = (Map<String, Object>) inputSchema.get("properties");
        assertTrue("inputSchema.properties 必须声明 betaIps（官方 SDK 对未声明入参的调用会拒）",
                properties.containsKey("betaIps"));
        Map<String, Object> betaProp = (Map<String, Object>) properties.get("betaIps");
        assertEquals("与 REST body 字段同名同义的字符串形态", "string", betaProp.get("type"));
        assertTrue("描述要点明归属动作，实际=" + betaProp.get("description"),
                String.valueOf(betaProp.get("description")).contains("publish-config"));
    }
}
