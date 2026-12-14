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
import { CLIENTS as TEMPLATE_CLIENTS, generateClientConfig, resolveEndpointUrl } from './clientTemplates.mjs';

const BRIDGE_PATH = fileURLToPath(new URL('./infra-mcp-stdio.mjs', import.meta.url));
const CLI_PATH = fileURLToPath(new URL('./infra-mcp-cli.mjs', import.meta.url));
const DEFAULT_URL = process.env.INFRA_MCP_URL || 'http://127.0.0.1:5602/mcp';
const DEFAULT_TOKEN = process.env.INFRA_MCP_TOKEN || '';
const DEFAULT_AUTH_MODE = (process.env.INFRA_MCP_AUTH_MODE || 'bearer').toLowerCase();
const REQUEST_TIMEOUT_MS = 30_000;

function resolveClientConfigPath(id, defaultPath) {
  if (id === 'cursor') return join(homedir(), '.cursor', 'mcp.json');
  if (id === 'claude-code') return join(process.cwd(), '.mcp.json');
  if (id === 'claude-desktop') {
    return process.platform === 'win32'
      ? join(process.env.APPDATA || join(homedir(), 'AppData', 'Roaming'), 'Claude', 'claude_desktop_config.json')
      : join(homedir(), 'Library', 'Application Support', 'Claude', 'claude_desktop_config.json');
  }
  if (id === 'vscode') return join(process.cwd(), '.vscode', 'mcp.json');
  if (id === 'windsurf') return join(homedir(), '.codeium', 'windsurf', 'mcp_config.json');
  if (id === 'codex') return join(homedir(), '.codex', 'config.toml');
  if (id === 'deepseek-runtime') return join(process.cwd(), 'cordis.yml');
  if (id === 'opencode') return join(homedir(), '.config', 'opencode', 'opencode.json');
  if (id === 'trae') return join(process.cwd(), '.trae', 'mcp.json');
  if (id === 'codebuddy') return join(homedir(), '.codebuddy', '.mcp.json');
  if (id === 'qoder') return join(homedir(), '.qoder', 'settings.json');
  if (id === 'antigravity') return join(homedir(), '.gemini', 'config', 'mcp_config.json');
  if (id === 'gemini-cli') return join(homedir(), '.gemini', 'settings.json');
  if (id === 'cline') return join(homedir(), '.cline', 'data', 'settings', 'cline_mcp_settings.json');
  if (id === 'roo-code') return join(process.cwd(), '.roo', 'mcp.json');
  if (id === 'zed') return join(homedir(), '.config', 'zed', 'settings.json');
  if (id === 'goose') return join(homedir(), '.config', 'goose', 'config.yaml');
  if (id === 'copilot-agent') return join(process.cwd(), '.github', 'mcp.json');
  if (id === 'continue') return join(homedir(), '.continue', 'config.yaml');
  if (id === 'kilo-code') return join(homedir(), '.config', 'kilo', 'kilo.json');
  if (id === 'q-cli') return join(homedir(), '.aws', 'amazonq', 'mcp.json');
  if (id === 'crush') return join(homedir(), '.config', 'crush', 'crushrc');
  if (id === 'warp') return join(homedir(), '.warp', '.mcp.json');
  if (id === 'copilot-cli') return join(homedir(), '.copilot', 'mcp-config.json');
  if (id === 'amp') return join(homedir(), '.config', 'amp', 'settings.json');
  if (id === 'droid') return join(homedir(), '.factory', 'mcp.json');
  if (id === 'augment') return join(homedir(), '.augment', 'settings.json');
  if (id === 'zcode') return join(homedir(), '.zcode', 'cli', 'config.json');
  if (id === 'stdio-bridge') return BRIDGE_PATH;
  if (id === 'local-node') return CLI_PATH;
  return defaultPath;
}

const CLIENTS = TEMPLATE_CLIENTS.map((c) => ({
  id: c.id,
  name: c.name,
  kind: c.kind,
  configPath: resolveClientConfigPath(c.id, c.defaultPath),
  snippet: c.snippet,
  cli: c.cli,
}));

