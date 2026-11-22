#!/usr/bin/env node
/**
 * 本地端到端自检（2026-11-21 波10 R188，零依赖）：install --write 落盘 → 读回校验 →
 * stdio 桥全链（initialize + tools/list 握手两帧 + tools/call infra_session 数据面一帧，
 * 2026-11-22 波14 W-A9 补数据面）→ 清理临时目录——一条命令回答
 * 「本机的 MCP 接入链路（CLI 写盘 + 桥 + 服务端）是不是真的通」。
 *
 * 隔离纪律：HOME/USERPROFILE/APPDATA 与 cwd 全部重定向到临时目录（波6 判例：zcode 等
 * HOME 重定向有效；.github/.roo 等项目级配置须连 cwd 重定向）——绝不触碰本机真实
 * 客户端配置。清理默认自动，--keep 留现场排障。
 *
 * 诚实纪律：无 token（INFRA_MCP_TOKEN 或 --token）直接退出非零并说明——绝不落盘
 * 占位符（一条永远 401 的死配置比不写更糟，CLI 侧同判例）；端点不可达时 probe 记
 * FAIL、桥全链记 SKIP 并如实打印，不粉饰成通过。任何 FAIL 退出码 1。
 *
 * 用法：node mcp/verify-local-mcp.mjs [--url URL] [--token TOKEN] [--keep]
 *   URL/token 缺省读 INFRA_MCP_URL / INFRA_MCP_TOKEN（与 infra-mcp-stdio.mjs 同约定）。
 */
