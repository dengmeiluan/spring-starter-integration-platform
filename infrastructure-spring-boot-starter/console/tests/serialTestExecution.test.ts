import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **改写源码的测试必须独占串行执行**（2026-11-16 修订）。
 *
 * <h3>历史</h3>
 * 2026-11-14 起全量测试用 `--test-concurrency=1` 串行，起因是 `guardsBite.test.ts`
 * 会**临时改写磁盘源文件**再还原（这是它验证「守卫真的会咬」的手段），
 * 并行时别的测试会读到被破坏的中间态（CI 曾同一 commit 偶发红：
 * `methodDocContract` 读到 141765 字符 vs 实际 141826，差 61 字符）。
 *
 * 代价是全量 20.3s。2026-11-16 改为**两阶段**：只读测试并行（28 并发），
 * 改写型测试单独串行 —— 全量 8.8s，通过数一字不差（1202 / 1201 pass / 1 skipped）。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>`npm test` 必须走 `scripts/run-tests.mjs`（唯一入口，两阶段策略）；</li>
 *   <li>run-tests.mjs 的 MUTATING 清单必须覆盖**所有**会写源码的测试文件
 *       —— 新增一个改写型测试却忘了登记，就会在并行阶段里污染别人；</li>
 *   <li>阶段顺序：只读并行在前、改写串行在后（反过来并行读者会看到变异体）；</li>
 *   <li>CI 与本地预演都调用同一入口，不许各写一套参数；</li>
 *   <li>`guardsBite` 仍靠改写验证、且必须在 finally 里还原。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const REPO = join(CONSOLE, '..', '..');

const pkg = JSON.parse(readFileSync(join(CONSOLE, 'package.json'), 'utf8'));
const ci = readFileSync(join(REPO, '.github', 'workflows', 'ci.yml'), 'utf8');
const preflight = readFileSync(join(CONSOLE, 'scripts', 'preflight-ci.mjs'), 'utf8');
const runner = readFileSync(join(CONSOLE, 'scripts', 'run-tests.mjs'), 'utf8');

/** run-tests.mjs 里登记的改写型测试。 */
function mutatingList() {
  const m = /const MUTATING = \[([\s\S]*?)\]/.exec(runner);
  assert.ok(m, 'run-tests.mjs 里找不到 MUTATING 清单');
  return [...m[1].matchAll(/'([^']+)'/g)].map((x) => x[1]);
}

/** 自动识别「会写源码」的测试文件。 */
function writesSource() {
  const dir = join(CONSOLE, 'tests');
  return readdirSync(dir)
    .filter((f) => f.endsWith('.test.ts'))
    .filter((f) => {
      const text = readFileSync(join(dir, f), 'utf8');
      // 只看非注释行；任意 writeFileSync/appendFileSync 都算（写 tmp 夹具的测试极少，
      // 宁可多隔离一个，也不要漏掉一个真正会改正文件的）。
      return text.split('\n')
        .filter((l) => !/^\s*(\/\/|\*|\/\*)/.test(l))
        .some((l) => /(writeFileSync|appendFileSync)\(/.test(l));
    })
    .sort();
}

test('package.json 的 test 必须走统一的两阶段运行器', () => {
  assert.match(
    pkg.scripts.test,
    /run-tests\.mjs/,
    'test 脚本应调用 scripts/run-tests.mjs（只读并行 + 改写型串行）；'
      + '若退回全局 --test-concurrency=1，会白丢 2.3 倍速度',
  );
});

test('MUTATING 清单必须覆盖所有会写源码的测试（漏登记 = 并行污染）', () => {
  const writer = writesSource();
  const declared = mutatingList();
  const missing = writer.filter((f) => !declared.includes(f));
  const stale = declared.filter((f) => !writer.includes(f));

  assert.deepEqual(
    missing,
    [],
    '这些测试会改写源码文件，但没有登记到 run-tests.mjs 的 MUTATING：\n  ' + missing.join('\n  ')
      + '\n（它们会被并行执行，其他测试可能读到被破坏的中间态）',
  );
  assert.deepEqual(stale, [], 'MUTATING 里登记了不再改写源码的文件（清单该同步收敛）：' + stale.join(', '));
});

test('阶段顺序：只读并行在前，改写串行在后', () => {
  const readOnlyAt = runner.indexOf('阶段 1/2');
  const mutatingAt = runner.indexOf('阶段 2/2');
  assert.ok(readOnlyAt > 0 && mutatingAt > 0, 'run-tests.mjs 缺少两阶段标记');
  assert.ok(
    readOnlyAt < mutatingAt,
    '阶段顺序反了：改写型必须先等只读测试全部结束，否则并行读者会看到变异体',
  );
  assert.match(runner, /run\(mutating, 1\)/, '改写型阶段必须并发=1（独占）');
});

test('CI 与本地预演都调用同一入口', () => {
  assert.match(ci, /npm test|run-tests\.mjs/, 'ci.yml 的 console 契约测试应调用统一入口');
  assert.match(preflight, /npm test|run-tests\.mjs/, 'preflight-ci.mjs 应与 CI 用同一入口');
});

test('guardsBite 改写窗口仍在，且 finally 还原', () => {
  const guardsBite = readFileSync(join(CONSOLE, 'tests', 'guardsBite.test.ts'), 'utf8');
  assert.match(guardsBite, /writeFileSync\(file,/, 'guardsBite 应仍会改写文件（它靠这个验证守卫会咬）');
  assert.match(guardsBite, /finally/, '改写后必须在 finally 里还原，断言失败也不能把破坏留在工作区');
});

test('运行器的并发度应随机器自适应（不是写死 1）', () => {
  assert.match(runner, /availableParallelism\(\)/, '并发度应取 CPU 并行度，别写死');
  // 只读阶段必须用变量并发度（不是字面量 1）
  assert.match(runner, /run\(readOnly, concurrency\)/, '只读阶段应以自适应并发度执行');
  // 改写阶段必须字面量 1
  assert.match(runner, /run\(mutating, 1\)/, '改写阶段必须并发=1（独占）');
});
