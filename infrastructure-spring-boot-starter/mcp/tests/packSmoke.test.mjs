import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import http from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

/**
 * 2026-11-22 npm 发布就绪冒烟（零依赖，node --test）。
 *
 * 背景：infrastructure-console-mcp 准备发 npm——客户端走
 * `npx -y infrastructure-console-mcp infra-mcp-stdio` 免 clone 仓接入 stdio 桥。
 * 本文件锁两条发布不变量：
 *  ① npm pack 产物面收敛：只含 files 白名单——tests/、verify-local-mcp.mjs 是仓内
 *    开发件，混进包是发布面泄漏（tests 会把 src/main/java 的相对路径假设带出仓）；
 *  ② tarball 装出来 bin 真能跑、桥协议帧真通——「pack 清单对」不等于「装得上、
 *    起得来」，这条链（pack → 空目录 install → .bin/infra-mcp-stdio → initialize +
 *    tools/list 帧往返）在发布前每回归一次，发布后才不会第一次在用户机器上炸。
 *
 * 端点不依赖 console 服务在线：本地起假端点（照 verify-local-mcp.mjs 的桥全链
 * 模式抽最小链），逐条断言 Authorization: Bearer 透传。
 */

const MCP_ROOT = fileURLToPath(new URL('..', import.meta.url));
const WIN = process.platform === 'win32';
const TOKEN = 'pack-smoke-token';

/** win32 上 npm 是 npm.cmd，不经 shell 直接 spawn 会 EINVAL——显式走 cmd /c（也避免
 *  shell:true+args 数组的 DEP0190；参数全部是本文件常量与受控临时路径，无注入面）。 */
function runNpm(args, options = {}) {
  if (!WIN) {
    return spawnSync('npm', args, {
      cwd: options.cwd || MCP_ROOT,
      encoding: 'utf8',
      timeout: options.timeout || 180000,
      env: { ...process.env, NO_COLOR: '1' },
    });
  }
  return spawnSync('cmd.exe', ['/c', 'npm.cmd', ...args.map((arg) => (/\s/.test(arg) ? `"${arg}"` : arg))], {
    cwd: options.cwd || MCP_ROOT,
    encoding: 'utf8',
    timeout: options.timeout || 180000,
    env: { ...process.env, NO_COLOR: '1' },
  });
}

/** 本地假端点：initialize/tools/list 各回一帧真 JSON-RPC result，通知回 202 空体；记录鉴权头。 */
function startFakeEndpoint() {
  const seen = { auth: [], methods: [] };
  const server = http.createServer((req, res) => {
    let body = '';
    req.on('data', (chunk) => { body += chunk; });
    req.on('end', () => {
      seen.auth.push(req.headers.authorization || '(无 Authorization)');
      let message = null;
      try { message = JSON.parse(body); } catch { /* 桥只发 JSON 行 */ }
      const isNotification = !message || message.id === undefined || message.id === null;
      if (isNotification) {
        res.writeHead(202); // streamable-HTTP 通知语义：202 空体，桥不回写
        res.end();
        return;
      }
      seen.methods.push(message.method);
      let result = null;
      if (message.method === 'initialize') {
        result = { protocolVersion: '2024-11-05', capabilities: { tools: {} }, serverInfo: { name: 'pack-smoke-fake', version: '1.0.0' } };
      } else if (message.method === 'tools/list') {
        result = { tools: [{ name: 'infra_connections', description: 'pack-smoke 假工具' }] };
      } else {
        res.writeHead(200, { 'content-type': 'application/json' });
        res.end(JSON.stringify({ jsonrpc: '2.0', id: message.id, error: { code: -32601, message: `pack-smoke: ${message.method} 不在假端点` } }) + '\n');
        return;
      }
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ jsonrpc: '2.0', id: message.id, result }) + '\n');
    });
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port, seen })));
}

/** 经 bin 跑 stdio 桥全链（照 verify-local-mcp.mjs 的 bridgeRoundTrip 抽最小链），15s 超时。 */
function bridgeRoundTrip(binLink, url) {
  return new Promise((resolve) => {
    const child = WIN
      ? spawn('cmd.exe', ['/c', binLink], {
        stdio: ['pipe', 'pipe', 'pipe'],
        env: { ...process.env, INFRA_MCP_URL: url, INFRA_MCP_TOKEN: TOKEN },
      })
      : spawn(binLink, {
        stdio: ['pipe', 'pipe', 'pipe'],
        env: { ...process.env, INFRA_MCP_URL: url, INFRA_MCP_TOKEN: TOKEN },
      });
    const pending = new Map();
    let buffer = '';
    let stderrTail = '';
    let settled = false;
    const finish = (value) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      child.stdin.end();
      child.kill();
      resolve(value);
    };
    const timer = setTimeout(() => finish({ error: `15s 超时（stderr 尾部：${stderrTail.slice(-160) || '无'}）` }), 15000);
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
      const init = await ask({
        jsonrpc: '2.0', id: 1, method: 'initialize',
        params: { protocolVersion: '2024-11-05', capabilities: {}, clientInfo: { name: 'pack-smoke', version: '1.0.0' } },
      });
      send({ jsonrpc: '2.0', method: 'notifications/initialized' });
      const tools = await ask({ jsonrpc: '2.0', id: 2, method: 'tools/list', params: {} });
      finish({ init, tools });
    })().catch((error) => finish({ error: error.message }));
  });
}

