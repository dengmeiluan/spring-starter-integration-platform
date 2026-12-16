// **CI 本地预演**（2026-11-14）
//
// 目的：推送前在本机把 CI 的每条检查跑一遍。原因很实际——
// CI 在 Ubuntu + Temurin 8 + Node 22 上跑，我在 Windows 上开发；
// 「本机能过」不等于「CI 能过」，而公开仓库第一次 CI 变红，访客看到的就是红叉。
//
// 覆盖 ci.yml 的 5 个 job：
//   backend       → console 产物 + mvn test
//   console       → node --test tests/*.test.ts + npm run build
//   mcp-parity    → npm test（含 toolContract.test.mjs 等全部 54 项 MCP 契约与 CLI 测试）
//   mcp-exe       → mcp/build-exe.mjs --verify（单文件 EXE 构建 + stdio 冒烟）
//   jar-contract  → 无 BOOT-INF + 关键类/资源在包内
//   verify-hooks  → 无禁止入库的二进制/凭据文件
//
// 用法：node infrastructure-spring-boot-starter/console/scripts/preflight-ci.mjs [--skip-backend]
import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { previewBase } from './previewPort.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
// 用字符常量拼接换行（工具链会把反斜杠n折成真换行，已踩多次）
const NEWLINE = String.fromCharCode(10);
const CONSOLE = join(HERE, '..');
const STARTER = join(CONSOLE, '..');
const REPO = join(STARTER, '..');
const skipBackend = process.argv.includes('--skip-backend');
const npmBin = process.platform === 'win32' ? 'npm.cmd' : 'npm';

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
  const allowedShowcasePng = /^(docs\/screenshots|site\/assets)\/[^/]+\.png$/i;
  const forbidden = tracked.filter((f) => /\.(png|jpe?g|gif|zip|7z|pem|p12|jks)$/i.test(f) && !allowedShowcasePng.test(f));
  record('verify-hooks', '无二进制/凭据文件入库', forbidden.length === 0, forbidden.slice(0, 5).join(', '));
}

// ── console：契约测试 + 生产构建 ───────────────────────────────────────────
console.log('\n=== console ===');
// 与 ci.yml 完全一致：`npm test` → scripts/run-tests.mjs（两阶段：
// 只读测试并行、改写源码的测试独占串行）。不要在预演里另写一套参数——
// 预演的价值就在于「跑的是同一条命令」。
run('console', 'npm test', process.execPath, ['scripts/run-tests.mjs'], CONSOLE);

// ── mcp-parity ─────────────────────────────────────────────────────────────
console.log('\n=== mcp-parity ===');
run('mcp-parity', 'npm test', npmBin, ['test'], join(STARTER, 'mcp'));

// ── mcp-exe：单文件 EXE 构建 + stdio 冒烟（2026-11-23 v3.4）────────────────
// 与 ci.yml 的 mcp-exe 作业同一条命令。CI 在 windows/ubuntu/macos 三平台各跑一次；
// 本地预演跑当前平台。缺 postject 时 **显式跳过并说明**——静默通过等于没有把关
// （脚本本身也会给出精确安装命令）。
console.log(NEWLINE + '=== mcp-exe ===');
{
  const mcpDir = join(STARTER, 'mcp');
  const hasPostject = existsSync(join(mcpDir, 'node_modules', 'postject'))
    || existsSync(join(mcpDir, 'node_modules', '.package-lock.json'));
  if (!hasPostject) {
    console.log('SKIP  mcp-exe：未安装 postject（npm install --no-save postject 后可跑）');
  } else {
    run('mcp-exe', 'node build-exe.mjs --verify', process.execPath,
      ['build-exe.mjs', '--verify'], mcpDir);
    // 2026-11-24：冒烟无服务端；这条对真实端点验穿透/Bearer/SSE/并发——用户真正的用法
    run('mcp-exe', 'node --test tests/exeEndToEnd.test.mjs', process.execPath,
      ['--test', 'tests/exeEndToEnd.test.mjs'], mcpDir);
  }
}

