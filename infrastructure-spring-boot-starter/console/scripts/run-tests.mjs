// console 测试运行器：把「会改写源码」的少数测试隔离出来串行跑，其余并行跑。
//
// <h3>为什么需要</h3>
// 此前所有测试都用 `--test-concurrency=1` 全局串行，耗时 20s。
// 串行的唯一原因是两个测试会**改写源码文件**（`guardsBite` / `mcpProductionBanBites`：
// 写入变异体 → 断言守卫变红 → 还原）。它们与并行读取源码的其它测试同跑会互相污染。
//
// <h3>策略</h3>
// 1. 先并行跑「只读」测试（占绝大多数），并发度取 CPU 数；
// 2. 再串行跑「改写源码」的测试（此时无并发读者，变异/还原安全）。
// 阶段顺序不可颠倒：反过来会让并行读者看到被改写的源码。
//
// 用法：node scripts/run-tests.mjs [--concurrency N] [--filter 子串]
import { spawn } from 'node:child_process';
import { readdirSync } from 'node:fs';
import { availableParallelism } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const TESTS = join(CONSOLE, 'tests');

/** 会写源码文件的测试：必须独占运行。新增此类测试请加到这里。 */
const MUTATING = ['guardsBite.test.ts', 'mcpProductionBanBites.test.ts'];

const argv = process.argv.slice(2);
const argOf = (name, def) => {
  const i = argv.indexOf(`--${name}`);
  return i >= 0 && argv[i + 1] ? argv[i + 1] : def;
};
const filter = argOf('filter', '');
const concurrency = Number(argOf('concurrency', String(Math.max(2, availableParallelism()))));

const all = readdirSync(TESTS)
  .filter((f) => f.endsWith('.test.ts'))
  .filter((f) => (filter ? f.includes(filter) : true))
  .sort();

const readOnly = all.filter((f) => !MUTATING.includes(f));
const mutating = all.filter((f) => MUTATING.includes(f));

/** 跑一阶段，返回 { exitCode, summary }。 */
function run(files, par) {
  return new Promise((resolve) => {
    if (files.length === 0) {
      resolve({ exitCode: 0, summary: { tests: 0, pass: 0, fail: 0, skipped: 0 } });
      return;
    }
    const child = spawn(
      process.execPath,
      ['--test', `--test-concurrency=${par}`, ...files.map((f) => join('tests', f))],
      { cwd: CONSOLE, stdio: ['ignore', 'pipe', 'pipe'] },
    );
    let out = '';
    child.stdout.on('data', (b) => { out += String(b); process.stdout.write(b); });
    child.stderr.on('data', (b) => { out += String(b); process.stderr.write(b); });
    child.on('exit', (code) => {
      const num = (key) => {
        const m = new RegExp(`^ℹ ${key} (\\d+)`, 'm').exec(out);
        return m ? Number(m[1]) : 0;
      };
      resolve({
        exitCode: code ?? 1,
        summary: { tests: num('tests'), pass: num('pass'), fail: num('fail'), skipped: num('skipped') },
      });
    });
  });
}

const started = Date.now();
const phases = [];

if (readOnly.length) {
  console.log(`\n=== 阶段 1/2：只读测试 ${readOnly.length} 个文件，并发 ${concurrency} ===`);
  phases.push(await run(readOnly, concurrency));
}

if (mutating.length) {
  console.log(`\n=== 阶段 2/2：改写源码的测试 ${mutating.length} 个文件，串行（独占）===`);
  phases.push(await run(mutating, 1));
}

const total = phases.reduce(
  (acc, p) => ({
    tests: acc.tests + p.summary.tests,
    pass: acc.pass + p.summary.pass,
    fail: acc.fail + p.summary.fail,
    skipped: acc.skipped + p.summary.skipped,
  }),
  { tests: 0, pass: 0, fail: 0, skipped: 0 },
);
const secs = ((Date.now() - started) / 1000).toFixed(1);
const failed = phases.some((p) => p.exitCode !== 0) || total.fail > 0;

console.log(`\n=== 汇总（两阶段合计）===
ℹ tests ${total.tests}
ℹ pass ${total.pass}
ℹ fail ${total.fail}
ℹ skipped ${total.skipped}
ℹ duration ${secs}s（并发 ${concurrency}，改写型 ${mutating.length} 个串行）`);

process.exit(failed ? 1 : 0);
