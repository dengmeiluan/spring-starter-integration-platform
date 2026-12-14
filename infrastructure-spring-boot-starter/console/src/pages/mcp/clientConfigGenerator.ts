import {
  CLIENTS,
  buildCurlProbeCommand,
  buildJsonConfigObject,
  generateClientConfig,
  resolveEndpointUrl,
  type ClientSnippetFormat,
  type GenerateClientConfigOptions,
  type GeneratedClientConfig,
  type McpAuthMode,
  type McpClientMeta,
  type McpTransportMode,
} from '../../../../mcp/clientTemplates.mjs';

export {
  CLIENTS,
  buildCurlProbeCommand,
  buildJsonConfigObject,
  generateClientConfig,
  resolveEndpointUrl,
  type ClientSnippetFormat,
  type GenerateClientConfigOptions,
  type GeneratedClientConfig,
  type McpAuthMode,
  type McpClientMeta,
  type McpTransportMode,
};

/**
 * 组合 origin + contextPath + configuredEndpoint，并防止上下文段双拼
 * （例如 contextPath=`/quotehub/infra` 且 configuredEndpoint=`/infra/mcp` 或 `/quotehub/infra/mcp`）。
 */
export function resolveMcpEndpointUrl(
  origin: string,
  contextPath: string,
  configuredEndpoint?: string,
): string {
  const cleanOrigin = (origin || '').replace(/\/+$/, '');
  const cleanCtx = (contextPath || '').replace(/\/+$/, '');
  const rawEndpoint = (configuredEndpoint || '/mcp').trim();
  const normalizedEndpoint = rawEndpoint.startsWith('/') ? rawEndpoint : `/${rawEndpoint}`;

  if (!cleanCtx) {
    return `${cleanOrigin}${normalizedEndpoint}`;
  }
  if (normalizedEndpoint === cleanCtx || normalizedEndpoint.startsWith(`${cleanCtx}/`)) {
    return `${cleanOrigin}${normalizedEndpoint}`;
  }
  const ctxSegments = cleanCtx.split('/').filter(Boolean);
  const lastCtxSeg = ctxSegments[ctxSegments.length - 1];
  if (lastCtxSeg && (normalizedEndpoint === `/${lastCtxSeg}` || normalizedEndpoint.startsWith(`/${lastCtxSeg}/`))) {
    const rest = normalizedEndpoint.slice(lastCtxSeg.length + 1);
    return `${cleanOrigin}${cleanCtx}${rest}`;
  }
  return `${cleanOrigin}${cleanCtx}${normalizedEndpoint}`;
}

export interface ClientDownloadSpec {
  filename: string;
  extension: string;
  mimeType: string;
}

const MIME_BY_FORMAT: Record<ClientSnippetFormat, string> = {
  json: 'application/json;charset=utf-8',
  toml: 'application/toml;charset=utf-8',
  yaml: 'application/yaml;charset=utf-8',
  sh: 'text/x-shellscript;charset=utf-8',
};

/** 按真实产物格式匹配下载文件名、后缀与 MIME 类型（不再统一写死 .json）。 */
export function downloadSpecForClientConfig(generated: Pick<GeneratedClientConfig, 'clientId' | 'format' | 'extension'>): ClientDownloadSpec {
  const extension = generated.extension || (generated.format === 'json' ? '.json' : `.${generated.format}`);
  return {
    filename: `${generated.clientId}-mcp${extension}`,
    extension,
    mimeType: MIME_BY_FORMAT[generated.format] ?? 'text/plain;charset=utf-8',
  };
}

const WRITE_TOOL_NAMES = new Set<string>([
  'infra_config_write',
  'infra_ops_write',
  'infra_admin_write',
]);

const TOOL_PERMISSION_RECOMMENDATIONS: Record<string, readonly string[]> = {
  infra_session: ['infra:mcp:overview'],
  infra_search: ['infra:connection:view', 'infra:resource-locator:view', 'infra:config:view'],
  infra_connections: ['infra:connection:view'],
  infra_resources: ['infra:resource-locator:view'],
  infra_configs: ['infra:config:view'],
  infra_config_center: ['infra:config:view'],
  infra_topology: ['infra:connection:view', 'infra:config:view', 'infra:resource-locator:view'],
  infra_platform_links: ['infra:resource-locator:view'],
  infra_tasks: [],
  infra_config_write: ['infra:config:view', 'infra:config:write'],
  infra_ops_write: [
    'infra:connection:view',
    'infra:connection:refresh',
    'infra:resource-locator:view',
    'infra:resource-locator:config',
  ],
  infra_admin_read: ['infra:mcp:overview', 'infra:mcp:key:manage-all'],
  infra_admin_write: [
    'infra:mcp:overview',
    'infra:mcp:key:manage-all',
    'infra:mcp:key:issue',
    'infra:mcp:key:revoke',
  ],
};

export interface ToolPermissionRecommendation {
  permissions: string[];
  requiresWriteGate: boolean;
  writeTools: string[];
}

/**
 * 按选中的 v2 工具组自动推荐最小必需权限串，并判断是否需要开启 allowWrite 写总闸。
 */
export function recommendPermissionsForTools(selectedTools: readonly string[]): ToolPermissionRecommendation {
  const perms = new Set<string>();
  const writeTools: string[] = [];
  for (const entry of selectedTools) {
    const toolName = String(entry || '').split(':')[0].trim();
    if (!toolName) {
      continue;
    }
    if (WRITE_TOOL_NAMES.has(toolName)) {
      writeTools.push(toolName);
    }
    const mapped = TOOL_PERMISSION_RECOMMENDATIONS[toolName];
    if (mapped) {
      for (const perm of mapped) {
        perms.add(perm);
      }
    }
  }
  return {
    permissions: Array.from(perms),
    requiresWriteGate: writeTools.length > 0,
    writeTools,
  };
}