// ── reachability：四档 × 六页（含 MCP 五个工作台）× 五项 ────────────────────
// 与 ci.yml 的 reachability 作业同一条命令。它**自带**起预览与 headless Chrome
// （verify-reachability.mjs），所以不依赖外部已开的 CDP 端口。
// Chrome 找不到时脚本会明确报错并列出候选路径——不静默跳过：静默跳过＝没有把关。
console.log('\n=== reachability ===');
run('reachability', 'node scripts/verify-reachability.mjs', process.execPath,
  ['scripts/verify-reachability.mjs'], CONSOLE);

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
    /*
     * 2026-11-24 v3.19：把两条「存在但不在流程里」的浏览器门禁接进预演。
     *   · verify:density —— 版面密度（判「压过头没有」）：自己起服务、服务 dist/demo；
     *   · verify:prefs   —— 可设置持久化（密度/列显隐/列宽拖拽/资源中心）：需要预览站在 8899。
     * 两者都不进 GitHub CI（公共 runner 无常驻 Chrome）；Chrome 不可用时上面已统一 SKIP。
     */
    // 加载期布局偏移（CLS）：用户实报「闪动」的量化面。脚本自起预览（8871），不依赖 8899。
    const clsOutcome = spawnSync(process.execPath, ['scripts/verify-cls.mjs'], {
      cwd: CONSOLE, stdio: 'pipe', encoding: 'utf8',
    });
    record('cls', '加载期六页 + 交互期五例 CLS ≤ 0.1（两档）', clsOutcome.status === 0,
      clsOutcome.status === 0 ? '' : (clsOutcome.stdout || '').slice(-300));

    const densityOutcome = spawnSync(process.execPath, ['scripts/verify-density.mjs'], {
      cwd: CONSOLE, stdio: 'pipe', encoding: 'utf8',
    });
    record('density', '六页版面密度（6 项判据）', densityOutcome.status === 0,
      densityOutcome.status === 0 ? '' : (densityOutcome.stdout || '').slice(-300));

    // 2026-11-24：两条「存在但长期没跑」的版式门禁接进预演。两者都服务 dist/demo，
    // 与 capability 同前提：改产品后先 npm run build && node scripts/build-demo-site.mjs。
    const typoOutcome = spawnSync(process.execPath, ['scripts/verify-typography.mjs'], {
      cwd: CONSOLE, stdio: 'pipe', encoding: 'utf8',
    });
    record('typography', '数字全 tabular + 散文不用等宽', typoOutcome.status === 0,
      typoOutcome.status === 0 ? '' : (typoOutcome.stdout || '').slice(-300));

    const readoutOutcome = spawnSync(process.execPath, ['scripts/verify-readout-consistency.mjs'], {
      cwd: CONSOLE, stdio: 'pipe', encoding: 'utf8',
    });
    record('readout', '六页统计面齐全 + band 族一致 + 全 tabular', readoutOutcome.status === 0,
      readoutOutcome.status === 0 ? '' : (readoutOutcome.stdout || '').slice(-300));

    // DBX 一键导入配置导出：真点击 + Blob 内容（入口/载荷/生产只读/无密码/提示）。自起 8874 预览。
    const dbxOutcome = spawnSync(process.execPath, ['scripts/verify-dbx-export.mjs'], {
      cwd: CONSOLE, stdio: 'pipe', encoding: 'utf8',
    });
    record('dbx-export', 'DBX 一键导入配置（入口/下载/载荷/只读/无密码/提示）', dbxOutcome.status === 0,
      dbxOutcome.status === 0 ? '' : (dbxOutcome.stdout || '').slice(-300));

    let previewReady = false;
    try {
      const previewRes = await fetch(previewBase(),
        { signal: AbortSignal.timeout(2000) });
      previewReady = previewRes.ok;
    } catch {
      previewReady = false;
    }
    if (previewReady) {
      const prefsOutcome = spawnSync(process.execPath, ['scripts/verify-prefs-persist.mjs'], {
        cwd: CONSOLE, stdio: 'pipe', encoding: 'utf8',
      });
      // 条数不写死（会随门禁扩展漂移）：以门禁自身汇总为准，这里只记「过没过」
      record('prefs', '可设置持久化（密度/列显隐/列宽/资源中心）', prefsOutcome.status === 0,
        prefsOutcome.status === 0 ? '' : (prefsOutcome.stdout || '').slice(-300));

      // 视觉质量：亮/暗对比度 + 1024/1280 溢出 + 1600 幽灵横滚。同吃 8899 预览。
      const visualOutcome = spawnSync(process.execPath, ['scripts/verify-visual-quality.mjs'], {
        cwd: CONSOLE, stdio: 'pipe', encoding: 'utf8',
      });
      record('visual-quality', '亮/暗对比度 + 1024/1280 溢出 + 1600 幽灵横滚', visualOutcome.status === 0,
        visualOutcome.status === 0 ? '' : (visualOutcome.stdout || '').slice(-300));
    } else {
      // 明确跳过并给出命令——静默通过等于没有把关
      console.log('  SKIP  [prefs] 预览未在 8899 运行——先 npm run build && npm run preview');
      console.log('  SKIP  [visual-quality] 同 prefs：需要 8899 预览');
    }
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
    // unzip -l（与 ci.yml 的 jar-contract 同口径）：jar 是 zip 归档，Windows 下 GNU tar
    // 读不了 zip（且会把 `D:` 盘符当远程主机）；unzip 在 Git Bash 与 Linux CI 都可用。
    const listing = execFileSync('unzip', ['-l', jars[0]], { encoding: 'utf8', cwd: jarDir });
    const entries = listing.split('\n');
    const bootInf = entries.filter((e) => e.includes('BOOT-INF/')).length;
    record('jar-contract', '无 BOOT-INF（不是 fat jar）', bootInf === 0, `BOOT-INF=${bootInf}`);

    const required = [
      'META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports',
      'io/github/dengmeiluan/infra/spi/InfrastructureSecurityContext.class',
      'io/github/dengmeiluan/infra/mcp/McpProductionGuard.class',
      'mapper/infrastructure/',
      'static/infrastructure-console/index.html',
    ];
    const missing = required.filter((entry) => !entries.some((e) => e.includes(entry)));
    record('jar-contract', '关键类与资源在包内', missing.length === 0, missing.join(', '));
  }
}

