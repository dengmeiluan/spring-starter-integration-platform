package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 「这个资源在哪个实例」判据自证（MCP infra_resources.hosting，2026-11-27）。
 * 反例是生产实况：TOPIC/TABLE 从 Nacos 配置文本识别，locations 全是 mse-*（NACOS），
 * 直接读 locations[0] 会答成 qa2-config-nacos——本判据必须把它归为 CONFIG_ONLY。
 */
public class McpHostingViewTest {

    private static InfrastructureResourceLocationVO location(InfrastructureProviderType provider,
                                                             InfrastructureProductType product,
                                                             String instanceId, String instanceName) {
        return new InfrastructureResourceLocationVO("rk", "qa", provider, product, null, "cn-shanghai",
                instanceId, instanceName, "penghai_test", "qa", null, null, null, null, null);
    }

    @Test
    public void configTextOnlyResourceIsNotAnsweredAsHostingInstance() {
        List<InfrastructureResourceLocationVO> locations = new ArrayList<InfrastructureResourceLocationVO>();
        for (int i = 0; i < 10; i++) {
            locations.add(location(InfrastructureProviderType.NACOS,
                    InfrastructureProductType.MYSQL, "mse-5ac47200", "qa2-config-nacos"));
        }
        Map<String, Object> view = McpToolInvoker.hostingView("rk", "TABLE", "acs_latest_quotes", locations);
        assertEquals("CONFIG_ONLY", view.get("verdict"));
        assertTrue(((List<?>) view.get("direct")).isEmpty());
        assertEquals("同键位置必须去重", 1, ((List<?>) view.get("configDerived")).size());
        assertTrue(String.valueOf(view.get("hint")).contains("仅由配置文本"));
    }

    @Test
    public void directInstanceWinsAndVerdictIsDirect() {
        List<InfrastructureResourceLocationVO> locations = Arrays.asList(
                location(InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL,
                        "mse-5ac47200", "qa2-config-nacos"),
                location(InfrastructureProviderType.ALIYUN, InfrastructureProductType.RDS,
                        "rm-abc123", "quote-db"));
        Map<String, Object> view = McpToolInvoker.hostingView("rk", "TABLE", "t", locations);
        assertEquals("DIRECT", view.get("verdict"));
        assertEquals(1, ((List<?>) view.get("direct")).size());
        assertEquals(1, ((List<?>) view.get("configDerived")).size());
    }

    @Test
    public void connectionBackedResourceIsConnectedNotConfigOnly() {
        List<InfrastructureResourceLocationVO> locations = Arrays.asList(
                location(InfrastructureProviderType.NACOS, InfrastructureProductType.POSTGRESQL,
                        "mse-95a386b0", "uat2-config-nacos"));
        List<io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO> connections =
                Arrays.asList(new io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO(
                        "c-1", "pg_uat_conn", "NACOS"));
        Map<String, Object> view = McpToolInvoker.hostingView(
                "rk", "TABLE", "__gp_user_data_tables", locations, connections);
        assertEquals("CONNECTED", view.get("verdict"));
        assertEquals(1, ((List<?>) view.get("connections")).size());
        assertTrue(String.valueOf(view.get("hint")).contains("连接"));
    }

    @Test
    public void emptyLocationsIsUnknownNotDirect() {
        Map<String, Object> view = McpToolInvoker.hostingView("rk", "TABLE", "t", null);
        assertEquals("UNKNOWN", view.get("verdict"));
    }
}
