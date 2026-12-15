import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **README 里的测试数量必须准确**（2026-11-15 第三次改法）。
 *
 * <h3>为什么前两版都不对</h3>
 * **v1 静态统计**：数源码里 `test(` 调用次数，容差 ±15。
 * 漏掉了真实误差——静态 1164、运行时 1178（`guardsBite` 用 for 循环生成用例，
 * 一个 `test(` 展开成多个），README 写 1174 既不是静态值也不是运行时值，
 * 三者都在容差内，守卫全绿。
 *
 * **v2 让守卫自己跑一遍全量测试**：能拿到真实的 1176，但**测试跑测试**导致
 * 递归污染输出（拿到的 stdout 是 0 字符）。这是设计错误——
 * 一个测试不该去跑它自己所在的全量套件。
 *
 * **v3（本版）不跑测试，改数源码，但把口径算准**：
 * - 统计 `test(` 调用数（静态）
 * - **加上**已知的动态生成量（`guardsBite` 的循环展开数）
 * - 用「估算值」比对，容差收紧到 **±3**
 *
 * 这样既不需要递归跑测试，又能把误差控制在可接受范围（±3 意味着
 * 「加了几个测试忘了改 README」会被抓，而循环生成的小幅波动不会误报）。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const REPO = join(CONSOLE, '..', '..');

/**
 * 已知的动态生成量 + 本文件自身用例数。
 *
 * 实测（2026-11-15）：
 * - 静态统计（排除本文件）：1159
 * - 运行时 `npm test` 报的总数：1178
 * - 差值 19 = `guardsBite.test.ts` 的 for 循环展开（一个 `test(` 变多个）
 *            + 本文件的 4 个用例
 *
 * 这个常量变了说明**动态生成量变了**（有人改了 guardsBite 的循环规模），
 * 那时应当重新量一遍并更新这里，而不是无视。
 */
const KNOWN_EXPANSION = 27;