// ── demo-host：第三方视角「照抄 README 能不能跑起来」──────────────────────
// ci.yml 里有独立 job；本地预演同样要覆盖，否则示例挂了本地发现不了。
console.log('\n=== demo-host（需先 install starter）===');
{
  const demoHost = join(REPO, 'infrastructure-demo-host');
  if (!existsSync(demoHost)) {
    record('demo-host', 'demo host 目录存在', false, demoHost);
  } else {
    // 顺序与 ci.yml 一致：先 install starter，再跑 demo host 测试
    const installed = run('demo-host', 'mvn -B install -DskipTests -Dconsole.build.skip=true', 'mvn',
      ['-B', 'install', '-DskipTests', '-Dconsole.build.skip=true'], STARTER);
    if (installed) {
      run('demo-host', 'mvn -B test（真实 Spring 上下文启动）', 'mvn', ['-B', 'test'], demoHost);
      // 关键：`mvn test` 不经过 repackage，证明不了「java -jar 能起」。
      // 实测曾因 pom 缺 <build> 段打出 5KB 普通 jar 而 mvn test 全绿。
      run('demo-host', '真实启动 + 三端点冒烟（verify-demo-host.mjs）', process.execPath,
        ['scripts/verify-demo-host.mjs', '--port', '18081'], CONSOLE);
    }
  }
}

// ── backend：完整测试（最慢，可跳过）───────────────────────────────────────
if (!skipBackend) {
  console.log('\n=== backend ===');
  // 与 ci.yml 完全一致：`mvn -B clean test "-Dconsole.build.skip=true" "-Dconsole.assets.require=false"`
  // （该作业只跑测试不打包，产物存在性由 jar-contract 对真 jar 断言，所以豁免前端构建）
  run('backend', 'mvn -B clean test -Dconsole.build.skip=true -Dconsole.assets.require=false', 'mvn',
    ['-B', 'clean', 'test', '-Dconsole.build.skip=true', '-Dconsole.assets.require=false'], STARTER);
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
