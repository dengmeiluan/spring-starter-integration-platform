/**
 * Single Source of Truth: 33 MCP client definitions & config snippet generator.
 *
 * Zero Node-only imports (browser + Node + Vite compatible) so both `infra-mcp-cli.mjs`
 * and Console `McpAccessPage` generate byte-identical, verified, comment-free configs.
 */

export const CLIENTS = [
  { id: 'generic-http', name: '通用 HTTP', kind: 'remote', defaultPath: '任意支持 Streamable HTTP 的客户端', snippet: 'json', cli: null, filename: 'mcp-http.json', format: 'json', group: 'remote' },
  { id: 'cursor', name: 'Cursor', kind: 'ide', defaultPath: '~/.cursor/mcp.json', snippet: 'json', cli: 'cursor', filename: 'cursor-mcp.json', format: 'json', group: 'ide' },
  { id: 'claude-code', name: 'Claude Code', kind: 'cli', defaultPath: '.mcp.json', snippet: 'command', cli: 'claude', filename: 'claude-code-mcp.sh', format: 'sh', group: 'cli' },
  { id: 'claude-desktop', name: 'Claude Desktop', kind: 'desktop', defaultPath: 'claude_desktop_config.json', snippet: 'json', cli: null, filename: 'claude_desktop_config.json', format: 'json', group: 'desktop' },
  { id: 'vscode', name: 'VS Code', kind: 'ide', defaultPath: '.vscode/mcp.json', snippet: 'vscode', cli: 'code', filename: 'vscode-mcp.json', format: 'json', group: 'ide' },
  { id: 'windsurf', name: 'Windsurf', kind: 'ide', defaultPath: '~/.codeium/windsurf/mcp_config.json', snippet: 'json', cli: 'windsurf', filename: 'windsurf-mcp.json', format: 'json', group: 'ide' },
  { id: 'codex', name: 'Codex', kind: 'cli', defaultPath: '~/.codex/config.toml', snippet: 'toml', cli: 'codex', filename: 'codex-config.toml', format: 'toml', group: 'cli' },
  { id: 'deepseek-runtime', name: 'DeepSeekRuntime', kind: 'cli', defaultPath: 'cordis.yml', snippet: 'yaml', cli: null, filename: 'cordis.yaml', format: 'yaml', group: 'cli' },
  { id: 'opencode', name: 'OpenCode', kind: 'cli', defaultPath: '~/.config/opencode/opencode.json', snippet: 'json', cli: 'opencode', filename: 'opencode.json', format: 'json', group: 'cli' },
  { id: 'trae', name: 'TRAE', kind: 'ide', defaultPath: '.trae/mcp.json', snippet: 'json', cli: null, filename: 'trae-mcp.json', format: 'json', group: 'ide' },
  { id: 'codebuddy', name: 'CodeBuddy Code CLI', kind: 'cli', defaultPath: '~/.codebuddy/.mcp.json', snippet: 'json', cli: 'codebuddy', filename: 'codebuddy-mcp.json', format: 'json', group: 'cli' },
  { id: 'qoder', name: 'Qoder', kind: 'cli', defaultPath: '~/.qoder/settings.json', snippet: 'json', cli: 'qoder', filename: 'qoder-settings.json', format: 'json', group: 'cli' },
  { id: 'cherry-studio', name: 'Cherry Studio', kind: 'desktop', defaultPath: '面板内粘贴', snippet: 'json', cli: null, filename: 'cherry-studio-mcp.json', format: 'json', group: 'desktop' },
  { id: 'antigravity', name: 'Antigravity', kind: 'ide', defaultPath: '~/.gemini/config/mcp_config.json', snippet: 'json', cli: null, filename: 'antigravity-mcp.json', format: 'json', group: 'ide' },
  { id: 'gemini-cli', name: 'Gemini CLI', kind: 'cli', defaultPath: '~/.gemini/settings.json', snippet: 'json', cli: 'gemini', filename: 'gemini-settings.json', format: 'json', group: 'cli' },
  { id: 'cline', name: 'Cline', kind: 'ide', defaultPath: '~/.cline/data/settings/cline_mcp_settings.json', snippet: 'json', cli: null, filename: 'cline-mcp.json', format: 'json', group: 'ide' },
  { id: 'roo-code', name: 'Roo Code', kind: 'ide', defaultPath: '.roo/mcp.json', snippet: 'json', cli: null, filename: 'roo-mcp.json', format: 'json', group: 'ide' },
  { id: 'zed', name: 'Zed', kind: 'ide', defaultPath: '~/.config/zed/settings.json', snippet: 'json', cli: 'zed', filename: 'zed-settings.json', format: 'json', group: 'ide' },
  { id: 'goose', name: 'Goose', kind: 'cli', defaultPath: '~/.config/goose/config.yaml', snippet: 'yaml', cli: 'goose', filename: 'goose-config.yaml', format: 'yaml', group: 'cli' },
  { id: 'copilot-agent', name: 'Copilot Coding Agent', kind: 'remote', defaultPath: '.github/mcp.json', snippet: 'json', cli: null, filename: 'copilot-agent-mcp.json', format: 'json', group: 'remote' },
  { id: 'jetbrains', name: 'JetBrains AI Assistant', kind: 'ide', defaultPath: 'Settings | AI | MCP（无独立配置文件）', snippet: 'json', cli: null, filename: 'jetbrains-mcp.json', format: 'json', group: 'ide' },
  { id: 'continue', name: 'Continue', kind: 'ide', defaultPath: '~/.continue/config.yaml', snippet: 'yaml', cli: null, filename: 'continue-config.yaml', format: 'yaml', group: 'ide' },
  { id: 'kilo-code', name: 'Kilo Code', kind: 'cli', defaultPath: '~/.config/kilo/kilo.json', snippet: 'json', cli: 'kilo', filename: 'kilo.json', format: 'json', group: 'cli' },
  { id: 'q-cli', name: 'Amazon Q Developer CLI', kind: 'cli', defaultPath: '~/.aws/amazonq/mcp.json', snippet: 'json', cli: 'q', filename: 'amazonq-mcp.json', format: 'json', group: 'cli' },
  { id: 'crush', name: 'Crush', kind: 'cli', defaultPath: '~/.config/crush/crushrc', snippet: 'command', cli: 'crush', filename: 'crush-mcp.sh', format: 'sh', group: 'cli' },
  { id: 'warp', name: 'Warp', kind: 'cli', defaultPath: '~/.warp/.mcp.json', snippet: 'json', cli: 'warp', filename: 'warp-mcp.json', format: 'json', group: 'cli' },
  { id: 'copilot-cli', name: 'GitHub Copilot CLI', kind: 'cli', defaultPath: '~/.copilot/mcp-config.json', snippet: 'command', cli: 'copilot', filename: 'copilot-cli-mcp.sh', format: 'sh', group: 'cli' },
  { id: 'amp', name: 'Amp', kind: 'cli', defaultPath: '~/.config/amp/settings.json', snippet: 'json', cli: 'amp', filename: 'amp-settings.json', format: 'json', group: 'cli' },
  { id: 'droid', name: 'Droid', kind: 'cli', defaultPath: '~/.factory/mcp.json', snippet: 'json', cli: 'droid', filename: 'droid-mcp.json', format: 'json', group: 'cli' },
  { id: 'augment', name: 'Augment Code / Auggie', kind: 'cli', defaultPath: '~/.augment/settings.json', snippet: 'json', cli: 'auggie', filename: 'augment-settings.json', format: 'json', group: 'cli' },
  { id: 'zcode', name: 'ZCode', kind: 'cli', defaultPath: '~/.zcode/cli/config.json', snippet: 'command', cli: 'zcode', filename: 'zcode-config.json', format: 'json', group: 'cli' },
  { id: 'stdio-bridge', name: 'stdio 桥', kind: 'bridge', defaultPath: 'infra-mcp-stdio.mjs', snippet: 'command', cli: 'node', filename: 'infra-mcp-stdio.sh', format: 'sh', group: 'bridge' },
  { id: 'local-node', name: '本地 Node CLI', kind: 'cli', defaultPath: 'infra-mcp-cli.mjs', snippet: 'command', cli: 'node', filename: 'infra-mcp-probe.sh', format: 'sh', group: 'cli' },
];