function parseArgs(argv) {
  const args = {
    command: argv[0] || 'help',
    json: false,
    surface: 'full',
    client: 'generic-http',
    url: DEFAULT_URL,
    token: DEFAULT_TOKEN,
    authMode: DEFAULT_AUTH_MODE === 'x-mcp-token' ? 'x-mcp-token' : 'bearer',
    write: false,
  };
  let positionalClient;
  for (let i = 1; i < argv.length; i += 1) {
    const value = argv[i];
    if (value === '--json') args.json = true;
    else if (value === '--write') args.write = true;
    else if (value === '--print') args.write = false;
    else if (value === '--client') args.client = argv[++i] || args.client;
    else if (value === '--url') args.url = argv[++i] || args.url;
    else if (value === '--token') args.token = argv[++i] || args.token;
    else if (value === '--auth-mode') args.authMode = argv[++i] || args.authMode;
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
  if (process.platform === 'win32') {
    const exts = String(process.env.PATHEXT || '.COM;.EXE;.BAT;.CMD;.PS1')
      .split(';')
      .map((e) => e.trim().toLowerCase())
      .filter(Boolean);
    const names = [command, ...exts.map((ext) => `${command}${ext}`)];
    const pathValue = process.env.PATH || process.env.Path || '';
    return String(pathValue)
      .split(delimiter)
      .filter(Boolean)
      .some((dir) => names.some((name) => existsSync(join(dir, name))));
  }
  return String(process.env.PATH || '').split(delimiter).filter(Boolean).some((dir) => existsSync(join(dir, command)));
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
  return resolveEndpointUrl(url, surface);
}

function generatedFor(client, url, token, surface, authMode = 'bearer') {
  return generateClientConfig({
    clientId: client.id,
    endpointUrl: url,
    token,
    authMode,
    nodePath: process.execPath,
    bridgePath: BRIDGE_PATH,
    cliPath: CLI_PATH,
    surface,
  });
}

function configFor(client, url, token, surface, authMode = 'bearer') {
  return generatedFor(client, url, token, surface, authMode).content;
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
function jsonFragmentFor(client, url, token, surface, authMode = 'bearer') {
  return generatedFor(client, url, token, surface, authMode).writableJsonFragment;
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
function writeInstall(client, url, token, surface, authMode = 'bearer') {
  if (client.snippet === 'toml') return writeTomlInstall(client, url, token, surface, authMode);
  const fragmentText = jsonFragmentFor(client, url, token, surface, authMode);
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
function writeTomlInstall(client, url, token, surface, authMode = 'bearer') {
  if (NO_CONFIG_FILE.has(client.id) || EXEC_SELF_CONFIG.has(client.id)) {
    return { written: false, client: client.id, configPath: client.configPath, reason: refusalReason(client) };
  }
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
    if (originalText.charCodeAt(0) === 0xfeff) originalText = originalText.slice(1);
  }
  const sectionBody = configFor(client, url, token, surface, authMode);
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

function headers(token, authMode = 'bearer') {
  const result = {
    'content-type': 'application/json',
    accept: 'application/json',
    'mcp-protocol-version': '2025-06-18',
  };
  if (token) {
    if (authMode === 'x-mcp-token') result['x-mcp-token'] = token;
    else result.authorization = `Bearer ${token}`;
  }
  return result;
}

async function request(url, token, method, payload, authMode = 'bearer') {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort('request-timeout'), REQUEST_TIMEOUT_MS);
  try {
    const response = await fetch(url, {
      method,
      headers: headers(token, authMode),
      signal: controller.signal,
      ...(payload === undefined ? {} : { body: JSON.stringify(payload) }),
    });
    const text = await response.text();
    const data = extractJson(text);
    return { response, text, data };
  } finally {
    clearTimeout(timer);
  }
}

async function probe(args) {
  const card = await request(args.url, args.token, 'GET', undefined, args.authMode);
  if (!card.response.ok || !card.data) throw new Error(`服务卡失败：HTTP ${card.response.status} ${card.text.slice(0, 200)}`);
  const init = await request(args.url, args.token, 'POST', { jsonrpc: '2.0', id: 1, method: 'initialize', params: { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'infra-mcp-cli', version: '2.0.0' } } }, args.authMode);
  const tools = await request(args.url, args.token, 'POST', { jsonrpc: '2.0', id: 2, method: 'tools/list', params: {} }, args.authMode);
  if (!init.response.ok || !init.data || init.data.error) throw new Error(`initialize 失败：${init.text.slice(0, 300)}`);
  if (!tools.response.ok || !tools.data || tools.data.error) throw new Error(`tools/list 失败：${tools.text.slice(0, 300)}`);
  return {
    ok: true,
    url: args.url,
    protocolVersion: card.data.protocolVersion || init.data.result?.protocolVersion || 'unknown',
    serverInfo: card.data.serverInfo || null,
    toolCount: Array.isArray(tools.data.result?.tools) ? tools.data.result.tools.length : 0,
    keyPrefix: args.token
      ? (args.token.startsWith('infra_mcp_') ? 'infra_mcp_…' : '***')
      : null,
    surface: card.data.surface || 'full',
  };
}

async function callTool(argv) {
  const parsed = parseCallArgv(argv);
  const payload = buildCallRequest(parsed.tool, parsed.arguments);
  const { response, text, data } = await request(parsed.url, parsed.token, 'POST', payload, parsed.authMode);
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
    const snippet = configFor(client, args.url, args.token, args.surface, args.authMode);
    if (!args.write) {
      print({ client: client.id, url: endpoint(args.url, args.surface), config: snippet }, args.json);
    } else {
      const result = writeInstall(client, args.url, args.token, args.surface, args.authMode);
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
