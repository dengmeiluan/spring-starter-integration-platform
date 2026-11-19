#!/usr/bin/env node
/**
 * 真机复验**整条链**：判断要不要重建 → 重建 → 起宿主 → 五道校验 → 收摊。
 *
 * <p>为什么要有它：这条链我在 2026-11-19 一天里手工跑了四遍，每遍 6 步、约 4 分钟，
 * 且有两次是因为「漏了一步」才重来（一次忘了 build、一次忘了停宿主）。
 * 手工重复的步骤迟早会漏，漏了的代价是**验了个旧东西**还以为是新的。
 *
 * <p>它做的事（每步都打印，不许静默）：
 * <ol>
 *   <li>`console:changed --since <ref>` 判断要不要重建（退出码 0=不变 / 2=已变）</li>
 *   <li>需要时：vite build → starter 的 mvn install → 宿主的 mvn package</li>
 *   <li>起宿主（`<host-dir>/scripts/boot_local.mjs`，带 MCP 两个开关）</li>
 *   <li>轮询等 console 静态资源就绪（不靠固定 sleep）</li>
 *   <li>`verify:host`（产物指纹 + 会话闸门）</li>
 *   <li>停宿主（按端口找 java 进程），`--keep-host` 可留</li>
 * </ol>
 *
 * <p>用法：
 * <pre>
 *   node scripts/verify-host-full.mjs --since 753795b7
 *   node scripts/verify-host-full.mjs --since HEAD~2 --host-dir D:/idea_project/quotehub`r`n *   node scripts/verify-host-full.mjs            # 省略 --since：读上次 PASS 记录
 *   node scripts/verify-host-full.mjs --since 753795b7 --skip-rebuild   # 强制用现有 jar
 * </pre>
 *
 * <p>前置：本机有 mvn、quotehub 的 boot_local.mjs；不在 Windows 也能跑（停止进程那段按端口）。
 */
import { execFileSync, spawn } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

const args = process.argv.slice(2);
const argOf = (name, fallback) => {
  const index = args.indexOf('--' + name);
  if (index < 0) return fallback;
  const next = args[index + 1];
  return next === undefined || next.startsWith('--') ? '' : next;
};

const repoRootForRecord = execFileSync('git', ['rev-parse', '--show-toplevel'], { encoding: 'utf8' }).trim();
let SINCE = argOf('since', '');
const HOST_DIR = argOf('host-dir', 'D:/idea_project/quotehub');
const HOST_PORT = Number(argOf('port', '7788'));
const CONTEXT = argOf('context', '/quotehub');
const FORCE_SKIP_REBUILD = args.includes('--skip-rebuild');
const KEEP_HOST = args.includes('--keep-host');

if (!SINCE) {
  // 没有 --since 时**不猜**：读上一次 PASS 留下的记录；连记录都没有就直接拒绝。
  //
  // 为什么不退回 HEAD：`console:changed --since HEAD` 永远输出「未变」（它比的是
  // SINCE..HEAD 之间的提交差异，HEAD..HEAD 当然是空），于是每次都会跳过重建——
  // 这正是本脚本要防的「以为没变其实变了」。宁可报错让人补一个参数，也不给静默降级。
  const recordPath = repoRootForRecord + '/.design-review/last-host-verify.json';
  if (existsSync(recordPath)) {
    const record = JSON.parse(readFileSync(recordPath, 'utf8'));
    SINCE = record.commit || '';
    console.log(`（未指定 --since，用上次 PASS 记录：${SINCE}，验于 ${record.at}）`);
  }
  if (!SINCE) {
    console.error('用法：node scripts/verify-host-full.mjs --since <上次复验的提交> [--host-dir …] [--port 7788] [--context /quotehub] [--skip-rebuild] [--keep-host]');
    console.error('（也可以先成功跑一次：之后它会自己记住那个提交，无参数即可复用）');
    process.exit(1);
  }
}