const EXTENSION_BY_FORMAT = {
  json: '.json',
  toml: '.toml',
  yaml: '.yaml',
  sh: '.sh',
};

function authHeaderObj(token, authMode) {
  if (authMode === 'x-mcp-token') {
    return { 'X-Mcp-Token': token };
  }
  return { Authorization: `Bearer ${token}` };
}

function authHeaderLine(token, authMode) {
  if (authMode === 'x-mcp-token') {
    return `X-Mcp-Token: ${token}`;
  }
  return `Authorization: Bearer ${token}`;
}

function authHeaderYamlLines(token, authMode) {
  if (authMode === 'x-mcp-token') {
    return `        X-Mcp-Token: "${token}"`;
  }
  return `        Authorization: "Bearer ${token}"`;
}

function stdioEnvObj(target, token, authMode) {
  const env = {
    INFRA_MCP_URL: target,
    INFRA_MCP_TOKEN: token,
  };
  if (authMode === 'x-mcp-token') {
    env.INFRA_MCP_AUTH_MODE = 'x-mcp-token';
  }
  return env;
}

export function resolveEndpointUrl(url, surface = 'full') {
  const clean = String(url || 'http://127.0.0.1:5602/mcp').trim();
  if (surface !== 'compact') return clean;
  return `${clean}${clean.includes('?') ? '&' : '?'}surface=compact`;
}

