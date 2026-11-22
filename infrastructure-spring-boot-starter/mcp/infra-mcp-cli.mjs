#!/usr/bin/env node
/**
 * Infrastructure MCP CLI（零依赖，P5）。
 *
 * 子命令：
 *   list    列出支持的客户端与配置形状
 *   detect  检查本机命令/官方配置路径（installed 无法可靠判断时为 null）；人类模式输出
 *           客户端/命令/找到与否三列表（✗ = 未检出不算错误；只探名册声明的命令）
 *   probe   GET 服务卡 + initialize + tools/list，失败返回非零退出码
 *   install 生成指定客户端配置片段；--write 才落盘：读现有 JSON → upsert 目标条目
 *           （保留其他条目，绝不整文件覆盖）；codex（TOML）做段级 upsert——
 *           [mcp_servers.infrastructure] 段整段替换、段外配置一字不动（2026-11-21 波7）。
 *           → 先备份 .bak-<时间戳> 再写回（2026-11-21）。
 *           默认（及 --print）只打印不动文件——安全默认。JSON 损坏/TOML 无法安全定位段/
 *           格式未收录一律拒绝写入；
 *           未设置 INFRA_MCP_TOKEN（或 token 仍是占位符形态）同样拒绝写入——绝不落盘
 *           一条永远 401 的死配置（打印模式不受影响）
 * config  install 的别名，便于脚本语义更清楚
 *   call    试跑单个工具：拼 JSON-RPC tools/call 发请求并 pretty-print 响应（2026-11-19 R22）
 *
 * URL/token：--url/--token 优先，其次 INFRA_MCP_URL/INFRA_MCP_TOKEN（call 的 url 是位置参数）。
 */
import process from 'node:process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { delimiter, dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildCallRequest, parseCallArgv } from './callArgs.mjs';

const BRIDGE_PATH = fileURLToPath(new URL('./infra-mcp-stdio.mjs', import.meta.url));
const DEFAULT_URL = process.env.INFRA_MCP_URL || 'http://127.0.0.1:5602/mcp';
const DEFAULT_TOKEN = process.env.INFRA_MCP_TOKEN || '';

