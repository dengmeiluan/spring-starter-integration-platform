/**
 * `call` 子命令的参数解析纯函数（支持 JSON 对象/数组、--arg k=v、--<key> <val>、INFRA_MCP_TOKEN 与 --auth-mode）。
 */
import process from 'node:process';

export function coerceArgValue(raw) {
  if (raw === 'true') return true;
  if (raw === 'false') return false;
  const trimmed = String(raw).trim();
  if ((trimmed.startsWith('[') && trimmed.endsWith(']'))
      || (trimmed.startsWith('{') && trimmed.endsWith('}'))) {
    try {
      return JSON.parse(trimmed);
    } catch {
      // 非合法 JSON 时回落原字符串
    }
  }
  const digits = raw.startsWith('-') ? raw.slice(1) : raw;
  if (/^-?\d+$/.test(raw) && !(digits.length > 1 && digits.startsWith('0'))) return Number(raw);
  return raw;
}

export function parseCallArgv(argv) {
  const positional = [];
  const args = {};
  let token = '';
  let tokenExplicit = false;
  let json = false;
  let authMode = process.env.INFRA_MCP_AUTH_MODE === 'x-mcp-token' ? 'x-mcp-token' : 'bearer';

  for (let i = 1; i < argv.length; i += 1) {
    const value = argv[i];
    if (value === '--arg') {
      const pair = argv[++i];
      if (pair === undefined || !pair.includes('=')) {
        throw new Error(`--arg 需要 k=v 形式（收到 "${pair ?? ''}"）；用法：infra-mcp-cli call <url> <tool> <action> --arg k=v --token <t>`);
      }
      const eq = pair.indexOf('=');
      const key = pair.slice(0, eq);
      const raw = pair.slice(eq + 1);
      if (!key) throw new Error(`--arg 的键不能为空（收到 "${pair}"）`);
      if (Object.prototype.hasOwnProperty.call(args, key)) {
        throw new Error(`--arg ${key} 重复给出（以最后一次为准会静默覆盖，直接报错）`);
      }
      args[key] = coerceArgValue(raw);
    } else if (value === '--token') {
      token = argv[++i] ?? '';
      tokenExplicit = true;
    } else if (value === '--auth-mode') {
      const mode = String(argv[++i] ?? '').trim().toLowerCase();
      if (mode !== 'bearer' && mode !== 'x-mcp-token') {
        throw new Error(`--auth-mode 仅支持 bearer 或 x-mcp-token（收到 "${mode}"）`);
      }
      authMode = mode;
    } else if (value === '--json') {
      json = true;
    } else if (value.startsWith('--')) {
      throw new Error(`未知选项 ${value}；用法：infra-mcp-cli call <url> <tool> <action> --arg k=v --token <t>`);
    } else {
      positional.push(value);
    }
  }
  const [url, tool, action] = positional;
  if (!url || !tool || !action) {
    throw new Error('call 需要 <url> <tool> <action> 三个位置参数；用法：infra-mcp-cli call <url> <tool> <action> --arg k=v --token <t>');
  }
  if (!tokenExplicit && process.env.INFRA_MCP_TOKEN) {
    token = process.env.INFRA_MCP_TOKEN;
  }
  return { url, tool, action, token, authMode, json, arguments: { action, ...args } };
}

export function buildCallRequest(tool, args) {
  return { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: tool, arguments: args } };
}
