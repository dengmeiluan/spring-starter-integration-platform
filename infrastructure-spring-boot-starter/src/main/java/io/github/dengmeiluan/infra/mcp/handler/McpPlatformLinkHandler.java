package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 领域 Handler 4：{@code infra_platform_links} 只读与 {@code infra_ops_write} 中的平台链接写操作。
 */
public class McpPlatformLinkHandler {

    private final McpToolInvoker invoker;

    public McpPlatformLinkHandler(McpToolInvoker invoker) {
        this.invoker = invoker;
    }

    @SuppressWarnings("unchecked")
    public Object handleRead(McpPrincipal principal, String action, Map<String, Object> args) {
        if ("list".equals(action)) {
            String reqEnv = McpArgumentValidator.string(args, "environment");
            if (reqEnv != null) {
                McpScopeEnforcer.requireEnvironmentAllowed(principal, reqEnv);
            }
            Map<String, Object> legacyArgs = new LinkedHashMap<String, Object>(args);
            String kw = McpArgumentValidator.keyword(args);
            if (kw != null) {
                legacyArgs.put("keyword", kw);
            }
            legacyArgs.remove("q");
            legacyArgs.remove("query");
            Object raw = invoker.invokeDomainAction("infra_platform_links", "list", principal, legacyArgs);
            if (raw instanceof Map) {
                return filterPlatformLinksPage((Map<String, Object>) raw, principal);
            }
            if (raw instanceof PageResult) {
                return filterPlatformLinksPageResult((PageResult<?>) raw, principal);
            }
            return raw;
        }
        if ("get".equals(action)) {
            Object raw = invoker.invokeDomainAction("infra_platform_links", "get", principal, args);
            if (raw instanceof Map) {
                Object env = ((Map<?, ?>) raw).get("environment");
                if (!McpScopeEnforcer.isEnvironmentAllowed(principal, env == null ? null : String.valueOf(env))) {
                    throw McpScopeEnforcer.scopeForbidden("该平台链接所属环境不在当前 Key 作用域内");
                }
            } else if (raw instanceof InfrastructurePlatformLinkVO) {
                String env = ((InfrastructurePlatformLinkVO) raw).getEnvironment();
                if (!McpScopeEnforcer.isEnvironmentAllowed(principal, env)) {
                    throw McpScopeEnforcer.scopeForbidden("该平台链接所属环境不在当前 Key 作用域内");
                }
            }
            return raw;
        }
        throw McpException.actionUnsupported("infra_platform_links", action);
    }

    public Object handleWrite(McpPrincipal principal, String action, Map<String, Object> args) {
        boolean confirm = Boolean.TRUE.equals(args.get("confirm"));
        String env = McpArgumentValidator.string(args, "environment");
        McpScopeEnforcer.requireNonProdWrite(principal, env, null, confirm, "infra_ops_write." + action);
        String legacyAction;
        if ("platform-link-create".equals(action)) {
            legacyAction = "create";
        } else if ("platform-link-update".equals(action)) {
            legacyAction = "update";
        } else if ("platform-link-delete".equals(action)) {
            legacyAction = "delete";
        } else {
            throw McpException.actionUnsupported("infra_ops_write", action);
        }
        return invoker.invokeDomainAction("infra_platform_links", legacyAction, principal, args);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> filterPlatformLinksPage(Map<String, Object> raw, McpPrincipal principal) {
        Object recordsObj = raw.get("records") != null ? raw.get("records") : raw.get("items");
        if (!(recordsObj instanceof List)) {
            return raw;
        }
        List<Object> kept = new ArrayList<Object>();
        for (Object item : (List<?>) recordsObj) {
            if (!platformLinkEnvironmentAllowed(item, principal)) {
                continue;
            }
            kept.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>(raw);
        if (raw.containsKey("records")) {
            out.put("records", kept);
        } else {
            out.put("items", kept);
        }
        out.put("returned", Integer.valueOf(kept.size()));
        return out;
    }

    private static PageResult<Object> filterPlatformLinksPageResult(PageResult<?> raw, McpPrincipal principal) {
        List<?> source = raw.getRecords();
        List<Object> kept = new ArrayList<Object>();
        int originalSize = source == null ? 0 : source.size();
        if (source != null) {
            for (Object item : source) {
                if (platformLinkEnvironmentAllowed(item, principal)) {
                    kept.add(item);
                }
            }
        }
        boolean filtered = kept.size() != originalSize;
        long total = filtered ? kept.size() : raw.getTotal();
        PageResult<Object> out = new PageResult<Object>(total, kept);
        out.setTotalReliable(!filtered && raw.isTotalReliable());
        return out;
    }

    private static boolean platformLinkEnvironmentAllowed(Object item, McpPrincipal principal) {
        if (item instanceof InfrastructurePlatformLinkVO) {
            return McpScopeEnforcer.isEnvironmentAllowed(principal, ((InfrastructurePlatformLinkVO) item).getEnvironment());
        }
        if (item instanceof Map) {
            Object env = ((Map<?, ?>) item).get("environment");
            return McpScopeEnforcer.isEnvironmentAllowed(principal, env == null ? null : String.valueOf(env));
        }
        return true;
    }
}