// cli：该客户端官方 CLI 的可执行命令名，detect 逐个探测（where/which 语义，只探名册声明的命令）。
// null = 无 CLI（GUI/插件/远程）或命令名未在官方文档核实——不虚构（2026-11-21 detect 增强战役）。
// 守卫 mcpAccessPageContract 按 `{ id: '...'` 对账页面与 CLI 的 id 集合：名册成员/顺序/configPath 均不变。
const CLIENTS = [
  { id: 'generic-http', name: '通用 HTTP', kind: 'remote', configPath: '任意支持 Streamable HTTP 的客户端', snippet: 'json', cli: null },
  { id: 'cursor', name: 'Cursor', kind: 'ide', configPath: join(homedir(), '.cursor', 'mcp.json'), snippet: 'json', cli: 'cursor' },
  { id: 'claude-code', name: 'Claude Code', kind: 'cli', configPath: join(process.cwd(), '.mcp.json'), snippet: 'command', cli: 'claude' },
  { id: 'claude-desktop', name: 'Claude Desktop', kind: 'desktop', configPath: process.platform === 'win32'
    ? join(process.env.APPDATA || join(homedir(), 'AppData', 'Roaming'), 'Claude', 'claude_desktop_config.json')
    : join(homedir(), 'Library', 'Application Support', 'Claude', 'claude_desktop_config.json'), snippet: 'json', cli: null },
  { id: 'vscode', name: 'VS Code', kind: 'ide', configPath: join(process.cwd(), '.vscode', 'mcp.json'), snippet: 'vscode', cli: 'code' },
  { id: 'windsurf', name: 'Windsurf', kind: 'ide', configPath: join(homedir(), '.codeium', 'windsurf', 'mcp_config.json'), snippet: 'json', cli: 'windsurf' },
  { id: 'codex', name: 'Codex', kind: 'cli', configPath: join(homedir(), '.codex', 'config.toml'), snippet: 'toml', cli: 'codex' },
  { id: 'deepseek-runtime', name: 'DeepSeekRuntime', kind: 'cli', configPath: join(process.cwd(), 'cordis.yml'), snippet: 'yaml', cli: null },
  { id: 'opencode', name: 'OpenCode', kind: 'cli', configPath: join(homedir(), '.config', 'opencode', 'opencode.json'), snippet: 'json', cli: 'opencode' },
  { id: 'trae', name: 'TRAE', kind: 'ide', configPath: join(process.cwd(), '.trae', 'mcp.json'), snippet: 'json', cli: null },
  { id: 'codebuddy', name: 'CodeBuddy Code CLI', kind: 'cli', configPath: join(homedir(), '.codebuddy', '.mcp.json'), snippet: 'json', cli: 'codebuddy' },
  { id: 'qoder', name: 'Qoder', kind: 'cli', configPath: join(homedir(), '.qoder', 'settings.json'), snippet: 'json', cli: 'qoder' },
  { id: 'cherry-studio', name: 'Cherry Studio', kind: 'desktop', configPath: '面板内粘贴', snippet: 'json', cli: null },
  { id: 'antigravity', name: 'Antigravity', kind: 'ide', configPath: join(homedir(), '.gemini', 'config', 'mcp_config.json'), snippet: 'json', cli: null },
  // 2026-11-20 与页面 CLIENTS 同批补的 7 家（守卫 mcpAccessPageContract 对账两边 id 集合）：
  // 每家 configPath 按官方文档核实，没有官方出处的国产客户端不进清单。
  { id: 'gemini-cli', name: 'Gemini CLI', kind: 'cli', configPath: join(homedir(), '.gemini', 'settings.json'), snippet: 'json', cli: 'gemini' },
  { id: 'cline', name: 'Cline', kind: 'ide', configPath: join(homedir(), '.cline', 'data', 'settings', 'cline_mcp_settings.json'), snippet: 'json', cli: null },
  { id: 'roo-code', name: 'Roo Code', kind: 'ide', configPath: join(process.cwd(), '.roo', 'mcp.json'), snippet: 'json', cli: null },
  { id: 'zed', name: 'Zed', kind: 'ide', configPath: join(homedir(), '.config', 'zed', 'settings.json'), snippet: 'json', cli: 'zed' },
  { id: 'goose', name: 'Goose', kind: 'cli', configPath: join(homedir(), '.config', 'goose', 'config.yaml'), snippet: 'yaml', cli: 'goose' },
  { id: 'copilot-agent', name: 'Copilot Coding Agent', kind: 'remote', configPath: join(process.cwd(), '.github', 'mcp.json'), snippet: 'json', cli: null },
  { id: 'jetbrains', name: 'JetBrains AI Assistant', kind: 'ide', configPath: 'Settings | AI | MCP（无独立配置文件）', snippet: 'json', cli: null },
  // 2026-11-21 波8 R162 名册扩展：候选 6 家核实进 5 家，Aider 不进（官方 config 参考
  // https://aider.chat/docs/config.html 无任何 MCP 选项，无原生 MCP 客户端支持——第三方
  // 包装器的存在恰恰反证官方没有）。每家 configPath 按官方文档核实（铁律：无官方出处不进清单）。
  // Continue：路径 https://docs.continue.dev/customize/deep-dives/configuration（~/.continue/config.yaml）；
  //   形状 https://docs.continue.dev/customize/deep-dives/mcp 与 https://docs.continue.dev/reference
  //   （mcpServers 是 YAML 列表：name/command/args/env；远程 headers 无官方文档，片段给 stdio 形态）。
  //   无官方 CLI（VS Code/JetBrains 插件）→ cli=null；YAML → 拒写通道。
  { id: 'continue', name: 'Continue', kind: 'ide', configPath: join(homedir(), '.continue', 'config.yaml'), snippet: 'yaml', cli: null },
  // Kilo Code：https://kilo.ai/docs/automate/mcp/using-in-kilo-code（全局 ~/.config/kilo/kilo.jsonc，
  //   kilo.json 变体同页；MCP 嵌在 mcp 键下、远程条目 type:remote + url + headers——headers 官方
  //   有示例，是少数远程直连带 Bearer 的确定形态）；CLI 命令 kilo：https://kilo.ai/docs/code-with-ai/platforms/cli。
  //   configPath 取 kilo.json（纯 JSON 语义；jsonc 带注释时 JSON 解析失败会走拒写保护，宁拒不误写）。
  { id: 'kilo-code', name: 'Kilo Code', kind: 'cli', configPath: join(homedir(), '.config', 'kilo', 'kilo.json'), snippet: 'json', cli: 'kilo' },
  // Amazon Q Developer CLI：https://docs.aws.amazon.com/amazonq/latest/qdeveloper-ug/command-line-mcp-config-CLI.html
  //   （mcpServers 键；远程仅 OAuth/开放端点、无 headers 文档）+ https://docs.aws.amazon.com/amazonq/latest/qdeveloper-ug/mcp-ide.html
  //   （"mcp.json files may also be used by the Q CLI"；~/.aws/amazonq/mcp.json 是官方文档记载的全局
  //   legacy 位置，useLegacyMcpJson 默认 true 仍读）。远程带不上 Bearer → 接入正路走 stdio 桥
  //   （command/args/env 是官方字段）；CLI 命令 q（q mcp add）。
  { id: 'q-cli', name: 'Amazon Q Developer CLI', kind: 'cli', configPath: join(homedir(), '.aws', 'amazonq', 'mcp.json'), snippet: 'json', cli: 'q' },
  // Crush：https://github.com/charmbracelet/crush（README Configuration/MCPs 段：配置是 crushrc
  //   ——Bash 语法，官方接法 mcp add --type http --url … --header Authorization …；旧 JSON 格式
  //   官方已标 deprecated，且 JSON 状态文件明确「不是配置、不要手编」）。crushrc 无既有通道 → 拒写；
  //   CLI 命令 crush（README 同页：crush logs 等）。
  { id: 'crush', name: 'Crush', kind: 'cli', configPath: join(homedir(), '.config', 'crush', 'crushrc'), snippet: 'command', cli: 'crush' },
  // Warp：https://docs.warp.dev/agents/capabilities/mcp（全局 ~/.warp/.mcp.json；mcpServers 下远程
  //   条目官方示例就是 url + headers，Bearer 可直连）；warp CLI 有 mcp 子命令：https://docs.warp.dev/developers/cli。
  { id: 'warp', name: 'Warp', kind: 'cli', configPath: join(homedir(), '.warp', '.mcp.json'), snippet: 'json', cli: 'warp' },
  // 2026-11-21 波9 W-F5 名册扩展（29→33，斥候 S5 #11-14 四家官方文档全核实；铁律同上批：
  // 无官方出处不进清单）。写入通道裁决：四家键结构清晰且 deepUpsert 通用深度合并可直达
  // （copilot-cli/droid/augment 走默认 mcpServers 形态；amp 是字面键 amp.mcpServers，
  // 单键链 ['amp.mcpServers','infrastructure'] 长度 2，无需改合并实现）——全部可写。
  // GitHub Copilot CLI：https://docs.github.com/en/copilot/how-tos/copilot-cli/customize-copilot/add-mcp-servers
  //   （用户级 ~/.copilot/mcp-config.json 顶层 mcpServers；远程条目官方示例 type:"http"+url+headers；
  //   官方命令 copilot mcp add --transport http <name> <url> --header "Authorization: Bearer <key>"）。
  //   与在册 copilot-agent（.github/mcp.json 仓库托管）是两个客户端两条路径，不重复。
  //   snippet='command' 与 claude-code 同判例：打印官方 mcp add 命令，--write 落盘用文件形态
  //   （jsonFragmentFor 特判）。
  { id: 'copilot-cli', name: 'GitHub Copilot CLI', kind: 'cli', configPath: join(homedir(), '.copilot', 'mcp-config.json'), snippet: 'command', cli: 'copilot' },
  // Amp（Sourcegraph）：https://ampcode.com/docs/customize/mcp（用户配置 ~/.config/amp/settings.json；
  //   键是字面量 "amp.mcpServers"——点号在键名字符串内、非嵌套对象，官方 JSON 示例逐字；
  //   远程条目 url+headers、无 type 键，官方 linear/sourcegraph 示例均无（有 url 即远程）。
  //   官方命令 amp mcp remote add <name> <url> --auth bearer）。
  { id: 'amp', name: 'Amp', kind: 'cli', configPath: join(homedir(), '.config', 'amp', 'settings.json'), snippet: 'json', cli: 'amp' },
  // Droid（Factory）：https://docs.factory.com/harness/mcp（用户级 ~/.factory/mcp.json 顶层
  //   mcpServers；远程条目官方示例 type:"http"+url+headers；官方命令 droid mcp add <name> <url>
  //   --type http --header "Authorization: Bearer <key>"，且 add 固定写进用户级配置）。
  { id: 'droid', name: 'Droid', kind: 'cli', configPath: join(homedir(), '.factory', 'mcp.json'), snippet: 'json', cli: 'droid' },
  // Augment Code / Auggie：https://docs.augmentcode.com/setup-augment/mcp（VS Code 插件侧
  //   Settings 面板 / Easy MCP）+ https://docs.augmentcode.com/cli/integrations（Auggie CLI：
  //   ~/.augment/settings.json 顶层 mcpServers；远程条目官方示例 type:"http"+url+headers，
  //   "Headers are relevant for HTTP and SSE transports only"）。CLI 命令 auggie——运行期
  //   --mcp-config 可临时覆盖，无 mcp add 子命令（不虚构）。
  { id: 'augment', name: 'Augment Code / Auggie', kind: 'cli', configPath: join(homedir(), '.augment', 'settings.json'), snippet: 'json', cli: 'auggie' },
  // 2026-11-20 zcode 接入战役：ZCode 对 http transport 响应做严格校验（本仓响应顶层非标 requestId 键被拒），
  // 接入正路是 stdio 桥；snippet 标 'command' 指「以 command（stdio）形态接入」，实际片段是 config.json 里的 JSON。
  { id: 'zcode', name: 'ZCode', kind: 'cli', configPath: join(homedir(), '.zcode', 'cli', 'config.json'), snippet: 'command', cli: 'zcode' },
  { id: 'stdio-bridge', name: 'stdio 桥', kind: 'bridge', configPath: BRIDGE_PATH, snippet: 'command', cli: 'node' },
  { id: 'local-node', name: '本地 Node CLI', kind: 'cli', configPath: fileURLToPath(new URL('./infra-mcp-cli.mjs', import.meta.url)), snippet: 'command', cli: 'node' },
];

