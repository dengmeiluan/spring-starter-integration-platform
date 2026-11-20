#!/usr/bin/env node
/**
 * Infrastructure MCP CLI（零依赖，P5）。
 *
 * 子命令：
 *   list    列出支持的客户端与配置形状
 *   detect  检查本机命令/官方配置路径（installed 无法可靠判断时为 null）
 *   probe   GET 服务卡 + initialize + tools/list，失败返回非零退出码
 *   install 生成指定客户端配置片段
 *   config  install 的别名，便于脚本语义更清楚
 *   call    试跑单个工具：拼 JSON-RPC tools/call 发请求并 pretty-print 响应（2026-11-19 R22）
 *
 * URL/token：--url/--token 优先，其次 INFRA_MCP_URL/INFRA_MCP_TOKEN（call 的 url 是位置参数）。
 */
import process from 'node:process';
import { existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { delimiter, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildCallRequest, parseCallArgv } from './callArgs.mjs';

const BRIDGE_PATH = fileURLToPath(new URL('./infra-mcp-stdio.mjs', import.meta.url));
const DEFAULT_URL = process.env.INFRA_MCP_URL || 'http://127.0.0.1:5602/mcp';
const DEFAULT_TOKEN = process.env.INFRA_MCP_TOKEN || '';

const CLIENTS = [
  { id: 'generic-http', name: '通用 HTTP', kind: 'remote', configPath: '任意支持 Streamable HTTP 的客户端', snippet: 'json' },
  { id: 'cursor', name: 'Cursor', kind: 'ide', configPath: join(homedir(), '.cursor', 'mcp.json'), snippet: 'json' },
  { id: 'claude-code', name: 'Claude Code', kind: 'cli', configPath: join(process.cwd(), '.mcp.json'), snippet: 'command' },
  { id: 'claude-desktop', name: 'Claude Desktop', kind: 'desktop', configPath: process.platform === 'win32'
    ? join(process.env.APPDATA || join(homedir(), 'AppData', 'Roaming'), 'Claude', 'claude_desktop_config.json')
    : join(homedir(), 'Library', 'Application Support', 'Claude', 'claude_desktop_config.json'), snippet: 'json' },
  { id: 'vscode', name: 'VS Code', kind: 'ide', configPath: join(process.cwd(), '.vscode', 'mcp.json'), snippet: 'vscode' },
  { id: 'windsurf', name: 'Windsurf', kind: 'ide', configPath: join(homedir(), '.codeium', 'windsurf', 'mcp_config.json'), snippet: 'json' },
  { id: 'codex', name: 'Codex', kind: 'cli', configPath: join(homedir(), '.codex', 'config.toml'), snippet: 'toml' },
  { id: 'deepseek-runtime', name: 'DeepSeekRuntime', kind: 'cli', configPath: join(process.cwd(), 'cordis.yml'), snippet: 'yaml' },
  { id: 'opencode', name: 'OpenCode', kind: 'cli', configPath: join(homedir(), '.config', 'opencode', 'opencode.json'), snippet: 'json' },
  { id: 'trae', name: 'TRAE', kind: 'ide', configPath: join(process.cwd(), '.trae', 'mcp.json'), snippet: 'json' },
  { id: 'codebuddy', name: 'CodeBuddy Code CLI', kind: 'cli', configPath: join(homedir(), '.codebuddy', '.mcp.json'), snippet: 'json' },
  { id: 'qoder', name: 'Qoder', kind: 'cli', configPath: join(homedir(), '.qoder', 'settings.json'), snippet: 'json' },
  { id: 'cherry-studio', name: 'Cherry Studio', kind: 'desktop', configPath: '面板内粘贴', snippet: 'json' },
  { id: 'antigravity', name: 'Antigravity', kind: 'ide', configPath: join(homedir(), '.gemini', 'config', 'mcp_config.json'), snippet: 'json' },
  // 2026-11-20 与页面 CLIENTS 同批补的 7 家（守卫 mcpAccessPageContract 对账两边 id 集合）：
  // 每家 configPath 按官方文档核实，没有官方出处的国产客户端不进清单。
  { id: 'gemini-cli', name: 'Gemini CLI', kind: 'cli', configPath: join(homedir(), '.gemini', 'settings.json'), snippet: 'json' },
  { id: 'cline', name: 'Cline', kind: 'ide', configPath: join(homedir(), '.cline', 'data', 'settings', 'cline_mcp_settings.json'), snippet: 'json' },
  { id: 'roo-code', name: 'Roo Code', kind: 'ide', configPath: join(process.cwd(), '.roo', 'mcp.json'), snippet: 'json' },
  { id: 'zed', name: 'Zed', kind: 'ide', configPath: join(homedir(), '.config', 'zed', 'settings.json'), snippet: 'json' },
  { id: 'goose', name: 'Goose', kind: 'cli', configPath: join(homedir(), '.config', 'goose', 'config.yaml'), snippet: 'yaml' },
  { id: 'copilot-agent', name: 'Copilot Coding Agent', kind: 'remote', configPath: join(process.cwd(), '.github', 'mcp.json'), snippet: 'json' },
  { id: 'jetbrains', name: 'JetBrains AI Assistant', kind: 'ide', configPath: 'Settings | AI | MCP（无独立配置文件）', snippet: 'json' },
  // 2026-11-20 zcode 接入战役：ZCode 对 http transport 响应做严格校验（本仓响应顶层非标 requestId 键被拒），
  // 接入正路是 stdio 桥；snippet 标 'command' 指「以 command（stdio）形态接入」，实际片段是 config.json 里的 JSON。
  { id: 'zcode', name: 'ZCode', kind: 'cli', configPath: join(homedir(), '.zcode', 'cli', 'config.json'), snippet: 'command' },
  { id: 'stdio-bridge', name: 'stdio 桥', kind: 'bridge', configPath: BRIDGE_PATH, snippet: 'command' },
  { id: 'local-node', name: '本地 Node CLI', kind: 'cli', configPath: fileURLToPath(new URL('./infra-mcp-cli.mjs', import.meta.url)), snippet: 'command' },
];

function parseArgs(argv) {
  const args = { command: argv[0] || 'help', json: false, surface: 'full', client: 'generic-http', url: DEFAULT_URL, token: DEFAULT_TOKEN };
  for (let i = 1; i < argv.length; i += 1) {
    const value = argv[i];
    if (value === '--json') args.json = true;
    else if (value === '--client') args.client = argv[++i] || args.client;
    else if (value === '--url') args.url = argv[++i] || args.url;
    else if (value === '--token') args.token = argv[++i] || args.token;
    else if (value === '--surface') args.surface = argv[++i] || args.surface;
  }
  return args;
}

function print(value, jsonOutput) {
  if (jsonOutput) console.log(JSON.stringify(value, null, 2));
  else if (typeof value === 'string') console.log(value);
  else console.log(JSON.stringify(value, null, 2));
}

function commandFound(command) {
  if (!command) return false;
  const names = process.platform === 'win32' ? [command, `${command}.cmd`, `${command}.exe`] : [command];
  return String(process.env.PATH || '').split(delimiter).some((dir) => names.some((name) => existsSync(join(dir, name))));
}

function clientById(id) {
  const client = CLIENTS.find((item) => item.id === id);
  if (!client) throw new Error(`未知客户端 ${id}；先运行 infra-mcp list 查看可用 id`);
  return client;
}

function detect() {
  return CLIENTS.map((client) => ({
    id: client.id,
    name: client.name,
    kind: client.kind,
    commandFound: client.kind === 'cli' || client.kind === 'bridge' ? commandFound('node') : null,
    configPath: client.configPath,
    configFound: client.kind === 'remote' || client.configPath.includes('面板内') ? null : existsSync(client.configPath),
    // 配置格式跨版本且常含 JSON/TOML/YAML 多种布局；无法稳定解析时必须诚实回 null。
    installed: null,
  }));
}

function endpoint(url, surface) {
  if (surface !== 'compact') return url;
  return `${url}${url.includes('?') ? '&' : '?'}surface=compact`;
}

function jsonConfig(client, url, token, surface) {
  const value = token || '<YOUR_MCP_TOKEN>';
  const target = endpoint(url, surface);
  if (client.id === 'vscode' || client.id === 'copilot-agent') {
    return { servers: { infrastructure: { type: 'http', url: target, headers: { Authorization: `Bearer ${value}` } } } };
  }
  // Zed 不原生讲 HTTP MCP：按官方文档经 mcp-remote 桥包成本地 context_server。
  if (client.id === 'zed') {
    return { context_servers: { infrastructure: { command: { path: 'npx', args: ['mcp-remote', target, '--header', `Authorization: Bearer ${value}`] } } } };
  }
  return { mcpServers: { infrastructure: { type: 'http', url: target, headers: { Authorization: `Bearer ${value}` } } } };
}

function configFor(client, url, token, surface) {
  const value = token || '<YOUR_MCP_TOKEN>';
  const target = endpoint(url, surface);
  if (client.snippet === 'toml') {
    return `[mcp_servers.infrastructure]\ncommand = "node"\nargs = ["${BRIDGE_PATH.replaceAll('\\', '\\\\')}"]\n\n[mcp_servers.infrastructure.env]\nINFRA_MCP_URL = "${target}"\nINFRA_MCP_TOKEN = "${value}"`;
  }
  if (client.snippet === 'yaml') {
    // Goose 的 MCP server 叫 extension（顶级 extensions 键）；远程 HTTP 没有稳定 yaml 形状，
    // 给本仓 stdio 桥是确定可用的接入路径（与 codex 的 toml 桥同一思路）。
    if (client.id === 'goose') {
      return `extensions:\n  infrastructure:\n    cmd: node\n    args: ["${BRIDGE_PATH.replaceAll('\\', '\\\\')}"]\n    env:\n      INFRA_MCP_URL: "${target}"\n      INFRA_MCP_TOKEN: "${value}"`;
    }
    return `plugins:\n  - id: infrastructure-mcp\n    name: "@deepseek-ai/dsh-mcp-client"\n    config:\n      transport: streamable-http\n      url: "${target}"\n      headers:\n        Authorization: "Bearer ${value}"`;
  }
  if (client.snippet === 'command') {
    if (client.id === 'zcode') {
      // ZCode 的服务器清单嵌在 mcp.servers（不是顶层 mcpServers），粘错层级不报错、只是不加载；
      // 且 http 直连会被其严格校验拒绝（判例见 docs/MCP.md §6 zcode 小节）——只给 stdio 桥形态。
      // command 用 process.execPath 给出本机 node 绝对路径：ZCode 配置不展开模板变量、不查 PATH 简名。
      return JSON.stringify({
        mcp: { servers: { infrastructure: {
          command: process.execPath,
          args: [BRIDGE_PATH],
          env: { INFRA_MCP_URL: target, INFRA_MCP_TOKEN: value },
        } } },
      }, null, 2);
    }
    if (client.id === 'stdio-bridge') {
      return `node "${BRIDGE_PATH}"\n# INFRA_MCP_URL=${target}\n# INFRA_MCP_TOKEN=${value}`;
    }
    if (client.id === 'claude-code') {
      // Claude Code 有自己的 mcp add 子命令：给 probe 命令是「能跑但不是接入」的误导。
      return `claude mcp add --transport http infrastructure ${target} --header "Authorization: Bearer ${value}"`;
    }
    return `node "${fileURLToPath(new URL('./infra-mcp-cli.mjs', import.meta.url))}" probe --url "${target}" --token "${value}" --json`;
  }
  return JSON.stringify(jsonConfig(client, url, token, surface), null, 2);
}

function extractJson(text) {
  if (!text) return null;
  const lines = text.split(/\r?\n/).filter((line) => line.startsWith('data:')).map((line) => line.slice(5).trim()).filter(Boolean);
  const payload = lines.length ? lines[lines.length - 1] : text;
  try { return JSON.parse(payload); } catch { return null; }
}

function headers(token) {
  const result = { 'content-type': 'application/json', accept: 'application/json, text/event-stream' };
  if (token) result.authorization = `Bearer ${token}`;
  return result;
}

async function request(url, token, method, payload) {
  const response = await fetch(url, { method, headers: headers(token), ...(payload === undefined ? {} : { body: JSON.stringify(payload) }) });
  const text = await response.text();
  const data = extractJson(text);
  return { response, text, data };
}

async function probe(args) {
  const card = await request(args.url, args.token, 'GET');
  if (!card.response.ok || !card.data) throw new Error(`服务卡失败：HTTP ${card.response.status} ${card.text.slice(0, 200)}`);
  const init = await request(args.url, args.token, 'POST', { jsonrpc: '2.0', id: 1, method: 'initialize', params: { protocolVersion: '2024-11-05', capabilities: {}, clientInfo: { name: 'infra-mcp-cli', version: '1.0.0' } } });
  const tools = await request(args.url, args.token, 'POST', { jsonrpc: '2.0', id: 2, method: 'tools/list', params: {} });
  if (!init.response.ok || !init.data || init.data.error) throw new Error(`initialize 失败：${init.text.slice(0, 300)}`);
  if (!tools.response.ok || !tools.data || tools.data.error) throw new Error(`tools/list 失败：${tools.text.slice(0, 300)}`);
  return {
    ok: true,
    url: args.url,
    protocolVersion: card.data.protocolVersion || init.data.result?.protocolVersion || 'unknown',
    serverInfo: card.data.serverInfo || null,
    toolCount: Array.isArray(tools.data.result?.tools) ? tools.data.result.tools.length : 0,
    keyPrefix: args.token ? `${args.token.slice(0, 14)}…` : null,
    surface: card.data.surface || 'full',
  };
}

/**
 * call 子命令（2026-11-19 R22）：试跑单个工具。
 * 错误如实透传：JSON-RPC error（code/message/data 原样 pretty-print）且退出码非零；
 * HTTP 非 200 / 响应不是 JSON 也如实报告，不把失败伪装成空结果。
 */
async function callTool(argv) {
  const parsed = parseCallArgv(argv);
  const payload = buildCallRequest(parsed.tool, parsed.arguments);
  const { response, text, data } = await request(parsed.url, parsed.token, 'POST', payload);
  if (!response.ok) {
    throw new Error(`HTTP ${response.status} ${text.slice(0, 200)}`);
  }
  if (!data) {
    throw new Error(`响应不是 JSON（SSE 流外无 data 行）：${text.slice(0, 200)}`);
  }
  if (data.error) {
    // JSON-RPC 错误原样输出：调用方需要 code（如 -32602 参数错 / -32003 权限错）自己纠正；
    // 错误输出固定 pretty JSON（不走 --json 文本开关）——错误路径优先保证机器可解析
    print({ ok: false, error: data.error, id: data.id ?? null }, true);
    process.exitCode = 1;
    return;
  }
  print(data, parsed.json);
}

function usage() {
  return '用法：infra-mcp <list|detect|probe|install|config|call> [--client ID] [--url URL] [--token TOKEN] [--surface compact|full] [--json]\n'
    + '      infra-mcp call <url> <tool> <action> [--arg k=v ...] [--token TOKEN] [--json]';
}

const args = parseArgs(process.argv.slice(2));
try {
  if (args.command === 'list') {
    print({ clients: CLIENTS }, args.json);
  } else if (args.command === 'detect') {
    print({ clients: detect() }, args.json);
  } else if (args.command === 'install' || args.command === 'config') {
    const client = clientById(args.client);
    print({ client: client.id, url: endpoint(args.url, args.surface), config: configFor(client, args.url, args.token, args.surface) }, args.json);
  } else if (args.command === 'probe') {
    const result = await probe(args);
    print(result, args.json);
  } else if (args.command === 'call') {
    // call 的参数形态（位置参数 + 重复 --arg）与通用 parseArgs 不兼容，独立解析
    await callTool(process.argv.slice(2));
  } else {
    console.log(usage());
    process.exitCode = args.command === 'help' ? 0 : 2;
  }
} catch (error) {
  if (args.json) print({ ok: false, error: error.message }, true);
  else console.error(`infra-mcp: ${error.message}`);
  process.exitCode = 1;
}
