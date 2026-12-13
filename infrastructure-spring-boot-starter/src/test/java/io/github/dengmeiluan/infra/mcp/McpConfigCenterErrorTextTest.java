package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 2026-11-21 波10 R182：infra_config_center 的 MCP 出口只透 code+固定文案。
 *
 * <p>斥候判例：Nacos SDK 原文（带 serverAddr/user 坐标）经三条出口透给 MCP 调用方——
 * publish-config 的 publishFailureToRpc 拼 ex.getMessage()、list-history / list-listeners
 * 的域异常不翻译原样上抛（最终落 handler 的 INTERNAL_ERROR 拼原文）。收口后任何一条
 * 出口的 message 都不得含数据面原文，只带稳定码（域码可分辨、可重试语义不丢）。</p>
 */
class McpConfigCenterErrorTextTest {

    /** Nacos SDK 报错原文形态（真实样本脱敏改写）：坐标齐活。 */
    private static final String NACOS_RAW =
            "ErrCode:403, ErrMsg:user not found, serverAddr:11.163.16.24:8848, userName:nacos";

    private final InfrastructureConfigCenterService service =
            mock(InfrastructureConfigCenterService.class);
    private final McpToolInvoker invoker = new McpToolInvoker(
            mock(InfrastructurePlatformLinkService.class),
            mock(InfrastructureConnectionService.class),
            mock(InfrastructureResourceLocatorService.class),
            service);

    private static McpPrincipal viewer() {
        return new McpPrincipal("viewer",
                new HashSet<String>(Arrays.asList("infra:config:view")), false);
    }

    private static McpPrincipal writer() {
        return new McpPrincipal("writer",
                new HashSet<String>(Arrays.asList("infra:config:view", "infra:config:write")),
                true);
    }