function parseArgs(argv) {
  const args = { command: argv[0] || 'help', json: false, surface: 'full', client: 'generic-http', url: DEFAULT_URL, token: DEFAULT_TOKEN, write: false };
  // install 的客户端既可 --client ID 也可位置参数（install cursor）；第一个非选项 token 视为 client
  let positionalClient;
  for (let i = 1; i < argv.length; i += 1) {
    const value = argv[i];
    if (value === '--json') args.json = true;
    else if (value === '--write') args.write = true;
    else if (value === '--print') args.write = false;
    else if (value === '--client') args.client = argv[++i] || args.client;
    else if (value === '--url') args.url = argv[++i] || args.url;
    else if (value === '--token') args.token = argv[++i] || args.token;
    else if (value === '--surface') args.surface = argv[++i] || args.surface;
    else if (!value.startsWith('--') && positionalClient === undefined) positionalClient = value;
  }
  if (positionalClient !== undefined) args.client = positionalClient;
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
    // 2026-11-21：除 node 外逐家探测名册声明的官方 CLI 命令（cli=null 的不探，绝不虚构命令名）
    cli: client.cli ?? null,
    cliFound: client.cli ? commandFound(client.cli) : null,
    configPath: client.configPath,
    configFound: client.kind === 'remote' || client.configPath.includes('面板内') ? null : existsSync(client.configPath),
    // 配置格式跨版本且常含 JSON/TOML/YAML 多种布局；无法稳定解析时必须诚实回 null。
    installed: null,
  }));
}

