import type { McpOverview } from '../../api/mcp';

export interface McpIpAllowlistPostureMeta {
  tone: 'success' | 'warning' | 'error';
  tag: string;
  summary: string;
}

export const MCP_IP_ALLOWLIST_POSTURE_NOTE =
  '未授权外部来源 403 (MCP_IP_DENIED) · 不回显具体 IP/CIDR';

/**
 * MCP 接入总览的 IP 访问边界态势文案（纯函数，零裸 IP/CIDR 泄露）。
 *
 * <p>2.0.446 分层白名单策略：办公网段调用 /mcp 的体验与控制台页面一致（无连接明文、生产配置脱敏禁写），
 * 含生产连接的 DBX 导出与内部同步仍仅限双生产机，未授权外部来源一律返回 403 (MCP_IP_DENIED)。
 */
export function ipAllowlistPostureMeta(
  posture: McpOverview['ipAllowlist'],
): McpIpAllowlistPostureMeta | null {
  if (!posture) {
    return null;
  }
  if (posture.mode === 'FAIL_CLOSED_EMPTY' || posture.failClosed) {
    return {
      tone: 'error',
      tag: 'FAIL-CLOSED · 全部拦截',
      summary: `IP 访问边界已开启但允许规则数为 ${posture.allowedCount}（fail-closed 模式），当前拒绝全部请求；请先在服务端配置允许规则。`,
    };
  }
  if (posture.mode === 'ENFORCED' || posture.enabled) {
    return {
      tone: 'success',
      tag: 'ENFORCED · 已启用',
      summary: `共 ${posture.allowedCount} 条规则 · 办公网段体验与页面一致，生产导出与内部同步仍仅限双生产机`,
    };
  }
  return {
    tone: 'warning',
    tag: 'DISABLED · 未限制 IP',
    summary: `IP 访问边界当前未启用（允许规则数 ${posture.allowedCount}），建议仅在受控内网环境使用`,
  };
}
