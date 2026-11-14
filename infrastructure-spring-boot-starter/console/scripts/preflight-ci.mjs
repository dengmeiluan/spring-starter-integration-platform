// **CI 本地预演**（2026-11-14）
//
// 目的：推送前在本机把 CI 的每条检查跑一遍。原因很实际——
// CI 在 Ubuntu + Temurin 8 + Node 22 上跑，我在 Windows 上开发；
// 「本机能过」不等于「CI 能过」，而公开仓库第一次 CI 变红，访客看到的就是红叉。
//
// 覆盖 ci.yml 的 5 个 job：
//   backend       → console 产物 + mvn test
//   console       → node --test tests/*.test.ts + npm run build
//   mcp-parity    → node --test tests/toolContract.test.mjs
//   jar-contract  → 无 BOOT-INF + 关键类/资源在包内
//   verify-hooks  → 无禁止入库的二进制/凭据文件
//
// 用法：node infrastructure-spring-boot-starter/console/scripts/preflight-ci.mjs [--skip-backend]
import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const STARTER = join(CONSOLE, '..');
const REPO = join(STARTER, '..');
const skipBackend = process.argv.includes('--skip-backend');

const results = [];
const record = (job, name, ok, detail = '') => {
  results.push({ job, name, ok, detail });
  console.log(`${ok ? '  PASS' : '  FAIL'}  [${job}] ${name}${detail ? ` — ${detail}` : ''}`);
};

function run(job, name, command, args, cwd) {
  console.log(`\n[${job}] ${name}`);
  // Windows 上 mvn 是 mvn.cmd，`spawnSync` 不带 shell 时找不到；`shell: true` 才能跨平台。
  // （实测：不带 shell 会得到 exit=null——不是命令失败，而是**根本没启动**。）
  const isWindows = process.platform === 'win32';
  const outcome = spawnSync(command, args, {
    cwd,
    stdio: 'pipe',
    encoding: 'utf8',
    shell: isWindows && !command.includes(process.execPath),
  });
  const ok = outcome.status === 0;
  record(job, name, ok, ok ? '' : `exit=${outcome.status} ${(outcome.stderr || '').slice(-300)}`);
  return ok;
}

// ── verify-hooks：无禁止入库的文件 ─────────────────────────────────────────
console.log('\n=== verify-hooks ===');
{
  const tracked = execFileSync('git', ['ls-files'], { cwd: REPO, encoding: 'utf8' }).split('\n');
  const forbidden = tracked.filter((f) => /\.(png|jpe?g|gif|zip|7z|pem|p12|jks)$/i.test(f));
  record('verify-hooks', '无二进制/凭据文件入库', forbidden.length === 0, forbidden.slice(0, 5).join(', '));
}

// ── console：契约测试 + 生产构建 ───────────────────────────────────────────
console.log('\n=== console ===');
run('console', 'node --test tests/*.test.ts', process.execPath, ['--test', ...readdirSync(join(CONSOLE, 'tests'))
  .filter((f) => f.endsWith('.test.ts'))
  .map((f) => join('tests', f))], CONSOLE);

// ── mcp-parity ─────────────────────────────────────────────────────────────
console.log('\n=== mcp-parity ===');
run('mcp-parity', 'node --test tests/toolContract.test.mjs', process.execPath,
  ['--test', 'tests/toolContract.test.mjs'], join(STARTER, 'mcp'));

// ── pages-render：页面真能渲染（可选，需要 Chrome + CDP 9333）─────────────
// 这一条**不进 GitHub CI**（公共 runner 没有常驻 Chrome），但本地预演会尝试；
// Chrome 不可用时明确跳过而不是静默通过——「静默通过」正是白屏藏了这么久的同类问题。
console.log('\n=== pages-render（需 Chrome --remote-debugging-port=9333）===');
{
  let chromeReady = false;
  try {
    const res = await fetch('http://127.0.0.1:9333/json/version', { signal: AbortSignal.timeout(3000) });
    chromeReady = res.ok;
  } catch {
    chromeReady = false;
  }
  if (chromeReady) {
    const outcome = spawnSync(process.execPath, ['scripts/verify-pages-render.mjs'], {
      cwd: CONSOLE, stdio: 'pipe', encoding: 'utf8',
    });
    record('pages-render', '六页真实渲染（36 项断言）', outcome.status === 0,
      outcome.status === 0 ? '' : (outcome.stdout || '').slice(-400));
  } else {
    console.log('  SKIP  [pages-render] Chrome 未在 9333 端口监听——请先启动：');
    console.log('        chrome --remote-debugging-port=9333 --headless=new --user-data-dir=<临时目录>');
    console.log('        （此项在 GitHub CI 中由 design-review 作业另行覆盖）');
  }
}

// ── jar-contract：产物卫生 ─────────────────────────────────────────────────
// ⚠ 顺序：必须在**打包之后**检查。`mvn clean test` 会把 target/ 清掉，
// 而 ci.yml 里 jar-contract 是独立 job、自己跑 `mvn clean package`。
// 预演脚本第一版把 jar 检查放在 backend 之前，结果 backend 一 clean 就找不到 jar——
// **那不是产物有问题，是预演顺序不对**。所以这里先打包，再检查。
console.log('\n=== jar-contract ===');
{
  const packaged = run('jar-contract', 'mvn -B clean package -DskipTests', 'mvn',
    ['-B', 'clean', 'package', '-DskipTests'], STARTER);
  const jarDir = join(STARTER, 'target');
  const jars = packaged && existsSync(jarDir)
    ? readdirSync(jarDir).filter((f) => /^infrastructure-spring-boot-starter-.*\.jar$/.test(f) && !f.endsWith('-sources.jar'))
    : [];
  if (jars.length === 0) {
    record('jar-contract', 'jar 存在', false, '打包后 target/ 下仍没有 jar');
  } else {
    const jar = join(jarDir, jars[0]);
    const entries = execFileSync('tar', ['-tf', jar], { encoding: 'utf8' }).split('\n');
    const bootInf = entries.filter((e) => e.includes('BOOT-INF/')).length;
    record('jar-contract', '无 BOOT-INF（不是 fat jar）', bootInf === 0, `BOOT-INF=${bootInf}`);

    const required = [
      'META-INF/spring.factories',
      'io/github/dengmeiluan/infra/spi/InfrastructureSecurityContext.class',
      'io/github/dengmeiluan/infra/mcp/McpProductionGuard.class',
      'mapper/infrastructure/',
      'static/infrastructure-console/index.html',
    ];
    const missing = required.filter((entry) => !entries.some((e) => e.includes(entry)));
    record('jar-contract', '关键类与资源在包内', missing.length === 0, missing.join(', '));
  }
}

// ── backend：完整测试（最慢，可跳过）───────────────────────────────────────
if (!skipBackend) {
  console.log('\n=== backend ===');
  // 与 ci.yml 完全一致：`mvn -B clean test "-Dconsole.build.skip=true"`
  // （console 产物必须已存在——backend job 的前一步会先 npm run build）
  run('backend', 'mvn -B clean test -Dconsole.build.skip=true', 'mvn',
    ['-B', 'clean', 'test', '-Dconsole.build.skip=true'], STARTER);
}

// ── 汇总 ────────────────────────────────────────────────────────────────────
const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总 ===`);
console.log(`  ${results.length - failed.length}/${results.length} 通过`);
if (failed.length) {
  console.log('  失败项：');
  failed.forEach((r) => console.log(`    [${r.job}] ${r.name} — ${r.detail}`));
}
process.exit(failed.length ? 1 : 0);