// ── detect 人类模式三列表（客户端/命令/找到与否）：✗ 只代表未检出，不算错误 ──
// CJK 字符占 2 列，padEnd 按 code unit 计数会把中文行挤歪，这里按显示宽度补空格。
function displayWidth(text) {
  let width = 0;
  for (const char of text) {
    const code = char.codePointAt(0);
    width += code >= 0x1100 && (code <= 0x115f || (code >= 0x2e80 && code <= 0xa4cf)) ? 2 : 1;
  }
  return width;
}

function padCell(text, width) {
  return text + ' '.repeat(Math.max(0, width - displayWidth(text)));
}

function detectTable(rows) {
  const nameWidth = Math.max(displayWidth('客户端'), ...rows.map((row) => displayWidth(row.name))) + 2;
  const cmdWidth = Math.max(displayWidth('命令'), ...rows.map((row) => displayWidth(row.cli ?? '—'))) + 2;
  const lines = [padCell('客户端', nameWidth) + padCell('命令', cmdWidth) + '找到'];
  for (const row of rows) {
    const mark = row.cli ? (row.cliFound ? '✓' : '✗') : '—';
    lines.push(padCell(row.name, nameWidth) + padCell(row.cli ?? '—', cmdWidth) + mark);
  }
  lines.push('（✗ = 未检出该命令，未安装很正常，不算错误；— = 名册未收录该客户端的 CLI 命令，不做探测）');
  return lines.join('\n');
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
  // Kilo Code 的服务器清单嵌在 mcp 键（OpenCode 系血统）；远程条目官方形态 type:remote + url + headers。
  if (client.id === 'kilo-code') {
    return { mcp: { infrastructure: { type: 'remote', url: target, headers: { Authorization: `Bearer ${value}` } } } };
  }
  // Amazon Q CLI 的远程 http 只支持 OAuth/开放端点（headers 无官方文档，直连带不上 Bearer）：
  // 官方文档化的 stdio 形态（command/args/env）+ 本仓 stdio 桥是确定可用的接入路径（与 codex 同思路）。
  if (client.id === 'q-cli') {
    return { mcpServers: { infrastructure: { command: 'node', args: [BRIDGE_PATH], env: { INFRA_MCP_URL: target, INFRA_MCP_TOKEN: value } } } };
  }
  // Claude Desktop（2026-11-21 波10 P0 死配置修复）：claude_desktop_config.json 只认 stdio
  // 的 command/args/env，不支持 type:http/url/headers 远程条目（官方 model-config 文档
  // 仅有 stdio 形态；自家 console McpAccessPage 的 note 同口径——「只认 mcpServers」）。
  // 此前走默认分支产 http 形态 = 落盘即死配置（Claude Desktop 加载不到任何东西且无报错）。
  // 接入正路走本仓 stdio 桥（与 q-cli 同思路）；command 用 process.execPath 给出本机
  // node 绝对路径——GUI 应用拉子进程不查 shell PATH，简名 node 会因路径缺失静默失败（zcode 判例）。
  if (client.id === 'claude-desktop') {
    return { mcpServers: { infrastructure: { command: process.execPath, args: [BRIDGE_PATH], env: { INFRA_MCP_URL: target, INFRA_MCP_TOKEN: value } } } };
  }
  // Warp 远程条目官方示例就是 url + headers（无 type/command 即远程），Bearer 可直连。
  if (client.id === 'warp') {
    return { mcpServers: { infrastructure: { url: target, headers: { Authorization: `Bearer ${value}` } } } };
  }
  // Amp 的服务器清单嵌在字面键 "amp.mcpServers"（点号是键名一部分，非嵌套对象——官方 JSON
  // 示例逐字）；远程条目 url+headers 即远程、无 type 键（官方 linear/sourcegraph 示例均无，
  // 与 warp 同判例：不虚构 type）。单键链 ['amp.mcpServers','infrastructure'] 可走既有深度合并。
  if (client.id === 'amp') {
    return { 'amp.mcpServers': { infrastructure: { url: target, headers: { Authorization: `Bearer ${value}` } } } };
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
    // Continue 的 mcpServers 是 YAML 列表（name/command/args/env，官方 reference 文档化的 stdio
    // 形态）；远程 headers 无官方文档——给 stdio 桥而非虚构 headers 键（与 goose 同一取舍）。
    if (client.id === 'continue') {
      return `mcpServers:\n  - name: infrastructure\n    command: node\n    args:\n      - "${BRIDGE_PATH.replaceAll('\\', '\\\\')}"\n    env:\n      INFRA_MCP_URL: "${target}"\n      INFRA_MCP_TOKEN: "${value}"`;
    }
    return `plugins:\n  - id: infrastructure-mcp\n    name: "@deepseek-ai/dsh-mcp-client"\n    config:\n      transport: streamable-http\n      url: "${target}"\n      headers:\n        Authorization: "Bearer ${value}"`;
  }
  if (client.snippet === 'command') {
    // Crush 的配置是 crushrc（Bash 语法）：官方接法就是 mcp add 命令行（README MCPs 段）
    if (client.id === 'crush') {
      return `mcp add infrastructure --type http --url "${target}" --header Authorization "Bearer ${value}"`;
    }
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
    if (client.id === 'copilot-cli') {
      // GitHub Copilot CLI 同判例（官方接法就是 mcp add 命令，docs.github.com 的 add-mcp-servers
      // 远程示例逐字）：给 probe 命令同样是「能跑但不是接入」的误导。
      return `copilot mcp add --transport http infrastructure ${target} --header "Authorization: Bearer ${value}"`;
    }
    return `node "${fileURLToPath(new URL('./infra-mcp-cli.mjs', import.meta.url))}" probe --url "${target}" --token "${value}" --json`;
  }
  return JSON.stringify(jsonConfig(client, url, token, surface), null, 2);
}

