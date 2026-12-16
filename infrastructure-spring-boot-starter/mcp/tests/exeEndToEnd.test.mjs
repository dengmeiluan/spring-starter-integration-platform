// **单文件 EXE 对真实 MCP 端点的端到端验证**（2026-11-24）。
//
// <p>为什么需要它：`build-exe.mjs --verify` 的冒烟只发一条 initialize，且**没有服务端**，
// 得到的 `BRIDGE_ERROR: fetch failed` 只能证明「桥能把错误包成 JSON-RPC 回写」——
// 证明不了用户真正要做的事：**Windows 双击一个 exe，客户端就能连上真实 MCP 服务**。
// 本测试起一个本地 streamable-HTTP MCP 端点（SSE 与 JSON 两种响应各一例），
// 再用构建产物 `infra-mcp.exe` 走 stdio 说协议，验四件事：
//   ① initialize / tools/list 能穿透到服务端并回写结果；
//   ② 桥按 env 注入 `Authorization: Bearer <token>`（凭据不进二进制）；
//   ③ 服务端回 SSE（`data:` 行）时桥能抽最后一条 data；
//   ④ 一个慢请求在飞时，另一个请求不被堵塞（v3.3 并发转发）。
//
// 运行：node --test tests/exeEndToEnd.test.mjs（要求先 npm run build:exe）
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { createServer } from 'node:http';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const EXE = join(HERE, '..', 'build', process.platform === 'win32' ? 'infra-mcp.exe' : 'infra-mcp');

const TOKEN = 'smoke-token-0123456789';
const seenAuth = [];
let slowMode = false;

const server = createServer((req, res) => {
  const chunks = [];
  req.on('data', (chunk) => chunks.push(chunk));
  req.on('end', async () => {
    seenAuth.push(req.headers.authorization || '');
    const body = JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}');
    if (body.id === undefined) {
      res.writeHead(202);
      res.end();
      return;
    }
    if (slowMode && body.method === 'tools/call') {
      await new Promise((resolve) => setTimeout(resolve, 1200));
    }
    let payload;
    if (body.method === 'initialize') {
      payload = {
        jsonrpc: '2.0', id: body.id,
        result: {
          protocolVersion: '2025-06-18',
          capabilities: { tools: {} },
          serverInfo: { name: 'e2e-mock', version: '9.9.9' },
        },
      };
    } else if (body.method === 'tools/list') {
      payload = {
        jsonrpc: '2.0', id: body.id,
        result: { tools: [{ name: 'infra_connections', inputSchema: { type: 'object' } }] },
      };
    } else if (body.method === 'ping') {
      payload = { jsonrpc: '2.0', id: body.id, result: {} };
    } else {
      payload = { jsonrpc: '2.0', id: body.id, result: { content: [{ type: 'text', text: 'ok' }] } };
    }
    // tools/list 走 SSE，其余走普通 JSON —— 两种响应形态都要被桥正确抽取
    if (body.method === 'tools/list') {
      res.writeHead(200, { 'content-type': 'text/event-stream' });
      res.end(`event: message\ndata: ${JSON.stringify(payload)}\n\n`);
      return;
    }
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify(payload));
  });
});

await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const PORT = server.address().port;

function startExe() {
  const child = spawn(EXE, [], {
    env: {
      ...process.env,
      INFRA_MCP_URL: `http://127.0.0.1:${PORT}/mcp`,
      INFRA_MCP_TOKEN: TOKEN,
    },
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  let buffer = '';
  const pending = new Map();
  child.stdout.on('data', (data) => {
    buffer += data.toString('utf8');
    let index;
    while ((index = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, index).trim();
      buffer = buffer.slice(index + 1);
      if (!line) continue;
      try {
        const message = JSON.parse(line);
        const resolve = pending.get(message.id);
        if (resolve) { pending.delete(message.id); resolve(message); }
      } catch {
        /* 非 JSON 行忽略 */
      }
    }
  });
  let seq = 0;
  const call = (method, params) => new Promise((resolve) => {
    const id = ++seq;
    pending.set(id, resolve);
    child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', id, method, params })}\n`);
    setTimeout(() => resolve({ timeout: true, id, method }), 20_000);
  });
  return { child, call };
}

test('EXE 端到端：穿透真实 MCP 端点 + 注入 Bearer + 抽取 SSE + 并发不堵塞', async (t) => {
  if (!existsSync(EXE)) {
    t.skip(`未找到构建产物 ${EXE}（先 npm run build:exe）`);
    return;
  }
  const { child, call } = startExe();
  try {
    const init = await call('initialize', {
      protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'e2e', version: '1' },
    });
    assert.equal(init.result?.serverInfo?.name, 'e2e-mock', 'initialize 必须穿透到服务端');
    assert.equal(init.result?.serverInfo?.version, '9.9.9');

    const list = await call('tools/list', {});
    assert.equal(list.result?.tools?.[0]?.name, 'infra_connections', 'SSE 响应必须被桥抽取');
    assert.ok(seenAuth.every((value) => value === `Bearer ${TOKEN}`),
      `每次转发都必须带 Bearer：${JSON.stringify(seenAuth)}`);

    // 并发：一个慢 tools/call 在飞时，ping 必须立刻回（不被排队堵住）
    slowMode = true;
    const slow = call('tools/call', { name: 'infra_connections', arguments: { action: 'list' } });
    const startedAt = Date.now();
    const ping = await call('ping', {});
    const pingMs = Date.now() - startedAt;
    assert.equal(ping.result !== undefined, true, '慢请求在飞时 ping 必须有响应');
    assert.ok(pingMs < 900, `ping 不应被慢请求堵住（实测 ${pingMs}ms）`);
    await slow;
    slowMode = false;
  } finally {
    child.kill();
  }
});

test.after(() => {
  server.close();
});
