package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;

/**
 * MCP 访问控制：API-key 认证（Bearer）+ 审计。默认 fail-closed——无 key 集合即一律 401。
 * key 比对用定长比较，避免时序侧信道。
 */
public class McpAccessService {

    private static final Logger log = LoggerFactory.getLogger(McpAccessService.class);

    private final McpProperties properties;
    private final InfrastructureAuditLogger auditLogger;

    public McpAccessService(McpProperties properties, InfrastructureAuditLogger auditLogger) {
        this.properties = properties;
        this.auditLogger = auditLogger;
    }

    public McpPrincipal authenticate(String authorizationHeader) {
        if (authorizationHeader == null
                || !authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw McpException.unauthorized();
        }
        String token = authorizationHeader.substring(7).trim();
        if (token.isEmpty()) {
            throw McpException.unauthorized();
        }
        for (McpProperties.Key key : properties.getKeys()) {
            if (key.getToken() != null && !key.getToken().isEmpty()
                    && constantTimeEquals(token, key.getToken())) {
                return new McpPrincipal(key.getName(), new HashSet<String>(key.getPermissions()),
                        key.isAllowWrite());
            }
        }
        throw McpException.unauthorized();
    }

    /** 审计 MCP 调用（成功失败都记）。审计失败吞掉——不得改变业务结果。 */
    public void audit(McpPrincipal principal, String tool, String action, boolean success, String detail) {
        try {
            auditLogger.audit(InfraAuditEvent.builder()
                    .module("infrastructure-mcp")
                    .action(tool + "." + action)
                    .username(principal == null ? "anonymous" : principal.getName())
                    .method("MCP")
                    .url("/mcp#" + tool + "." + action)
                    .success(success)
                    .resource(detail == null ? "" : detail)
                    .build());
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 审计写入失败（不改变业务结果）：{}", ex.getMessage());
        }
    }

    static boolean constantTimeEquals(String left, String right) {
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8),
                right.getBytes(StandardCharsets.UTF_8));
    }
}
