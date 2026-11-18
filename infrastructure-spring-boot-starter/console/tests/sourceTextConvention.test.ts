import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 元守卫：**读 `src/` 源码 + 用中文字面量做断言**的测试文件，必须走剥注释口径。
 *
 * <p>为什么需要它：`CONTRIBUTING.md §8 第六条纪律` 是给人看的规矩，而人是会忘的。
 * 一处 `readFileSync` + `assert.match(page, /某句中文/)` 就能让守卫变成
 * 「断言注释」——要么误伤（注释里写了「我们不再写 X」），要么假绿（注释里恰好有 X）。
 *
 * <p>为什么只认 `../src/`：读 README / 文档 / JSON / 生成物的断言本来就在断言**内容**，
 * 剥注释会把正文当注释删掉——那是另一种错。限定在源码读取上才两头都对。
 */

const TESTS_DIR = new URL('./', import.meta.url);

/**
 * 断言里出现中文字面量：只认**第二个参数是含中文的正则字面量**。
 *
 * <p>为什么不能放宽成「参数里出现中文」：断言消息本身几乎都是中文，
 * 那样每条断言都会命中，守卫立刻变成噪音。取"被匹配的模式"才是真判据。
 */
const CHINESE_ASSERTION = /assert\s*\.\s*(?:match|doesNotMatch)\(\s*[^,]+,\s*\/[^/\n]*[\u4e00-\u9fff]/;

/**
 * 豁免名单：整体或部分**不该**剥注释的文件，必须写理由。
 *
 * <p>2026-11-18 清零欠债后的现状。豁免不是"以后再改"，而是"剥了就是错的"：
 *
 * <ul>
 *   <li>`designTokenContracts`：读 README / DESIGN-SYSTEM（Markdown 的 `*` 项目符号会被
 *       当成续行注释删掉）与 `tokens.css` 生成物（逐字节比对会被改变）。</li>
 *   <li>`styleBudgetAndGuardrailContracts`：已包住 8 处 `../src/` 源码读取；
 *       其余读取是 CSS 行数预算（手工跳过注释行）、pom.xml（专门的 `<!-- -->` 处理）、
 *       demo README、tokens 生成物——各有自己的注释口径，统一剥会改变语义。</li>
 * </ul>
 */
const EXEMPT = new Map([
  ['designTokenContracts.test.ts', '读 Markdown 文档与 tokens.css 生成物：注释/项目符号就是内容'],
  ['styleBudgetAndGuardrailContracts.test.ts', '只包 src 源码读取；CSS 行数/pom/README/生成物各有自己的注释口径'],
]);

function testFileNames() {
  return readdirSync(TESTS_DIR).filter((name) => name.endsWith('.test.ts'));
}

test('读 src 源码 + 中文断言的测试文件必须剥注释（不许新增违规）', () => {
  const offenders = [];
  for (const name of testFileNames()) {
    if (name === 'sourceTextConvention.test.ts') {
      continue;
    }
    const text = readFileSync(new URL(name, TESTS_DIR), 'utf8');
    const readsSrc = /readFileSync\(\s*(?:new URL\()?'?[^)]*\.\.\/src\//.test(text)
      || /readFileSync\([^)]*src\//.test(text)
      || /SRC\b/.test(text);
    if (!readsSrc) {
      continue;
    }
    if (!CHINESE_ASSERTION.test(text)) {
      continue;
    }
    if (!text.includes('stripComments')) {
      offenders.push(name);
    }
  }
  const added = offenders.filter((name) => !EXEMPT.has(name));
  assert.deepEqual(
    added,
    [],
    '这些文件读 src 源码却直接用中文断言——注释会参与匹配（见 CONTRIBUTING §8 第六条纪律）。\n'
      + '修法：import { stripComments } from \'./helpers/sourceText.ts\' 并包住读取。\n'
      + added.join('\n'),
  );
});

test('豁免名单必须仍然成立：已整体迁移的文件要从豁免里删掉', () => {
  // 否则豁免会腐化成白名单：改完了也没人删，下次回退也没人发现。
  const stale = [];
  for (const name of EXEMPT.keys()) {
    let text;
    try {
      text = readFileSync(new URL(name, TESTS_DIR), 'utf8');
    } catch {
      stale.push(`${name}（文件已不存在）`);
      continue;
    }
    // 豁免的两种合法形态：整体不剥（无 stripComments），或部分剥（有 stripComments 但仍有非 src 读取）
    if (!text.includes('readFileSync')) {
      stale.push(`${name}（已不读文件，请从豁免删除）`);
    }
  }
  assert.deepEqual(stale, [], '豁免名单里有该删的条目：\n' + stale.join('\n'));
});

test('守卫自身有效：能识别出未剥注释的写法', () => {
  // 自证：否则这条元守卫可能因为正则写歪而永远绿。
  const bad = "const src = readFileSync(new URL('../src/pages/X.tsx', import.meta.url), 'utf8');\n"
    + 'assert.doesNotMatch(src, /旧文案/);';
  assert.ok(/readFileSync\(\s*(?:new URL\()?'?[^)]*\.\.\/src\//.test(bad), '读源码识别失效');
  assert.ok(CHINESE_ASSERTION.test(bad), '中文断言识别失效');

  const good = "const src = stripComments(readFileSync(new URL('../src/pages/X.tsx', import.meta.url), 'utf8'));\n"
    + 'assert.doesNotMatch(src, /旧文案/);';
  assert.ok(good.includes('stripComments'), '已剥注释的写法应当被放行');
});