const repoRoot = execFileSync('git', ['rev-parse', '--show-toplevel'], { encoding: 'utf8' }).trim();
const starterDir = repoRoot + '/infrastructure-spring-boot-starter';
const consoleDir = starterDir + '/console';

const step = (title) => console.log(`\n── ${title} ────────────────────────────────`);
/**
 * 跑子进程。
 *
 * <p>**Windows 上 `mvn` 是 `mvn.cmd`**，`spawn('mvn', …)` 不带 shell 会 ENOENT
 * （不是「mvn 没装」，是 Node 不解析 `.cmd`）。所以这里统一用 `shell: true`，
 * 并把参数里含空格的用引号包住——`-Dconsole.build.skip=true` 这类在 PS5.1 里也常被吞。
 */
const run = (command, commandArgs, cwd) => {
  const quoted = commandArgs.map((arg) => (/\s/.test(arg) ? `"${arg}"` : arg));
  const line = [command, ...quoted].join(' ');
  const result = spawn(line, { cwd, stdio: 'inherit', shell: true });
  return new Promise((resolve) => result.on('exit', (code) => resolve(code ?? 1)));
};

// ① 要不要重建
step('判断是否需要重建');
let changedCode = 0;
try {
  changedCode = execFileSync(process.execPath, ['scripts/console-changed.mjs', '--since', SINCE], {
    cwd: consoleDir,
    encoding: 'utf8',
    stdio: 'inherit',
  }) === '' ? 0 : 0;
} catch (error) {
  // execFileSync 在非零退出码时抛错，status 就是脚本的退出码
  changedCode = typeof error.status === 'number' ? error.status : 1;
}
if (changedCode === 1) {
  console.error('\n[FAIL] console:changed 报错（ref 写错了？）');
  process.exit(1);
}
const gitSaysChanged = changedCode === 2;

// 2026-11-19：`console:changed` 看的是 **git**（源码有没有提交级改动），而
// `verify:deployed` 看的是**产物与源码的时间关系**。两者会打架：源码被 touch 过
// （内容没变、git 干净）时，前者说「不用重建」，后者却红「源码比产物新」——
// **链条自己拒绝重建，却让人去重建**，不自洽。
// 所以这里用同一个信号做「要不要重建」的判断，而不是等它变成红灯：
// 源码里最新的文件比现有产物新 → 就重建。重建后产物比源码新，判据自然绿。
const newestSourceMtime = (() => {
  let newest = 0;
  const walk = (dir) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name);
      if (entry.isDirectory()) { walk(full); continue; }
      if (!/\.(tsx?|css)$/.test(entry.name)) continue;
      newest = Math.max(newest, statSync(full).mtimeMs);
    }
  };
  try { walk(join(consoleDir, 'src')); } catch { /* 没有 src 就不判 */ }
  return newest;
})();
const distIndex = join(consoleDir, '..', 'src', 'main', 'resources', 'static', 'infrastructure-console', 'index.html');
const distMtime = (() => {
  try { return statSync(distIndex).mtimeMs; } catch { return 0; }
})();
const timeSaysChanged = newestSourceMtime > distMtime + 1000;
if (timeSaysChanged && !gitSaysChanged) {
  console.log('（git 说没变，但有源码比现有产物新——按「该重建」处理）');
}

const needRebuild = !FORCE_SKIP_REBUILD && (gitSaysChanged || timeSaysChanged);
if (FORCE_SKIP_REBUILD && (gitSaysChanged || timeSaysChanged)) {
  console.log('（--skip-rebuild：明知产物已变，仍用现有 jar 复验——结论只对旧产物成立）');
}

// ② 重建
if (needRebuild) {
  step('重建：console 产物');
  if (await run(process.execPath, ['node_modules/vite/bin/vite.js', 'build'], consoleDir) !== 0) {
    console.error('[FAIL] vite build 失败');
    process.exit(1);
  }
  step('重建：starter install');
  if (await run('mvn', ['-o', 'clean', 'install', '-Dconsole.build.skip=true', '-Dmaven.test.skip=true'], starterDir) !== 0) {
    console.error('[FAIL] starter install 失败');
    process.exit(1);
  }
  step('重建：宿主 package');
  if (await run('mvn', ['-o', 'clean', 'package', '-DskipTests'], HOST_DIR + '/backend') !== 0) {
    console.error('[FAIL] 宿主 package 失败');
    process.exit(1);
  }
} else {
  step('跳过重建');
  console.log('产物未变，直接用已有 jar。');
}