export function buildJsonConfigObject({
  clientId,
  endpointUrl,
  token,
  authMode = 'bearer',
  nodePath = 'node',
  bridgePath = 'infra-mcp-stdio.mjs',
  surface = 'full',
}) {
  const value = token || '<YOUR_MCP_TOKEN>';
  const target = resolveEndpointUrl(endpointUrl, surface);
  const headers = authHeaderObj(value, authMode);

  if (clientId === 'vscode' || clientId === 'copilot-agent') {
    return { servers: { infrastructure: { type: 'http', url: target, headers } } };
  }
  if (clientId === 'zed') {
    return {
      context_servers: {
        infrastructure: {
          command: {
            path: 'npx',
            args: ['mcp-remote', target, '--header', authHeaderLine(value, authMode)],
          },
        },
      },
    };
  }
  if (clientId === 'kilo-code' || clientId === 'opencode') {
    return { mcp: { infrastructure: { type: 'remote', url: target, headers } } };
  }
  if (clientId === 'q-cli') {
    return {
      mcpServers: {
        infrastructure: {
          command: nodePath || 'node',
          args: [bridgePath],
          env: stdioEnvObj(target, value, authMode),
        },
      },
    };
  }
  if (clientId === 'claude-desktop') {
    return {
      mcpServers: {
        infrastructure: {
          command: nodePath || 'node',
          args: [bridgePath],
          env: stdioEnvObj(target, value, authMode),
        },
      },
    };
  }
  if (clientId === 'zcode') {
    return {
      mcp: {
        servers: {
          infrastructure: {
            command: nodePath || 'node',
            args: [bridgePath],
            env: stdioEnvObj(target, value, authMode),
          },
        },
      },
    };
  }
  if (clientId === 'warp') {
    return { mcpServers: { infrastructure: { url: target, headers } } };
  }
  if (clientId === 'amp') {
    return { 'amp.mcpServers': { infrastructure: { url: target, headers } } };
  }
  return { mcpServers: { infrastructure: { type: 'http', url: target, headers } } };
}

/**
 * Generate a verified, ready-to-paste/download config for any of the 33 registered clients.
 */
