package io.github.dengmeiluan.infra.mcp;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * MCP v2 协议版本矩阵与 AI-First 操作指令。
 */
public final class McpProtocol {

    /** 协议基线版本（对齐 MCP Streamable HTTP + outputSchema/structuredContent 2025-06-18 规范）。 */
    public static final String BASELINE = "2025-06-18";

    /** 支持协商的版本清单（兼容 2024-11-05 / 2025-03-26 / 2025-06-18）。 */
    public static final List<String> SUPPORTED_VERSIONS = Collections.unmodifiableList(
            Arrays.asList("2024-11-05", "2025-03-26", "2025-06-18"));

    /** 协商未命中时的回落版本。 */
    public static final String FALLBACK_VERSION = BASELINE;

    /** 服务卡缓存 TTL（毫秒）。 */
    public static final long TTL_MS = 60_000L;

    /** 服务卡传输模式标识。 */
    public static final String TRANSPORT = "streamable-http";

    /** 服务卡缓存隔离粒度。 */
    public static final String CACHE_SCOPE = "private";

    /** 服务端在飞请求硬超时上限（毫秒，3 分钟）。 */
    public static final long HARD_CEILING_MS = 180_000L;

    /** AI-First 极简操作指令：直指高频 1 轮工具入口，杜绝多轮绕路与生产误写。 */
    public static final String INSTRUCTIONS =
            "Infrastructure Control Plane MCP (read/write split, PG-backed):\n"
                    + "1. Recommended first hop for any incident: infra_diagnose(action=triage|service|resource|connection|env-diff|blast-radius, query/target=...). Natural names such as table, topic, index, host:port and service names are resolved within the principal's authorized environments.\n"
                    + "2. Keep inventory small: infra_connections.census(detail=summary, limit=15) is the default low-token summary. Use detail=full or onlyStale=true to drill down.\n"
                    + "3. Use compact=true or fields=[...] on infra_connections.list and infra_resources.search when only locator fields are needed.\n"
                    + "4. Find anything fast: infra_search(action=search, keyword=...).\n"
                    + "5. App full stack (configs + DB/Redis/MQ + resources) in 1 call: infra_topology(action=app-dependencies, appName=...).\n"
                    + "6. Long tasks: if a response has async=true, poll or cancel via infra_tasks(action=get|list|cancel, taskId=...).\n"
                    + "7. Security: production writes & deletes are strictly forbidden in code; plaintext secrets are never returned.";

    private McpProtocol() {
    }

    public static String negotiate(String requested) {
        if (requested == null || requested.trim().isEmpty()) {
            return FALLBACK_VERSION;
        }
        String value = requested.trim();
        return SUPPORTED_VERSIONS.contains(value) ? value : FALLBACK_VERSION;
    }

    public static boolean isSupported(String version) {
        return version != null && SUPPORTED_VERSIONS.contains(version.trim());
    }
}