// ═══ 2026-11-21 install --write：从「打印片段」升级到「真落盘」 ═══
// 合并语义：读现有 JSON → 在该客户端对应结构上 upsert `infrastructure` 条目（保留其他
// 服务器条目与无关顶层键，绝不整文件覆盖）→ 先备份 .bak-<时间戳> 再写回。JSON 损坏或
// 格式未收录一律拒绝写入并诚实报错，不猜测修复。

// 没有独立配置文件（面板/设置界面内配置）、configPath 是可执行文件本体的客户端：--write 诚实拒绝
const NO_CONFIG_FILE = new Set(['generic-http', 'cherry-studio', 'jetbrains']);
const EXEC_SELF_CONFIG = new Set(['stdio-bridge', 'local-node']);

function refusalReason(client) {
  if (NO_CONFIG_FILE.has(client.id)) return '该客户端没有独立配置文件（在面板/设置界面内粘贴），配置路径未收录';
  if (EXEC_SELF_CONFIG.has(client.id)) return '该客户端的 configPath 指向本仓可执行文件本体，不是可合并的配置文件';
  // TOML 客户端（codex）自 2026-11-21 波7 起走段级 upsert 通道，不再按格式拒写
  if (client.snippet === 'yaml') return '该客户端配置格式是 YAML，本 CLI 只做 JSON/TOML 自动合并，请手动粘贴';
  // Crush 的配置是 crushrc（Bash 语法），JSON 旧格式官方已标 deprecated（2026-11-21 波8）
  if (client.id === 'crush') return '该客户端配置是 crushrc（Bash 语法的 mcp add 命令），本 CLI 只做 JSON/TOML 自动合并，请手动粘贴';
  return '该客户端配置形态不支持自动写入';
}

/**
 * token 缺失或仍是占位符形态（本 CLI 打印的 <YOUR_MCP_TOKEN>、文档示例的 <token> 这类
 * 照抄原样传进来的）。占位符 token 落盘 = 一条永远 401 的死配置且还报 written:true——
 * 比不写更糟，--write 一律拒写；打印模式不受影响（占位符本就供手动粘贴）。
 */
function tokenIsPlaceholder(token) {
  const value = String(token || '').trim();
  return !value || value.includes('YOUR_MCP_TOKEN') || (value.startsWith('<') && value.endsWith('>'));
}

/**
 * 取「可合并进配置文件的 JSON 片段」文本；null 表示该客户端不支持自动写入。
 * WYSIWYG：落盘内容与 install 打印的片段同源（configFor/jsonConfig），绝不另造一份形状。
 */