export function generateClientConfig({
  clientId,
  endpointUrl,
  token,
  authMode = 'bearer',
  transport = 'auto',
  nodePath = 'node',
  bridgePath = 'infra-mcp-stdio.mjs',
  cliPath = 'infra-mcp-cli.mjs',
  surface = 'full',
}) {
  const client = CLIENTS.find((c) => c.id === clientId);
  if (!client) {
    throw new Error(`未知客户端 ${clientId}`);
  }
  const value = token || '<YOUR_MCP_TOKEN>';
  const target = resolveEndpointUrl(endpointUrl, surface);
  const escapedBridge = String(bridgePath).replace(/\\/g, '\\\\');
  const escapedNode = String(nodePath || 'node').replace(/\\/g, '\\\\');

  if (transport === 'stdio' && client.format === 'json') {
    const stdioObj = {
      mcpServers: {
        infrastructure: {
          command: nodePath || 'node',
          args: [bridgePath],
          env: stdioEnvObj(target, value, authMode),
        },
      },
    };
    const content = JSON.stringify(stdioObj, null, 2);
    return {
      clientId: client.id,
      format: 'json',
      extension: '.json',
      filename: client.filename,
      content,
      writableJsonFragment: content,
      installHint: `粘贴到 ${client.defaultPath}（stdio 桥模式）`,
    };
  }

  if (client.id === 'codex') {
    const authLine = authMode === 'x-mcp-token' ? '\nINFRA_MCP_AUTH_MODE = "x-mcp-token"' : '';
    const content = `[mcp_servers.infrastructure]\ncommand = "${escapedNode}"\nargs = ["${escapedBridge}"]\n\n[mcp_servers.infrastructure.env]\nINFRA_MCP_URL = "${target}"\nINFRA_MCP_TOKEN = "${value}"${authLine}`;
    return {
      clientId: client.id,
      format: 'toml',
      extension: '.toml',
      filename: client.filename,
      content,
      writableJsonFragment: null,
      installHint: `合并至 ${client.defaultPath}`,
    };
  }

  if (client.id === 'goose') {
    const authLine = authMode === 'x-mcp-token' ? '\n      INFRA_MCP_AUTH_MODE: "x-mcp-token"' : '';
    const content = `extensions:\n  infrastructure:\n    cmd: "${escapedNode}"\n    args: ["${escapedBridge}"]\n    env:\n      INFRA_MCP_URL: "${target}"\n      INFRA_MCP_TOKEN: "${value}"${authLine}`;
    return {
      clientId: client.id,
      format: 'yaml',
      extension: '.yaml',
      filename: client.filename,
      content,
      writableJsonFragment: null,
      installHint: `粘贴到 ${client.defaultPath}`,
    };
  }

  if (client.id === 'continue') {
    const authLine = authMode === 'x-mcp-token' ? '\n      INFRA_MCP_AUTH_MODE: "x-mcp-token"' : '';
    const content = `mcpServers:\n  - name: infrastructure\n    command: "${escapedNode}"\n    args:\n      - "${escapedBridge}"\n    env:\n      INFRA_MCP_URL: "${target}"\n      INFRA_MCP_TOKEN: "${value}"${authLine}`;
    return {
      clientId: client.id,
      format: 'yaml',
      extension: '.yaml',
      filename: client.filename,
      content,
      writableJsonFragment: null,
      installHint: `粘贴到 ${client.defaultPath}`,
    };
  }

  if (client.id === 'deepseek-runtime') {
    const content = `plugins:\n  - id: infrastructure-mcp\n    name: "@deepseek-ai/dsh-mcp-client"\n    config:\n      transport: streamable-http\n      url: "${target}"\n      headers:\n${authHeaderYamlLines(value, authMode)}`;
    return {
      clientId: client.id,
      format: 'yaml',
      extension: '.yaml',
      filename: client.filename,
      content,
      writableJsonFragment: null,
      installHint: `粘贴到 ${client.defaultPath}`,
    };
  }

  if (client.id === 'crush') {
    const hdrKey = authMode === 'x-mcp-token' ? 'X-Mcp-Token' : 'Authorization';
    const hdrVal = authMode === 'x-mcp-token' ? value : `Bearer ${value}`;
    const content = `mcp add infrastructure --type http --url "${target}" --header ${hdrKey} "${hdrVal}"`;
    return {
      clientId: client.id,
      format: 'sh',
      extension: '.sh',
      filename: client.filename,
      content,
      writableJsonFragment: null,
      installHint: `在终端运行或写入 ${client.defaultPath}`,
    };
  }

  if (client.id === 'claude-code') {
    const content = `claude mcp add --transport http infrastructure ${target} --header "${authHeaderLine(value, authMode)}"`;
    const writable = JSON.stringify(buildJsonConfigObject({
      clientId: client.id, endpointUrl, token: value, authMode, nodePath, bridgePath, surface,
    }), null, 2);
    return {
      clientId: client.id,
      format: 'sh',
      extension: '.sh',
      filename: client.filename,
      content,
      writableJsonFragment: writable,
      installHint: `在项目根目录运行命令，或将 JSON 片段写入 ${client.defaultPath}`,
    };
  }

  if (client.id === 'copilot-cli') {
    const content = `copilot mcp add --transport http infrastructure ${target} --header "${authHeaderLine(value, authMode)}"`;
    const writable = JSON.stringify(buildJsonConfigObject({
      clientId: client.id, endpointUrl, token: value, authMode, nodePath, bridgePath, surface,
    }), null, 2);
    return {
      clientId: client.id,
      format: 'sh',
      extension: '.sh',
      filename: client.filename,
      content,
      writableJsonFragment: writable,
      installHint: `在终端运行命令，或将 JSON 片段写入 ${client.defaultPath}`,
    };
  }

  if (client.id === 'stdio-bridge') {
    const authEnv = authMode === 'x-mcp-token' ? '\n# INFRA_MCP_AUTH_MODE=x-mcp-token' : '';
    const content = `"${nodePath || 'node'}" "${bridgePath}"\n# INFRA_MCP_URL=${target}\n# INFRA_MCP_TOKEN=${value}${authEnv}`;
    return {
      clientId: client.id,
      format: 'sh',
      extension: '.sh',
      filename: client.filename,
      content,
      writableJsonFragment: null,
      installHint: '配置为任意 stdio 客户端的启动命令并注入上述环境变量',
    };
  }

  if (client.id === 'local-node') {
    const authFlag = authMode === 'x-mcp-token' ? ' --auth-mode x-mcp-token' : '';
    const content = `"${nodePath || 'node'}" "${cliPath}" probe --url "${target}" --token "${value}"${authFlag} --json`;
    return {
      clientId: client.id,
      format: 'sh',
      extension: '.sh',
      filename: client.filename,
      content,
      writableJsonFragment: null,
      installHint: '在终端运行本地 CLI 探针命令验证端到端连通性',
    };
  }

  // All remaining clients produce strict, comment-free JSON
  const jsonObj = buildJsonConfigObject({
    clientId: client.id,
    endpointUrl,
    token: value,
    authMode,
    nodePath,
    bridgePath,
    surface,
  });
  const content = JSON.stringify(jsonObj, null, 2);
  const format = client.format || 'json';
  return {
    clientId: client.id,
    format,
    extension: EXTENSION_BY_FORMAT[format] || '.json',
    filename: client.filename,
    content,
    writableJsonFragment: format === 'json' ? content : null,
    installHint: `粘贴到 ${client.defaultPath}`,
  };
}

/**
 * Zero-clone curl verification snippet (for Console Setup tab & CLI docs).
 */
export function buildCurlProbeCommand({ endpointUrl, token, authMode = 'bearer' }) {
  const value = token || '<YOUR_MCP_TOKEN>';
  const hdr = authHeaderLine(value, authMode);
  return `curl -sS -X POST "${endpointUrl}" \\\n  -H "Content-Type: application/json" \\\n  -H "Accept: application/json" \\\n  -H "MCP-Protocol-Version: 2025-06-18" \\\n  -H "${hdr}" \\\n  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'`;
}
