// **示例宿主端到端验证**（2026-11-14）
//
// 回答一个问题：**接入方照着 README 做，能不能真的跑起来？**
//
// 为什么需要：`infrastructure-demo-host` 是唯一完整示例。此前它有个致命缺陷——
// pom 里**没有 `<build>` 段**，`spring-boot-maven-plugin` 没绑定，打出来的 jar
// 只有 5KB、BOOT-INF 为 0。README 写着「可独立运行」，而 `java -jar` 根本起不来。
//
// 更糟的是：**所有现存测试都发现不了**。因为 `mvn test` 走的是 Spring 上下文加载，
// 不经过 repackage；编译通过、测试通过、构建也通过。
//
// 本脚本做的是真实链路：package → **java -jar** → 等启动 → 打三个端点 → 断言 200。
// 任何一步失败都意味着「照着 README 做跑不起来」。
//
// 用法：node scripts/verify-demo-host.mjs [--port 18080] [--keep]
import { spawn } from 'node:child_process';
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const DEMO = join(HERE, '..', '..', '..', 'infrastructure-demo-host');
const portArg = process.argv.indexOf('--port');
const PORT = portArg > 0 ? Number(process.argv[portArg + 1]) : 18080;
const keep = process.argv.includes('--keep');

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

// ── 1) 打包 ───────────────────────────────────────────────────────────────
console.log('\n=== 1) 打包 demo host ===');
// ⚠ 必须收集 stdout/stderr 并在失败时打印（2026-11-14 CI 实测踩到）：
// 第一版用 stdio: 'pipe' 却不读流，失败时只能看到 `exit=1`，
// **错误信息全部丢了**——排查时只能靠猜。管道流必须有消费者。
const pkg = spawn(process.platform === 'win32' ? 'mvn.cmd' : 'mvn',
  ['-B', 'clean', 'package', '-DskipTests'],
  { cwd: DEMO, shell: process.platform === 'win32', stdio: ['ignore', 'pipe', 'pipe'] });
const pkgOut = [];
pkg.stdout.on('data', (chunk) => pkgOut.push(String(chunk)));
pkg.stderr.on('data', (chunk) => pkgOut.push(String(chunk)));
await new Promise((resolve) => pkg.on('close', resolve));
record('mvn package 成功', pkg.exitCode === 0, `exit=${pkg.exitCode}`);
if (pkg.exitCode !== 0) {
  const text = pkgOut.join('');
  // 只打关键行，避免把整个 maven 日志倒出来
  const key = text.split('\n').filter((l) => /ERROR|BUILD FAILURE|Could not resolve|Non-resolvable|Cannot access/.test(l));
  console.log('  —— 打包失败关键日志 ——');
  console.log((key.length ? key : text.split('\n').slice(-25)).slice(-25).map((l) => '    ' + l).join('\n'));
  console.log('  打包失败，后续无法继续');
  process.exit(1);
}

// ── 2) 断言产物是可执行 fat jar ───────────────────────────────────────────
console.log('\n=== 2) 产物必须是可执行 fat jar ===');
const target = join(DEMO, 'target');
const jar = readdirSync(target)
  .filter((f) => f.endsWith('.jar') && !f.includes('original') && !f.includes('sources'))
  .map((f) => join(target, f))
  .sort((a, b) => statSync(b).mtimeMs - statSync(a).mtimeMs)[0];
record('找到产物 jar', !!jar, jar ? jar.split(/[\\/]/).pop() : '');
if (jar) {
  const sizeKb = Math.round(statSync(jar).size / 1024);
  // fat jar 含全部依赖，几十 MB；普通 jar 只有几 KB
  record('jar 体积像 fat jar（> 10MB）', sizeKb > 10 * 1024, `${sizeKb} KB`);
}

// ── 3) 真实启动 ───────────────────────────────────────────────────────────
console.log('\n=== 3) java -jar 真实启动 ===');
const out = [];
const server = spawn('java', ['-jar', jar, `--server.port=${PORT}`], { stdio: ['ignore', 'pipe', 'pipe'] });
server.stdout.on('data', (chunk) => out.push(String(chunk)));
server.stderr.on('data', (chunk) => out.push(String(chunk)));

let started = false;
for (let i = 0; i < 60; i += 1) {
  await sleep(1000);
  const text = out.join('');
  if (/Started DemoHostApplication/.test(text)) { started = true; break; }
  if (/APPLICATION FAILED TO START/.test(text)) break;
  if (server.exitCode !== null) break;
}
const logText = out.join('');
record('Spring 上下文启动（Started DemoHostApplication）', started);
if (!started) {
  console.log('  —— 启动日志尾部 ——');
  console.log(logText.split('\n').slice(-15).map((l) => '    ' + l).join('\n'));
  server.kill('SIGKILL');
  process.exit(1);
}

// ── 4) 三端点冒烟 ─────────────────────────────────────────────────────────
console.log('\n=== 4) 三端点冒烟 ===');
const ENDPOINTS = [
  ['控制台静态页', `/infrastructure-console/index.html`],
  ['infrastructure API', `/api/infrastructure/session`],
  ['MCP 发现端点', `/mcp`],
];
for (const [label, path] of ENDPOINTS) {
  try {
    const res = await fetch(`http://127.0.0.1:${PORT}${path}`, { signal: AbortSignal.timeout(10_000) });
    record(`${label}（${path}）`, res.status === 200, `HTTP ${res.status}`);
  } catch (error) {
    record(`${label}（${path}）`, false, error.message);
  }
}

// ── 收尾 ──────────────────────────────────────────────────────────────────
if (keep) {
  console.log(`\n  进程保留在 PID ${server.pid}（--keep）`);
} else {
  server.kill('SIGKILL');
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
}
console.log(
  `\n  ${failed.length === 0
    ? '✓ 接入方照着 README 做能跑起来'
    : '✗ 示例宿主不可用——它是新用户的第一站，不能坏'}`,
);
process.exit(failed.length ? 1 : 0);
