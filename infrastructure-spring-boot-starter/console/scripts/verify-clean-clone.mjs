// **干净 clone 可构建性验证**（2026-11-14）
//
// README 写着「依赖全部来自 Maven Central，clone 下来就能 mvn clean test」。
// 这句话是**对外的承诺**，但我此前从没在真正的干净环境里验过——
// 本机有 node_modules、有 D:\mvn_repository 缓存，「能过」证明不了什么。
//
// 本脚本做三件事，全部在临时目录完成，跑完删除：
//   1. git clone 到临时目录（无 node_modules / target / console 产物）
//   2. 用**独立 Maven 本地仓**（`-Dmaven.repo.local=临时目录`）解析依赖并编译
//      —— 这一步能抓住「偷偷依赖本机缓存」的假自包含
//   3. 在该 clone 里跑完整后端 + console 测试，比对测试数与本机一致
//
// 用法：node infrastructure-spring-boot-starter/console/scripts/verify-clean-clone.mjs
//       [--keep]   保留临时目录以便排查
import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, readdirSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const keep = process.argv.includes('--keep');
const isWindows = process.platform === 'win32';

const work = mkdtempSync(join(tmpdir(), 'clean-clone-'));
const clone = join(work, 'repo');
const isolatedRepo = join(work, 'm2');

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`${ok ? '  PASS' : '  FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

function run(command, args, cwd) {
  return spawnSync(command, args, {
    cwd,
    stdio: 'pipe',
    encoding: 'utf8',
    shell: isWindows,
  });
}

try {
  // ── 1) 干净 clone ────────────────────────────────────────────────────────
  console.log(`\n=== 1) git clone → ${clone} ===`);
  const cloned = run('git', ['clone', '--quiet', REPO, clone], REPO);
  record('clone 成功', cloned.status === 0, cloned.status !== 0 ? (cloned.stderr || '').slice(-200) : '');
  if (cloned.status !== 0) throw new Error('clone 失败，后续无法继续');

  const starter = join(clone, 'infrastructure-spring-boot-starter');
  const consoleDir = join(starter, 'console');
  record('clone 内没有 node_modules', !existsSync(join(consoleDir, 'node_modules')));
  record('clone 内没有 target', !existsSync(join(starter, 'target')));
  record(
    'clone 内没有 console 产物（按设计不入库）',
    !existsSync(join(starter, 'src', 'main', 'resources', 'static', 'infrastructure-console', 'index.html')),
  );
  record('package-lock.json 已入库（npm ci 依赖它）', existsSync(join(consoleDir, 'package-lock.json')));

  // ── 2) console 依赖 + 构建 + 契约测试 ────────────────────────────────────
  //
  // ⚠ 顺序约束（本脚本第一版踩过）：后端构建在 `process-resources` 阶段有 antrun 校验
  // `static/infrastructure-console/index.html` 必须存在（防打出无 console 的空 jar）。
  // 所以**必须先把 console 产物 build 出来**，否则 mvn 无论编译还是测试都会失败——
  // 那不是仓库不自包含，而是验证脚本顺序错了。与 CI 的 backend job 顺序一致。
  console.log('\n=== 2) console（npm ci → build → contract tests）===');
  const ci = run('npm', ['ci'], consoleDir);
  record('npm ci 成功', ci.status === 0, ci.status !== 0 ? (ci.stderr || '').slice(-200) : '');

  const build = run('npm', ['run', 'build'], consoleDir);
  record('npm run build 成功', build.status === 0, build.status !== 0 ? (build.stderr || '').slice(-200) : '');
  record(
    'console 产物落到 backend 期望位置',
    existsSync(join(starter, 'src', 'main', 'resources', 'static', 'infrastructure-console', 'index.html')),
  );

  const consoleTests = spawnSync(process.execPath, ['--test', ...readdirSync(join(consoleDir, 'tests'))
    .filter((f) => f.endsWith('.test.ts'))
    .map((f) => join('tests', f))], { cwd: consoleDir, stdio: 'pipe', encoding: 'utf8' });
  record('console 契约测试通过', consoleTests.status === 0,
    consoleTests.status !== 0 ? (consoleTests.stdout || '').slice(-300) : '');

  // ── 3) 独立 Maven 本地仓解析依赖 ─────────────────────────────────────────
  console.log('\n=== 3) 独立 Maven 本地仓编译（防「偷用本机缓存」）===');
  const compile = run('mvn', ['-q', `-Dmaven.repo.local=${isolatedRepo}`, 'clean', 'compile', '-Dconsole.build.skip=true'], starter);
  record(
    '依赖全部从公共仓库解析成功',
    compile.status === 0,
    compile.status !== 0
      ? (String(compile.stdout) + String(compile.stderr)).split('\n').filter((l) => /ERROR|Could not resolve/.test(l)).slice(0, 3).join(' | ')
      : `下载 ${existsSync(isolatedRepo) ? readdirSync(isolatedRepo).length : 0} 个顶层 group`,
  );

  // ── 4) 后端完整测试 ──────────────────────────────────────────────────────
  console.log('\n=== 4) 后端完整测试（这才是外人第一次的真实体验）===');
  const test = run('mvn', ['-q', 'test', '-Dconsole.build.skip=true'], starter);
  record('mvn test 通过', test.status === 0,
    test.status !== 0 ? (String(test.stdout)).split('\n').filter((l) => /FAILURE|ERROR/.test(l)).slice(0, 3).join(' | ') : '');

  // 比对测试数：干净 clone 与仓库内记录的数字一致，才说明「自包含」
  const reportsDir = join(starter, 'target', 'surefire-reports');
  if (existsSync(reportsDir)) {
    let total = 0;
    for (const report of readdirSync(reportsDir).filter((f) => f.endsWith('.txt'))) {
      const text = readFileSync(join(reportsDir, report), 'utf8');
      const match = /Tests run: (\d+), Failures: (\d+)/.exec(text);
      if (match) total += Number(match[1]);
    }
    record('干净 clone 跑出的测试数 ≥ 3400', total >= 3400, `${total} 个`);
  } else {
    record('surefire 报告存在', false, 'target/surefire-reports 缺失');
  }
} finally {
  if (keep) {
    console.log(`\n保留临时目录以便排查：${work}`);
  } else {
    try {
      rmSync(work, { recursive: true, force: true });
      console.log(`\n已清理临时目录 ${work}`);
    } catch {
      console.log(`\n临时目录清理失败，请手动删除 ${work}`);
    }
  }
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
process.exit(failed.length ? 1 : 0);
