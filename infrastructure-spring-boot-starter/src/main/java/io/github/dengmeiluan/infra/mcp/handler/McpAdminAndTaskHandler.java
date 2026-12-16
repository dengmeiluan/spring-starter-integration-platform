package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 领域 Handler 5：{@code infra_tasks}（异步任务查询/列表/取消）、{@code infra_admin_read}（只读管理面）
 * 与 {@code infra_admin_write}（密钥轮换/撤销写面）。
 */
public class McpAdminAndTaskHandler {

    private final McpToolInvoker invoker;

    public McpAdminAndTaskHandler(McpToolInvoker invoker) {
        this.invoker = invoker;
    }

    public Object handleTask(McpPrincipal principal, String action, Map<String, Object> args) {
        McpToolInvoker.TaskCoordinator coordinator = invoker.getTaskCoordinator();
        if (coordinator == null) {
            Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
            unavailable.put("available", Boolean.FALSE);
            unavailable.put("reason", "异步任务协调器未装配");
            return unavailable;
        }
        if ("get".equals(action)) {
            String taskId = McpArgumentValidator.string(args, "taskId");
            if (taskId == null) {
                throw McpException.invalidParams("参数 taskId 必填");
            }
            boolean consume = Boolean.TRUE.equals(args.get("consume"));
            return coordinator.getTask(principal, taskId, consume);
        }
        if ("list".equals(action)) {
            int limit = McpArgumentValidator.pageSize(args);
            if (args.get("limit") instanceof Number) {
                limit = Math.max(1, Math.min(100, ((Number) args.get("limit")).intValue()));
            }
            return coordinator.listTasks(principal, limit);
        }
        if ("cancel".equals(action)) {
            String taskId = McpArgumentValidator.string(args, "taskId");
            if (taskId == null) {
                throw McpException.invalidParams("参数 taskId 必填");
            }
            String reason = McpArgumentValidator.string(args, "reason");
            return coordinator.cancelTask(principal, taskId, reason);
        }
        throw McpException.actionUnsupported("infra_tasks", action);
    }

    public Object handleAdminRead(McpPrincipal principal, String action, Map<String, Object> args) {
        if (McpKeyRole.of(principal.getPermissions()) != McpKeyRole.ADMIN) {
            throw McpException.forbidden("infra_admin_read 仅限 ADMIN 角色 Key 调用");
        }
        if ("calls".equals(action) || "call-stats".equals(action)
                || "keys-list".equals(action) || "keys-get".equals(action)) {
            return invoker.invokeDomainAction("infra_mcp_admin", action, principal, args);
        }
        throw McpException.actionUnsupported("infra_admin_read", action);
    }

    public Object handleAdminWrite(McpPrincipal principal, String action, Map<String, Object> args) {
        if (McpKeyRole.of(principal.getPermissions()) != McpKeyRole.ADMIN) {
            throw McpException.forbidden("infra_admin_write 仅限 ADMIN 角色 Key 调用");
        }
        if (!principal.isAllowWrite()) {
            throw McpException.forbidden("WRITE_FORBIDDEN: 当前 ADMIN Key 未开启 allowWrite=true，禁止执行 " + action);
        }
        if (!Boolean.TRUE.equals(args.get("confirm"))) {
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("errorCode", "CONFIRM_REQUIRED");
            throw new McpException(-32602, "CONFIRM_REQUIRED: " + action + " 必须显式传入 confirm=true", data);
        }
        if ("keys-rotate".equals(action) || "keys-revoke".equals(action)) {
            return invoker.invokeDomainAction("infra_mcp_admin", action, principal, args);
        }
        throw McpException.actionUnsupported("infra_admin_write", action);
    }
}