import process from 'node:process';
import { spawn, spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = fileURLToPath(new URL('.', import.meta.url));
const CLI = join(HERE, 'infra-mcp-cli.mjs');
const BRIDGE = join(HERE, 'infra-mcp-stdio.mjs');

function parseArgv(argv) {
  const out = {
    url: process.env.INFRA_MCP_URL || 'http://127.0.0.1:5602/mcp',
    token: process.env.INFRA_MCP_TOKEN || '',
    keep: false,
    help: false,
  };
  for (let i = 0; i < argv.length; i += 1) {
    const value = argv[i];
    if (value === '--url') out.url = argv[++i] || out.url;
    else if (value === '--token') out.token = argv[++i] || out.token;
    else if (value === '--keep') out.keep = true;
    else if (value === '-h' || value === '--help') out.help = true;
  }
  return out;
}

function usage() {
  return '用法：node mcp/verify-local-mcp.mjs [--url URL] [--token TOKEN] [--keep]\n'
    + '  端到端自检：probe → install zcode --write（临时 HOME/cwd 隔离）→ 读回校验 → stdio 桥全链\n'
    + '  （握手 initialize + tools/list，数据面 tools/call infra_session）→ 清理\n'
    + '  URL/token 缺省读 INFRA_MCP_URL / INFRA_MCP_TOKEN；无 token 诚实退出非零（不落盘占位符）';
}

const marks = [];
function step(name, state, detail) {
  const mark = state === 'ok' ? '[ok]' : state === 'skip' ? '[SKIP]' : '[FAIL]';
  console.log(`${mark} ${name}${detail ? `：${detail}` : ''}`);
  marks.push(state);
}

/** 与 infra-mcp-cli.mjs 的 tokenIsPlaceholder 同判据：缺失 / <YOUR_MCP_TOKEN> / <token> 形态。 */
function tokenIsPlaceholder(token) {
  const value = String(token || '').trim();
  return !value || value.includes('YOUR_MCP_TOKEN') || (value.startsWith('<') && value.endsWith('>'));
}

async function probeEndpoint(url) {
  try {
    const response = await fetch(url, { headers: { accept: 'application/json, text/event-stream' }, signal: AbortSignal.timeout(5000) });
    // 2026-11-21 终审 P2：405/400 = 端点在但 GET 不受支持（Streamable HTTP 的 GET 面
    // 是可选的 SSE 流，不少实现/网关只开 POST 面）——probe 的职责是「端点是否活着」
    // 而非「GET 是否可用」；POST 面/桥全链两步仍会真验。降级 ok-with-note，不记 FAIL。
    if (response.status === 405 || response.status === 400) {
      return { ok: true, detail: `HTTP ${response.status}（端点在，GET 面不受支持——POST/桥全链仍真验）` };
    }
    if (!response.ok) return { ok: false, detail: `HTTP ${response.status}` };
    const text = await response.text();
    if (!text.trim()) return { ok: false, detail: '响应体为空' };
    return { ok: true, detail: `HTTP ${response.status}，服务卡 ${text.slice(0, 60).replace(/\s+/g, ' ')}…` };
  } catch (error) {
    const reason = error && (error.name === 'TimeoutError' || error.name === 'AbortError') ? '5s 超时' : error.message;
    return { ok: false, detail: `端点不可达（${reason}）——启动 console 服务后重跑可完成全链` };
  }
}

/**
 * 经 stdio 桥发 initialize + notifications/initialized + tools/list + tools/call
 * （infra_session，无参最轻——「认证即得」不依赖业务权限），返回三帧响应。
 * 桥逐行回写 JSON-RPC（infra-mcp-stdio.mjs 契约），按 id 配对；整体 15s 超时
 * （桥自身对服务端挂起保留 60s 超时合成 -32603 的形态，本脚本的 15s 会先到——
 * 超时路径把已收到的帧一并带回，握手/数据面各自如实判定，不因末帧无响应丢前两帧结论）。
 */
function bridgeRoundTrip(url, token) {
  return new Promise((resolve) => {
    const child = spawn(process.execPath, [BRIDGE], {
      env: { ...process.env, INFRA_MCP_URL: url, INFRA_MCP_TOKEN: token },
      stdio: ['pipe', 'pipe', 'pipe'],
    });
    const pending = new Map();
    let buffer = '';
    let stderrTail = '';
    let settled = false;
    let initFrame;
    let toolsFrame;
    const finish = (value) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      child.kill();
      resolve(value);
    };
    const timer = setTimeout(() => finish({ init: initFrame, tools: toolsFrame, error: `15s 超时（stderr 尾部：${stderrTail.slice(-160) || '无'}）` }), 15000);
    child.stderr.on('data', (chunk) => { stderrTail += chunk.toString('utf8'); });
    child.stdout.on('data', (chunk) => {
      buffer += chunk.toString('utf8');
      let index;
      while ((index = buffer.indexOf('\n')) >= 0) {
        const line = buffer.slice(0, index).trim();
        buffer = buffer.slice(index + 1);
        if (!line) continue;
        try {
          const message = JSON.parse(line);
          if (message.id !== undefined && pending.has(message.id)) {
            pending.get(message.id)(message);
            pending.delete(message.id);
          }
        } catch { /* 桥只回写 JSON 行；非 JSON 行忽略 */ }
      }
    });
    const send = (payload) => child.stdin.write(`${JSON.stringify(payload)}\n`);
    const ask = (payload) => new Promise((res) => { pending.set(payload.id, res); send(payload); });
    (async () => {
      initFrame = await ask({
        jsonrpc: '2.0', id: 1, method: 'initialize',
        params: { protocolVersion: '2024-11-05', capabilities: {}, clientInfo: { name: 'verify-local-mcp', version: '1.0.0' } },
      });
      send({ jsonrpc: '2.0', method: 'notifications/initialized' });
      toolsFrame = await ask({ jsonrpc: '2.0', id: 2, method: 'tools/list', params: {} });
      const call = await ask({ jsonrpc: '2.0', id: 3, method: 'tools/call', params: { name: 'infra_session', arguments: { action: 'session' } } });
      finish({ init: initFrame, tools: toolsFrame, call });
    })().catch((error) => finish({ init: initFrame, tools: toolsFrame, error: error.message }));
  });
}

