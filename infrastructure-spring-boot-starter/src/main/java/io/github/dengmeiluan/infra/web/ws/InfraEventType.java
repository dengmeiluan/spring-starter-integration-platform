package io.github.dengmeiluan.infra.web.ws;

/**
 * 基础设施域 WebSocket 事件类型常量。
 * 字符串值与宿主 quotehub websocket.UserEventType 中的 4 个常量完全一致，前端协议零改动。
 */
public final class InfraEventType {

    public static final String INFRA_CONNECTION_REQUEST = "INFRA_CONNECTION_REQUEST";
    public static final String INFRA_CONNECTION_RESPONSE = "INFRA_CONNECTION_RESPONSE";
    public static final String INFRA_CONNECTION_PROGRESS = "INFRA_CONNECTION_PROGRESS";
    public static final String INFRA_CONNECTION_UPDATED = "INFRA_CONNECTION_UPDATED";
    public static final String CATALOG_STATS_UPDATED = "CATALOG_STATS_UPDATED";
    public static final String RESOURCE_SCAN_PROGRESS = "RESOURCE_SCAN_PROGRESS";
    public static final String RESOURCE_SCAN_COMPLETED = "RESOURCE_SCAN_COMPLETED";

    private InfraEventType() {
    }
}