function jsonFragmentFor(client, url, token, surface) {
  if (client.snippet === 'json' || client.id === 'zcode') return configFor(client, url, token, surface);
  // claude-code 默认打印 `claude mcp add` 命令（官方推荐入口），但工程级 .mcp.json 文件同样
  // 是官方支持的配置（形状 mcpServers）——--write 落盘用文件形态。
  // copilot-cli 同判例（2026-11-21 波9）：打印官方 `copilot mcp add` 命令，用户级
  // ~/.copilot/mcp-config.json（顶层 mcpServers）同为官方文档化配置——--write 落盘用文件形态。
  // vscode 同理（2026-11-21 修正）：片段 {servers:{infrastructure:…}} 与 copilot-agent 同形，
  // 是可安全深度合并的 JSON——此前被 snippet!=='json' 一刀切误拒，属于拒写矛盾。
  if (client.id === 'claude-code' || client.id === 'vscode' || client.id === 'copilot-cli') return JSON.stringify(jsonConfig(client, url, token, surface), null, 2);
  return null;
}

function isPlainObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

/** 片段是「单键链」对象（mcpServers.infrastructure / mcp.servers.infrastructure），返回叶子键路径 */
function fragmentLeafPath(fragment) {
  const path = [];
  let node = fragment;
  while (isPlainObject(node) && Object.keys(node).length === 1) {
    const key = Object.keys(node)[0];
    path.push(key);
    node = node[key];
  }
  return path;
}

function pathExists(root, keys) {
  let node = root;
  for (const key of keys) {
    if (!isPlainObject(node) || !(key in node)) return false;
    node = node[key];
  }
  return true;
}

/** 深度 upsert：fragment 的对象层级逐层合入 root；要用对象覆盖现有非对象时拒绝（保护用户数据） */
function deepUpsert(root, fragment, label) {
  for (const [key, value] of Object.entries(fragment)) {
    if (isPlainObject(value)) {
      if (root[key] === undefined) root[key] = {};
      else if (!isPlainObject(root[key])) {
        throw new Error(`拒绝写入：现有 ${label}${key} 不是对象（是 ${Array.isArray(root[key]) ? '数组' : typeof root[key]}），自动合并会覆盖它；请先手动处理该键再重试`);
      }
      deepUpsert(root[key], value, `${label}${key}.`);
    } else {
      root[key] = value;
    }
  }
}

function backupTimestamp() {
  const now = new Date();
  const pad = (value) => String(value).padStart(2, '0');
  return `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`;
}

/**
 * install --write 主逻辑。返回 { written:true, …报告 }；不支持自动写入时返回
 * { written:false, reason }；文件损坏/形状可疑时直接抛错——原文件一字节不动，绝不猜测修复。
 */
function writeInstall(client, url, token, surface) {
  // TOML 客户端（codex）走段级 upsert 通道，与 JSON 深度合并并列（2026-11-21 波7 K11）
  if (client.snippet === 'toml') return writeTomlInstall(client, url, token, surface);
  const fragmentText = jsonFragmentFor(client, url, token, surface);
  if (fragmentText === null || NO_CONFIG_FILE.has(client.id) || EXEC_SELF_CONFIG.has(client.id)) {
    return { written: false, client: client.id, configPath: client.configPath, reason: refusalReason(client) };
  }
  // P2（2026-11-21）：客户端可写但 token 缺失/占位符 → 拒写走诚实拒绝通道（非零退出、
  // 原文件不动、仍附可粘贴片段）。放在格式拒写之后：永远写不进的客户端先报格式原因。
  if (tokenIsPlaceholder(token)) {
    return { written: false, client: client.id, configPath: client.configPath, reason: '未设置 INFRA_MCP_TOKEN，拒绝落盘占位符（会写成永远 401 的死配置）；请 export INFRA_MCP_TOKEN 后重试，或用 --print 手动粘贴' };
  }
  const configPath = client.configPath;
  const existed = existsSync(configPath);
  let originalText = null;
  let originalBytes = null;
  if (existed) {
    originalBytes = readFileSync(configPath);
    originalText = originalBytes.toString('utf8');
    // UTF-8 BOM 是编码装饰不是内容：剥掉只为解析，备份仍存原字节
    if (originalText.charCodeAt(0) === 0xfeff) originalText = originalText.slice(1);
  }
  let root = {};
  if (existed) {
    try {
      root = JSON.parse(originalText);
    } catch (error) {
      throw new Error(`拒绝写入：${configPath} 不是合法 JSON（${error.message}）。本 CLI 不猜测修复——建议先复制一份手动备份（如 ${configPath}.bak），用编辑器修复后再重试`);
    }
    if (!isPlainObject(root)) {
      throw new Error(`拒绝写入：${configPath} 顶层不是 JSON 对象（是 ${Array.isArray(root) ? '数组' : typeof root}），请手动处理`);
    }
  }
  const fragment = JSON.parse(fragmentText); // 片段由本 CLI 生成，必然合法；解析失败即本仓 bug
  const leaf = fragmentLeafPath(fragment);
  if (leaf.length < 2) throw new Error(`内部错误：${client.id} 片段形状无法定位服务器键（${JSON.stringify(leaf)}）`);
  const action = pathExists(root, leaf) ? 'updated' : 'added';
  deepUpsert(root, fragment, '');
  let backup = null;
  if (existed) {
    // 同一秒内重复 --write 会撞名：撞名时追加序号，绝不覆盖已有备份
    const stamp = backupTimestamp();
    backup = `${configPath}.bak-${stamp}`;
    for (let i = 2; existsSync(backup); i += 1) backup = `${configPath}.bak-${stamp}-${i}`;
    writeFileSync(backup, originalBytes);
  }
  mkdirSync(dirname(configPath), { recursive: true });
  writeFileSync(configPath, `${JSON.stringify(root, null, 2)}\n`);
  return { written: true, client: client.id, path: configPath, key: leaf.join('.'), action, created: !existed, backup };
}