test('发布面契约：无 private、bin 双入口在、pack 产物只含白名单文件', () => {
  const manifest = JSON.parse(readFileSync(join(MCP_ROOT, 'package.json'), 'utf8'));
  assert.equal(manifest.private, undefined, 'private:true 会被 npm publish 直接拒绝——发布包不得带');
  assert.deepEqual(Object.keys(manifest.bin).sort(), ['infra-mcp', 'infra-mcp-stdio'], 'bin 双入口漂移会断掉既有用户的 npx/链接');
  assert.equal(manifest.license, 'Apache-2.0', 'license 必须与仓库根 LICENSE 一致');

  const dry = runNpm(['pack', '--dry-run', '--json']);
  assert.equal(dry.status, 0, `npm pack --dry-run 失败：${(dry.stderr || '').slice(0, 300)}`);
  const files = JSON.parse(dry.stdout)[0].files.map((f) => f.path).sort();
  assert.deepEqual(
    files,
    ['README.md', 'callArgs.mjs', 'infra-mcp-cli.mjs', 'infra-mcp-stdio.mjs', 'package.json'],
    '产物清单与 files 白名单不符——多出的文件是发布面泄漏（tests/verify-local-mcp 不得进包），少了是包缺件',
  );
});

test('tarball 安装冒烟：npm install <tarball> 后 bin 可执行、桥协议帧通（本地假端点）', async () => {
  const work = mkdtempSync(join(tmpdir(), 'infra-mcp-pack-smoke-'));
  const installDir = join(work, 'install');
  const fake = await startFakeEndpoint();
  try {
    // 1) pack 出真 tarball 到临时目录（不在仓内留 .tgz）
    const packed = runNpm(['pack', '--json', '--pack-destination', work]);
    assert.equal(packed.status, 0, `npm pack 失败：${(packed.stderr || '').slice(0, 300)}`);
    const tarball = join(work, JSON.parse(packed.stdout)[0].filename);
    assert.ok(existsSync(tarball), `tarball 未落盘：${tarball}`);

    // 2) 宿主目录（最小 package.json——npm 11 对裸目录 install tarball 是 no-op
    //    「up to date」假成功）装 tarball：零依赖，本地安装不触网
    mkdirSync(installDir, { recursive: true });
    writeFileSync(join(installDir, 'package.json'), JSON.stringify({ name: 'pack-smoke-host', version: '0.0.0', private: true }));
    const installed = runNpm(['install', tarball, '--no-audit', '--no-fund', '--loglevel=error'], { cwd: installDir });
    assert.equal(installed.status, 0, `npm install tarball 失败：${(installed.stderr || '').slice(0, 300)}`);

    // 3) 包内容物与 bin 链接落位
    const pkgDir = join(installDir, 'node_modules', 'infrastructure-console-mcp');
    for (const file of ['infra-mcp-stdio.mjs', 'infra-mcp-cli.mjs', 'callArgs.mjs']) {
      assert.ok(existsSync(join(pkgDir, file)), `安装后的包内缺 ${file}——files 白名单漏了运行件`);
    }
    const binLink = WIN
      ? join(installDir, 'node_modules', '.bin', 'infra-mcp-stdio.cmd')
      : join(installDir, 'node_modules', '.bin', 'infra-mcp-stdio');
    assert.ok(existsSync(binLink), `.bin 下没有 infra-mcp-stdio${WIN ? '.cmd' : ''}——bin 入口没被 npm 链接`);

    // 4) 经 bin 跑桥全链：initialize + notifications/initialized + tools/list
    const round = await bridgeRoundTrip(binLink, `http://127.0.0.1:${fake.port}/mcp`);
    assert.ok(!round.error, `桥帧往返失败：${round.error}`);
    assert.ok(round.init?.result?.protocolVersion, `initialize 帧不通：${JSON.stringify(round.init)}`);
    assert.ok(Array.isArray(round.tools?.result?.tools) && round.tools.result.tools.length >= 1,
      `tools/list 帧不通：${JSON.stringify(round.tools)}`);

    // 5) 桥按约定透传 Authorization: Bearer（假端点逐条记录，含通知帧）
    assert.deepEqual(fake.seen.methods, ['initialize', 'tools/list'], '桥应恰好转发两请求一通知');
    assert.ok(fake.seen.auth.length >= 3, '假端点没收到预期数量的请求');
    for (const auth of fake.seen.auth) {
      assert.equal(auth, `Bearer ${TOKEN}`, `桥未透传 Authorization（实际 ${auth}）——客户端会拿到 401`);
    }
  } finally {
    fake.server.close();
    rmSync(work, { recursive: true, force: true });
  }
});