    private static Map<String, Object> coordinates() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("namespaceId", "n1");
        args.put("group", "DEFAULT_GROUP");
        args.put("dataId", "a.properties");
        return args;
    }

    private static void assertNoRawLeak(McpException ex, String where) {
        String message = String.valueOf(ex.getMessage());
        assertFalse(message.contains("serverAddr"), where + " 不得透出 serverAddr（实际=" + message + "）");
        assertFalse(message.contains("userName:nacos"), where + " 不得透出 userName 坐标（实际=" + message + "）");
        assertFalse(message.contains("ErrCode:403"), where + " 不得透出 Nacos 报文原文（实际=" + message + "）");
    }

    @Test
    void listHistoryFailureCarriesCodeButNeverRawCauseText() {
        when(service.listHistory("n1", "DEFAULT_GROUP", "a.properties", 1, 10))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT,
                        new RuntimeException(NACOS_RAW)));
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(viewer(), "infra_config_center", "list-history",
                        withPaging(coordinates())));
        assertEqualsCode(ex, "DATA_PLANE_TIMEOUT");
        assertNoRawLeak(ex, "list-history");
    }

    @Test
    void listListenersFailureCarriesCodeButNeverRawCauseText() {
        when(service.listConfigListeners("n1", "DEFAULT_GROUP", "a.properties"))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT,
                        new RuntimeException(NACOS_RAW)));
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(viewer(), "infra_config_center", "list-listeners", coordinates()));
        assertEqualsCode(ex, "DATA_PLANE_TIMEOUT");
        assertNoRawLeak(ex, "list-listeners");
    }

    @Test
    void publishFailureFallbackCarriesCodeButNeverRawCauseText() {
        when(service.publish(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.PUBLISH_REJECTED,
                        new RuntimeException(NACOS_RAW)));
        Map<String, Object> args = coordinates();
        args.put("namespaceId", "ns-qa");
        args.put("content", "a=1");
        args.put("baseMd5", "d41d8cd98f00b204e9800998ecf8427e");
        args.put("confirm", Boolean.TRUE);
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(writer(), "infra_config_center", "publish-config", args));
        assertEqualsCode(ex, "PUBLISH_REJECTED");
        assertNoRawLeak(ex, "publish-config");
    }

    /**
     * 2026-11-21 波10 P1-1：config-center 四个读动作（list-configs / get-config /
     * diff / search-content）此前不 catch 域异常——裸抛落 handler 的 INTERNAL_ERROR
     * 固定文案后，调用方连 CONFIG_NOT_FOUND / DATA_PLANE_TIMEOUT 都分辨不出。
     * 四分支收口到 configCenterFailureToRpc 后稳定码必须可达调用方。
     */
    @Test
    void listConfigsFailureCarriesCodeButNeverRawCauseText() {
        when(service.listConfigs("n1", null, null, 1, 50))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT,
                        new RuntimeException(NACOS_RAW)));
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("namespaceId", "n1");
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(viewer(), "infra_config_center", "list-configs", args));
        assertEqualsCode(ex, "DATA_PLANE_TIMEOUT");
        assertNoRawLeak(ex, "list-configs");
    }

    @Test
    void getConfigFailureCarriesCodeButNeverRawCauseText() {
        when(service.getConfig("n1", "DEFAULT_GROUP", "a.properties"))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND,
                        new RuntimeException(NACOS_RAW)));
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(viewer(), "infra_config_center", "get-config", coordinates()));
        assertEqualsCode(ex, "CONFIG_NOT_FOUND");
        assertNoRawLeak(ex, "get-config");
    }

    @Test
    void diffFailureCarriesCodeButNeverRawCauseText() {
        when(service.diffConfig("n1", "DEFAULT_GROUP", "a.properties", "n2", null, null,
                false, false))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT,
                        new RuntimeException(NACOS_RAW)));
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("leftNamespaceId", "n1");
        args.put("leftGroup", "DEFAULT_GROUP");
        args.put("leftDataId", "a.properties");
        args.put("rightNamespaceId", "n2");
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(viewer(), "infra_config_center", "diff", args));
        assertEqualsCode(ex, "DATA_PLANE_TIMEOUT");
        assertNoRawLeak(ex, "diff");
    }

    @Test
    void searchContentFailureCarriesCodeButNeverRawCauseText() {
        // search-content 带 namespaceId 时走 listConfigs 拉目录（ConfigContentSearcher
        // 只吞单份 getConfig 的失败，listConfigs 在 try 外裸抛）
        when(service.listConfigs("n1", null, null, 1, 200))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT,
                        new RuntimeException(NACOS_RAW)));
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("keyword", "jdbc");
        args.put("namespaceId", "n1");
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(viewer(), "infra_config_center", "search-content", args));
        assertEqualsCode(ex, "DATA_PLANE_TIMEOUT");
        assertNoRawLeak(ex, "search-content");
    }

    /**
     * 2026-11-21 波10 P2-1：R182 收口后域异常 message==code，deleteFailureToRpc
     * 照旧拼 {@code ex.getMessage()} 会呈「DELETE_CONFLICT：DELETE_CONFLICT——…」
     * code 重复两遍；对齐 publishFailureToRpc 形态（只拼 code+固定文案）。
     */
    @Test
    void deleteConflictMessageAlignsWithPublishFormCodeAppearsOnce() {
        when(service.deleteConfig(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.DELETE_CONFLICT));
        Map<String, Object> args = coordinates();
        args.put("namespaceId", "ns-qa");
        args.put("expectedMd5", "00000000000000000000000000000000");
        args.put("confirm", Boolean.TRUE);
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(writer(), "infra_config_center", "delete-config", args));
        assertEqualsCode(ex, "DELETE_CONFLICT");
        assertTrue(String.valueOf(ex.getMessage()).split("DELETE_CONFLICT", -1).length - 1 == 1,
                "code 只出现一次（对齐 publishFailureToRpc 形态），实际=" + ex.getMessage());
        assertNoRawLeak(ex, "delete-config");
    }

    private static void assertEqualsCode(McpException ex, String code) {
        assertTrue(String.valueOf(ex.getMessage()).contains(code),
                "报错必须带稳定码 " + code + "（域码可分辨、可重试语义不丢），实际=" + ex.getMessage());
    }

    private static Map<String, Object> withPaging(Map<String, Object> args) {
        args.put("pageNum", Integer.valueOf(1));
        args.put("pageSize", Integer.valueOf(10));
        return args;
    }
}
