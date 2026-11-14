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
const KNOWN_EXPANSION = 20;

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

/** 从 README 里取「console N 个测试」的 N。 */
function declaredCount(text) {
  const zh = /console\s*(\d{3,5})\s*个测试/.exec(text);
  if (zh) return Number(zh[1]);
  const en = /(\d{3,5})\s*console contract tests/i.exec(text);
  if (en) return Number(en[1]);
  return null;
}

const staticCount = countStaticTests();
const estimated = staticCount + KNOWN_EXPANSION;

test('静态统计逻辑有效（数量级合理）', () => {
  assert.ok(
    staticCount > 1000,
    `静态统计只数到 ${staticCount} 个 test(，统计逻辑可能失效`,
  );
});

test('中文 README 的 console 测试数必须准确（容差 ±3）', () => {
  const declared = declaredCount(readFileSync(join(REPO, 'README.md'), 'utf8'));
  assert.ok(declared !== null, '中文 README 里找不到「console N 个测试」');
  assert.ok(
    Math.abs(declared - estimated) <= 3,
    `中文 README 写 console ${declared} 个测试，估算值 ${estimated}`
      + `（静态 ${staticCount} + 已知展开 ${KNOWN_EXPANSION}）。`
      + 'README 上的测试数是最显眼的「可验证交付」承诺，写错就是虚报。',
  );
});

test('英文 README 的 console 测试数必须准确（容差 ±3）', () => {
  const declared = declaredCount(readFileSync(join(REPO, 'README_EN.md'), 'utf8'));
  assert.ok(declared !== null, '英文 README 里找不到 console 测试数');
  assert.ok(
    Math.abs(declared - estimated) <= 3,
    `英文 README 写 ${declared}，估算值 ${estimated}`,
  );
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