// ③ 起宿主（先确保旧实例已经停掉，否则新 jar 起不来）
step(`启动宿主（:${HOST_PORT}${CONTEXT}）`);
const killHost = async () => {
  try {
    const output = execFileSync('powershell', ['-NoProfile', '-Command',
      `Get-NetTCPConnection -State Listen -LocalPort ${HOST_PORT} -ErrorAction SilentlyContinue | ` +
      'Select-Object -ExpandProperty OwningProcess -Unique', ], { encoding: 'utf8' });
    for (const pid of output.split('\n').map((x) => x.trim()).filter(Boolean)) {
      execFileSync('powershell', ['-NoProfile', '-Command', `Stop-Process -Id ${pid} -Force`]);
      console.log(`  已停止占用 ${HOST_PORT} 的进程 ${pid}`);
    }
  } catch {
    // 没进程占用就是好事，不用管
  }
};
await killHost();

const bootScript = HOST_DIR + '/scripts/boot_local.mjs';
if (!existsSync(bootScript)) {
  console.error(`[FAIL] 找不到 ${bootScript}（用 --host-dir 指定宿主目录）`);
  process.exit(1);
}
const host = spawn(process.execPath, [
  bootScript, '--port', String(HOST_PORT), '--kill-after', '600', '--keep',
  '--set', 'QUOTEHUB_INFRA_ENABLED=true', '--set', 'QUOTEHUB_INFRA_MCP_ENABLED=true',
], { cwd: HOST_DIR, stdio: 'ignore', detached: false });

// ④ 轮询等就绪（不靠固定 sleep：慢机器上固定 sleep 会误判失败）
const consoleUrl = `http://127.0.0.1:${HOST_PORT}${CONTEXT}/infrastructure-console/index.html`;
let ready = false;
for (let i = 0; i < 90; i += 1) {
  try {
    const response = await fetch(consoleUrl);
    if (response.ok) { ready = true; break; }
  } catch {
    // 还没起来
  }
  await sleep(2000);
}
if (!ready) {
  console.error(`[FAIL] 宿主 180 秒内没有供出 ${consoleUrl}`);
  host.kill('SIGKILL');
  process.exit(1);
}
console.log(`  就绪：${consoleUrl}`);

// ⑤ 五道校验
step('真机校验');
let passed = false;
try {
  passed = await run(process.execPath, [
    'scripts/verify-host.mjs', '--base', `http://127.0.0.1:${HOST_PORT}${CONTEXT}`,
  ], consoleDir) === 0;
} finally {
  // ⑥ 收摊：无论成败都要停，否则下一次 build 会被占用端口/文件锁挡住
  if (!KEEP_HOST) {
    step('停止宿主');
    host.kill('SIGKILL');
    await killHost();
  } else {
    console.log('\n（--keep-host：宿主保留运行）');
  }
}

// 成功后把「这次验的是哪个提交」记下来：下次不带 --since 就直接用它。
// 只在**通过**时写——失败的那次不能成为「上次验过」的依据。
if (passed) {
  const recordDir = repoRootForRecord + '/.design-review';
  mkdirSync(recordDir, { recursive: true });
  const commit = execFileSync('git', ['rev-parse', '--short', 'HEAD'], { encoding: 'utf8' }).trim();
  writeFileSync(
    recordDir + '/last-host-verify.json',
    JSON.stringify({ commit, port: HOST_PORT, context: CONTEXT, at: new Date().toISOString() }, null, 2) + '\n',
    'utf8',
  );
  console.log(`已记录：.design-review/last-host-verify.json（${commit}）——下次可省略 --since`);
}

process.exit(passed ? 0 : 1);