const args = parseArgv(process.argv.slice(2));
if (args.help) {
  console.log(usage());
  process.exit(0);
}
if (tokenIsPlaceholder(args.token)) {
  console.error('verify-local-mcp: 未设置 token（INFRA_MCP_TOKEN 或 --token），拒绝继续——install --write 会拒绝落盘占位符，\n'
    + '  全链验证也必然 401。请先 export INFRA_MCP_TOKEN=<控制台生成的 key> 再重跑。');
  process.exit(2);
}

console.log(`verify-local-mcp：端点 ${args.url}`);

// ── 1. probe 端点可达 ──
const probed = await probeEndpoint(args.url);
step('probe 端点', probed.ok ? 'ok' : 'fail', probed.detail);

// ── 2. install zcode --write（HOME/cwd 双重定向到临时目录）──
const home = mkdtempSync(join(tmpdir(), 'verify-local-mcp-'));
const project = join(home, 'project');
mkdirSync(project, { recursive: true });
try {
  const installed = spawnSync(process.execPath, [CLI, 'install', 'zcode', '--write', '--json'], {
    encoding: 'utf8',
    cwd: project,
    env: {
      ...process.env,
      INFRA_MCP_URL: args.url,
      INFRA_MCP_TOKEN: args.token,
      HOME: home,
      USERPROFILE: home,
      APPDATA: join(home, 'AppData', 'Roaming'),
    },
  });
  let installOk = false;
  let installDetail = '';
  try {
    const report = JSON.parse(installed.stdout || '{}');
    installOk = installed.status === 0 && report.written === true;
    installDetail = installOk
      ? `${report.key}（${report.action}，隔离 HOME=${home}）`
      : `退出码 ${installed.status}：${report.reason || report.error || (installed.stderr || '').slice(0, 160)}`;
  } catch {
    installDetail = `输出不是 JSON：${(installed.stdout || installed.stderr || '').slice(0, 160)}`;
  }
  step('install zcode --write', installOk ? 'ok' : 'fail', installDetail);

  // ── 3. 读回校验配置落盘 ──
  if (installOk) {
    const configPath = join(home, '.zcode', 'cli', 'config.json');
    let readbackDetail = '';
    let readbackOk = false;
    try {
      const config = JSON.parse(readFileSync(configPath, 'utf8'));
      const entry = config?.mcp?.servers?.infrastructure;
      const absoluteCommand = typeof entry?.command === 'string'
        && (/^[a-zA-Z]:[\\/]/.test(entry.command) || entry.command.startsWith('/'));
      readbackOk = Boolean(
        entry
        && entry.command === process.execPath
        && Array.isArray(entry.args) && entry.args[0] === BRIDGE
        && entry.env?.INFRA_MCP_URL === args.url
        && entry.env?.INFRA_MCP_TOKEN === args.token
        && !JSON.stringify(config).includes('YOUR_MCP_TOKEN'),
      );
      readbackDetail = readbackOk
        ? 'command=本机 node 绝对路径、args=桥绝对路径、env 真实 URL/token 落盘、无占位符'
        : `形态不符（command=${entry?.command ?? '缺失'}，绝对路径口径=${absoluteCommand ? '是' : '否'}，token 落盘=${entry?.env?.INFRA_MCP_TOKEN === args.token ? '对' : '错'}）`;
    } catch (error) {
      readbackDetail = `读回失败：${error.message}`;
    }
    step('读回校验配置', readbackOk ? 'ok' : 'fail', readbackDetail);
  } else {
    step('读回校验配置', 'skip', 'install 未成功，无文件可校验');
  }

  // ── 4. stdio 桥全链（依赖端点在线）：握手（initialize + tools/list）与数据面（tools/call）──
  if (!probed.ok) {
    step('stdio 桥握手（initialize + tools/list）', 'skip', '端点不可达，桥帧必得 -32603/BRIDGE_ERROR，跳过（启动服务后重跑补全）');
    step('stdio 桥数据面（tools/call infra_session）', 'skip', '端点不可达，跳过（启动服务后重跑补全）');
  } else {
    const round = await bridgeRoundTrip(args.url, args.token);
    const initOk = round.init && !round.init.error && round.init.result?.protocolVersion;
    const toolsOk = round.tools && !round.tools.error && Array.isArray(round.tools.result?.tools);
    const frameText = (frame) => (frame === undefined || frame === null ? '未收到帧' : JSON.stringify(frame.error ?? frame));
    const handshakeDetail = round.error && !round.init
      ? round.error
      : `initialize ${initOk ? `ok（protocol ${round.init.result.protocolVersion}）` : frameText(round.init)}；tools/list ${toolsOk ? `ok（${round.tools.result.tools.length} 个工具）` : frameText(round.tools)}`;
    const handshakeOk = initOk && toolsOk;
    step('stdio 桥握手（initialize + tools/list）', handshakeOk ? 'ok' : 'fail', handshakeDetail);

    // 数据面一步（2026-11-22 波14 W-A9）：握手只证「协议 + 目录」可达，不证工具真执行——
    // tools/call infra_session（无参最轻，「认证即得」不依赖业务权限）补上这一环。失败两分法：
    //  ① 握手已通 + 服务端语义拒绝（JSON-RPC error 且非桥合成）＝口径正常——链路/鉴权/派发
    //     都活着，只是该 key 对此调用被策略拒（如 allowedTools 白名单），不算链路断，
    //     但也不算数据面验证通过（detail 如实写明）；
    //  ② 桥合成 -32603（HTTP 失败 / BRIDGE_TIMEOUT(60s) / BRIDGE_ERROR）或末帧无响应
    //     （15s 整体超时）＝链路断——握手之后的调用面中途断掉，记 FAIL。
    const bridgeSynthesized = (error) => typeof error?.message === 'string' && (/^HTTP \d+/.test(error.message) || error.message.startsWith('BRIDGE_'));
    const call = round.call;
    if (!handshakeOk) {
      step('stdio 桥数据面（tools/call infra_session）', 'skip', '握手未通过，数据面必同因失败（先修上一步）');
    } else if (round.error) {
      step('stdio 桥数据面（tools/call infra_session）', 'fail', `${round.error}——握手之后的调用帧无响应，链路断`);
    } else if (call && !call.error) {
      const note = call.result?.isError === true ? '（isError=true：链路通，工具执行本身报错，结果语义由调用方判读）' : '';
      const blocks = Array.isArray(call.result?.content) ? call.result.content.length : '?';
      step('stdio 桥数据面（tools/call infra_session）', 'ok', `ok（result 到手，content ${blocks} 块${note ? `）${note}` : ''}）——工具真执行，握手/目录/数据面全链通`);
    } else if (call && call.error && !bridgeSynthesized(call.error)) {
      step('stdio 桥数据面（tools/call infra_session）', 'ok', `服务端语义拒绝（code=${call.error.code}，${call.error.message}）——握手已通、链路与鉴权正常，拒绝是口径应答（如 key 白名单/权限），非链路断；数据面未验证通过，需带对应权限的 key 重跑`);
    } else {
      step('stdio 桥数据面（tools/call infra_session）', 'fail', `桥合成错误（code=${call?.error?.code}，${call?.error?.message}）——HTTP 层失败/超时，链路断`);
    }
  }
} finally {
  // ── 5. 清理临时目录 ──
  if (args.keep) {
    console.log(`[keep] 保留临时目录排障：${home}`);
  } else {
    rmSync(home, { recursive: true, force: true });
  }
}

const failed = marks.filter((state) => state === 'fail').length;
const skipped = marks.filter((state) => state === 'skip').length;
console.log(`小结：${marks.length - failed - skipped} 通过 / ${failed} 失败 / ${skipped} 跳过${failed ? '（存在失败，退出码 1）' : skipped ? '（跳过项启动服务后重跑补全）' : ''}`);
process.exitCode = failed ? 1 : 0;