// ═══ 2026-11-21 波7 K11：codex（TOML）段级 upsert——与 JSON 深度合并并列的落盘通道 ═══
// codex 官方形态是 ~/.codex/config.toml 的 [mcp_servers.<name>] 段 + command/args/env 键。
// 零依赖不做完整 TOML 解析：只做「段」级文本手术——定位 [mcp_servers.infrastructure] 主头，
// 整段替换为本 CLI 生成的段（与 install 打印片段同源，WYSIWYG），段外字节一字不动。

/** 文本里是否存在 [sectionName] 主头行（顶格、行首无缩进才是有效 TOML 表头） */
function tomlSectionExists(text, sectionName) {
  return String(text || '').split('\n').some((line) => line.startsWith(`[${sectionName}]`));
}

/**
 * TOML 段级 upsert：把 sectionBody 作为 [sectionName] 段合并进 text，返回新文本。
 * 段 = 从 [sectionName] 主头行首到下一个「其他表」的顶格头行首或文件尾
 * （[sectionName.*] 子表头是本段的延续，整段替换一并吃掉——旧段废弃键不残留）；
 * 段不存在则文件尾追加（前保换行、空一行与既有内容分隔）。
 * fail-closed：文本扫描无法安全定位段头的形态一律抛错（调用方保持原文件一字节不动）——
 * 多行字符串会吞掉其后任意行（段头看似顶格也可能在字符串内）、重复主头、段外孤儿子表头。
 */
function upsertTomlSection(text, sectionName, sectionBody) {
  const source = String(text || '');
  // 粗检：'''/""" 在场时无法证明任何段头在字符串外——宁误拒不误写，一律按无法定位拒写
  if (source.includes("'''") || source.includes('"""')) {
    throw new Error('文件含多行字符串定界符（\'\'\' 或 \"\"\"），段头可能被吞进字符串内');
  }
  const lines = source.split('\n'); // CRLF 的 \r 留在行尾，不影响行首前缀匹配
  const rowStarts = [];
  let offset = 0;
  for (const line of lines) {
    rowStarts.push(offset);
    offset += line.length + 1; // +1 = 被 split 吃掉的 \n
  }
  const isHeaderLine = (line) => line.startsWith('[');
  const isMainHeader = (line) => line.startsWith(`[${sectionName}]`); // 含 ] 才不误吞 [name2]
  const isChildHeader = (line) => line.startsWith(`[${sectionName}.`);
  const mainStarts = [];
  const childStarts = [];
  lines.forEach((line, index) => {
    if (!isHeaderLine(line)) return;
    if (isMainHeader(line)) mainStarts.push(rowStarts[index]);
    else if (isChildHeader(line)) childStarts.push(rowStarts[index]);
  });
  if (mainStarts.length > 1) throw new Error(`存在 ${mainStarts.length} 个 [${sectionName}] 段头，TOML 不允许重复定义表`);
  if (mainStarts.length === 0) {
    if (childStarts.length > 0) {
      // TOML 允许只有 [a.b] 子表而没有 [a] 主头：此时追加新段必然与既有子表重复定义
      throw new Error(`只有 [${sectionName}.…] 子表头而没有 [${sectionName}] 主头，追加会造成子表重复定义`);
    }
    const base = source === '' || source.endsWith('\n') ? source : `${source}\n`;
    return base === '' ? `${sectionBody}\n` : `${base}\n${sectionBody}\n`;
  }
  const mainStart = mainStarts[0];
  // 段尾 = 主头之后第一个「其他表」顶格头行首或文件尾（infrastructure 子表头是段内延续，不算段尾）
  let sectionEnd = source.length;
  for (let index = 0; index < lines.length; index += 1) {
    const line = lines[index];
    if (rowStarts[index] <= mainStart || !isHeaderLine(line)) continue;
    if (isMainHeader(line) || isChildHeader(line)) continue; // 重复主头已在上面拦截，这里只剩段内子表头
    sectionEnd = rowStarts[index];
    break;
  }
  // 段外（其他表之后）还有 infrastructure 子表头：整段替换后与新生成段重复定义，拒写
  if (childStarts.some((pos) => pos >= sectionEnd)) {
    throw new Error(`[${sectionName}.…] 子表头出现在 [${sectionName}] 段之外，整段替换会造成子表重复定义`);
  }
  // 整段替换：slice 拼接保证段外字节一字不动（用户其余配置与注释原样保留）
  return `${source.slice(0, mainStart)}${sectionBody}\n${source.slice(sectionEnd)}`;
}