/** 静态统计 console 测试文件里的 `test(` 调用数（排除注释与本文件）。 */
function countStaticTests() {
  const SELF = 'readmeNumbers.test.ts';
  const dir = join(CONSOLE, 'tests');
  let total = 0;
  for (const file of readdirSync(dir).filter((f) => f.endsWith('.test.ts') && f !== SELF)) {
    const text = readFileSync(join(dir, file), 'utf8');
    for (const line of text.split('\n')) {
      const trimmed = line.trimStart();
      if (trimmed.startsWith('//') || trimmed.startsWith('*') || trimmed.startsWith('/*')) continue;
      total += (line.match(/(?<![\w.$])test\(/g) || []).length;
    }
  }
  return total;
}

/**
 * 从 README 里取「console N 个测试」的 N，并区分**精确值**与**下限值**。
 *
 * <p>为什么允许下限（2026-11-18）：精确数字每加一个测试就得改两处 README，
 * 而漏改就是「虚报」——于是文档在两种失败之间来回：要么过期，要么频繁改动。
 * 下限写法（`console 1200+ 个测试` / `1200+ console contract tests`）把承诺变成
 * 「至少这么多」，加测试不会让它变质，同时**仍禁止虚报**（下限高于实际即为虚报）。
 * 下限也不许低到失去意义（见 LOWER_BOUND_SLACK）。
 */
function declaredCount(text) {
  const normalizedText = text.replace(/(?<=\d),(?=\d{3}\b)/g, '');
  const zh = /console\s*((?:\d{3,5}))(\+?)\s*个测试/.exec(normalizedText);
  if (zh) return { value: Number(zh[1]), lowerBound: zh[2] === '+' };
  const en = /((?:\d{3,5}))(\+?)\s*console contract tests/i.exec(normalizedText);
  if (en) return { value: Number(en[1]), lowerBound: en[2] === '+' };
  return null;
}

/**
 * 下限值与实际值之间允许的最大差距。
 *
 * <p>下限写得比实际低太多，和虚报是同一个问题的另一面：读者会据此低估覆盖面。
 * 100 是「隔一两轮不用动」的余量，超过就说明该更新了。
 */
const LOWER_BOUND_SLACK = 100;

const staticCount = countStaticTests();
const estimated = staticCount + KNOWN_EXPANSION;

test('静态统计逻辑有效（数量级合理）', () => {
  assert.ok(
    staticCount > 1000,
    `静态统计只数到 ${staticCount} 个 test(，统计逻辑可能失效`,
  );
});

/** 精确值容差 ±3；下限值必须 ≤ 实际且不低于实际 - SLACK。 */
function assertDeclared(declared, label) {
  assert.ok(declared !== null, `${label} 里找不到 console 测试数`);
  if (declared.lowerBound) {
    assert.ok(
      declared.value <= estimated,
      `${label} 写「${declared.value}+」，但实测只有 ${estimated}——下限高于实际就是虚报。`,
    );
    assert.ok(
      estimated - declared.value <= LOWER_BOUND_SLACK,
      `${label} 的下限 ${declared.value}+ 比实测 ${estimated} 低了 ${estimated - declared.value}`
        + `（上限 ${LOWER_BOUND_SLACK}）——下限过低会让读者低估覆盖面，请上调。`,
    );
    return;
  }
  assert.ok(
    Math.abs(declared.value - estimated) <= 3,
    `${label} 写 console ${declared.value} 个测试，估算值 ${estimated}`
      + `（静态 ${staticCount} + 已知展开 ${KNOWN_EXPANSION}）。`
      + 'README 上的测试数是最显眼的「可验证交付」承诺，写错就是虚报；'
      + '或改用下限写法（如 1200+）以免每加一个测试就要改文档。',
  );
}

test('中文 README 的 console 测试数必须准确（精确值 ±3，或合理下限）', () => {
  assertDeclared(declaredCount(readFileSync(join(REPO, 'README.md'), 'utf8')), '中文 README');
});

test('英文 README 的 console 测试数必须准确（精确值 ±3，或合理下限）', () => {
  assertDeclared(declaredCount(readFileSync(join(REPO, 'README_EN.md'), 'utf8')), '英文 README');
});

/**
 * 守卫自证：放宽成「允许下限」之后，必须证明**虚报**与**过低下限**仍然被抓。
 * 否则这次放宽就只是把一条守卫退化成永远绿。
 */
test('守卫自证：虚报与过低的下限都必须变红', () => {
  assert.throws(
    () => assertDeclared({ value: estimated + 5, lowerBound: false }, '假 README'),
    /虚报/,
    '精确值高于实测没有变红——虚报被放过了',
  );
  assert.throws(
    () => assertDeclared({ value: estimated + 5, lowerBound: true }, '假 README'),
    /虚报/,
    '下限高于实测没有变红——它就不是下限了',
  );
  assert.throws(
    () => assertDeclared({ value: estimated - LOWER_BOUND_SLACK - 10, lowerBound: true }, '假 README'),
    /下限/,
    '下限低到失去意义却没有变红',
  );
  assert.throws(() => assertDeclared(null, '假 README'), /找不到/, '完全找不到数字也没有变红');
  // 合法形态必须通过：实测值本身，以及合理范围内的下限
  assert.doesNotThrow(() => assertDeclared({ value: estimated, lowerBound: false }, '假 README'));
  assert.doesNotThrow(() => assertDeclared({ value: estimated - 20, lowerBound: true }, '假 README'));
});

test('两份 README 都必须有 FAQ（用户最常撞的坑要先讲）', () => {
  for (const file of ['README.md', 'README_EN.md']) {
    const text = readFileSync(join(REPO, file), 'utf8');
    assert.match(text, /##\s*❓?\s*FAQ/i, `${file} 缺少 FAQ`);
  }
  const zh = readFileSync(join(REPO, 'README.md'), 'utf8');
  for (const topic of ['SPI 实现 Bean', 'pg_search', '生产写']) {
    assert.ok(zh.includes(topic), `中文 FAQ 没有覆盖「${topic}」`);
  }
});