/**
 * TOML 客户端的 --write 主逻辑，语义与 JSON 通道对齐：无 token/占位符 token 拒写、
 * 备份 .bak-<时间戳>（同秒加序号）、BOM 剥离、无法安全定位段的形态抛错拒写
 * （原文件一字节不动、非零退出）。落盘段与 install 打印的 toml 片段同源（configFor）。
 */
function writeTomlInstall(client, url, token, surface) {
  if (NO_CONFIG_FILE.has(client.id) || EXEC_SELF_CONFIG.has(client.id)) {
    return { written: false, client: client.id, configPath: client.configPath, reason: refusalReason(client) };
  }
  // 与 JSON 通道同一条纪律：占位符 token 落盘 = 永远 401 的死配置，拒写（打印模式不受影响）
  if (tokenIsPlaceholder(token)) {
    return { written: false, client: client.id, configPath: client.configPath, reason: '未设置 INFRA_MCP_TOKEN，拒绝落盘占位符（会写成永远 401 的死配置）；请 export INFRA_MCP_TOKEN 后重试，或用 --print 手动粘贴' };
  }
  const configPath = client.configPath;
  const sectionName = 'mcp_servers.infrastructure';
  const existed = existsSync(configPath);
  let originalText = '';
  let originalBytes = null;
  if (existed) {
    originalBytes = readFileSync(configPath);
    originalText = originalBytes.toString('utf8');
    // UTF-8 BOM 是编码装饰不是内容：剥掉只为合并，备份仍存原字节（与 JSON 通道同款）
    if (originalText.charCodeAt(0) === 0xfeff) originalText = originalText.slice(1);
  }
  const sectionBody = configFor(client, url, token, surface);
  let newText;
  try {
    newText = upsertTomlSection(originalText, sectionName, sectionBody);
  } catch (error) {
    throw new Error(`拒绝写入：${configPath} 无法安全定位 [${sectionName}] 段（${error.message}）。本 CLI 不猜测修复——建议先复制一份手动备份（如 ${configPath}.bak），处理后再重试`);
  }
  const action = tomlSectionExists(originalText, sectionName) ? 'updated' : 'added';
  let backup = null;
  if (existed) {
    // 同一秒内重复 --write 会撞名：撞名时追加序号，绝不覆盖已有备份（与 JSON 通道同款）
    const stamp = backupTimestamp();
    backup = `${configPath}.bak-${stamp}`;
    for (let i = 2; existsSync(backup); i += 1) backup = `${configPath}.bak-${stamp}-${i}`;
    writeFileSync(backup, originalBytes);
  }
  mkdirSync(dirname(configPath), { recursive: true });
  writeFileSync(configPath, newText);
  return { written: true, client: client.id, path: configPath, key: sectionName, action, created: !existed, backup };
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
    // 只回显 infra_mcp_ 前缀（10 字符）：多带 4 位密钥字符即部分密钥泄漏——
    // probe 输出常被粘贴到 issue/聊天里，前缀本身已足够确认「用的哪把 key」。
    // 兵蚁 P2-2 修：token 无 infra_mcp_ 前缀时（宿主自定 token 形态），前 10 字符
    // 就是密钥本体——此时整个回显 ***（不为无前缀形态开泄漏面）。
    keyPrefix: args.token
      ? (args.token.startsWith('infra_mcp_') ? 'infra_mcp_…' : '***')
      : null,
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
  return '用法：infra-mcp <list|detect|probe|install|config|call> [--client ID] [--url URL] [--token TOKEN] [--json]\n'
    + '      infra-mcp install [client] [--write|--print] [--surface compact|full]  # 默认/--print 只打印片段；--write 合并写入配置文件（先备份 .bak-<时间戳>，不整文件覆盖）\n'
    + '      # --surface 仅 install/config 消费（给 endpoint 加 ?surface=compact）；probe 不读该选项、call 独立解析报未知选项（2026-11-22 波14 对齐：usage 不再宣称全局）\n'
    + '      infra-mcp call <url> <tool> <action> [--arg k=v ...] [--token TOKEN] [--json]';
}

const args = parseArgs(process.argv.slice(2));
try {
  if (args.command === 'list') {
    print({ clients: CLIENTS }, args.json);
  } else if (args.command === 'detect') {
    if (args.json) print({ clients: detect() }, true);
    else console.log(detectTable(detect()));
  } else if (args.command === 'install' || args.command === 'config') {
    const client = clientById(args.client);
    const snippet = configFor(client, args.url, args.token, args.surface);
    if (!args.write) {
      // 安全默认：只打印片段，绝不动文件（--print 显式回到此模式）
      print({ client: client.id, url: endpoint(args.url, args.surface), config: snippet }, args.json);
    } else {
      const result = writeInstall(client, args.url, args.token, args.surface);
      if (result.written) print(result, args.json);
      else {
        // 诚实拒绝：片段仍给全供手动粘贴；退出码非零——脚本必须能判定「没写进去」
        print({ ...result, config: snippet }, args.json);
        process.exitCode = 1;
      }
    }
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
