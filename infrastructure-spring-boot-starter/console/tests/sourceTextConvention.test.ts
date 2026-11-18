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
 * <p>为什么只认 `../src/`：读 README / 文档 / JSON 的断言本来就在断言**文本内容**，
 * 剥注释会把文档正文当注释删掉——那是另一种错。限定在源码读取上才两头都对。
 */

const TESTS_DIR = new URL('./', import.meta.url);

/**
 * 断言里出现中文字面量：只认**第二个参数是含中文的正则字面量**。
 *
 * <p>为什么不能放宽成「参数里出现中文」：断言消息本身几乎都是中文，
 * 那样每条断言都会命中，守卫立刻变成噪音。取"被匹配的模式"才是真判据。
 */
const CHINESE_ASSERTION = /assert\s*\.\s*(?:match|doesNotMatch)\(\s*[^,]+,\s*\/[^/\n]*[\u4e00-\u9fff]/;

function testFileNames() {
  return readdirSync(TESTS_DIR).filter((name) => name.endsWith('.test.ts'));
}

/**
 * 已知未迁移基线（2026-11-18）。
 *
 * <p>为什么不一次全改：这些文件各自有几十条断言，剥注释后大概率会红出一批
 * 「其实在断言注释」的假契约——那需要逐条查证（上一轮在资源页做了 5 条，
 * 每条都要读源码确认「这是注释还是代码」）。批量盲改只会把真守卫一起弄坏。
 *
 * <p>所以按本仓 ESLint 增量的同一口径：**基线冻结、只拦新增**。
 * 迁移一个就从基线里删一个——基线必须只减不增。
 */
const KNOWN_UNMIGRATED = new Set([
  'styleBudgetAndGuardrailContracts.test.ts',
]);

/**
 * 豁免名单：读的是**文档或生成物**，注释就是内容，剥掉反而破坏契约。
 *
 * <p>与「欠债」分开。2026-11-18 实测 `designTokenContracts` 一剥就红两条：
 * <ol>
 *   <li>「文档里提到的守卫名必须真实存在」——它读 README / DESIGN-SYSTEM，
 *       而 Markdown 的 `*` 项目符号会被 stripComments 当成续行注释删掉，条目凭空消失；</li>
 *   <li>「tokens.css 与 tokens.ts 逐字节同步」——生成物比对的是原文，剥注释改变了字节。</li>
 * </ol>
 * 这类文件**不该**剥注释。豁免必须写理由，否则豁免名单会变成藏污纳垢的地方。
 */
const EXEMPT = new Map([
  ['designTokenContracts.test.ts', '读 Markdown 文档与 tokens.css 生成物：注释/项目符号就是内容'],
]);

test('读 src 源码 + 中文断言的测试文件必须剥注释（基线外一律不许新增）', () => {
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
  const added = offenders.filter((name) => !KNOWN_UNMIGRATED.has(name) && !EXEMPT.has(name));
  assert.deepEqual(
    added,
    [],
    '这些文件读 src 源码却直接用中文断言——注释会参与匹配（见 CONTRIBUTING §8 第六条纪律）。\n'
      + '修法：import { stripComments } from \'./helpers/sourceText.ts\' 并包住读取。\n'
      + added.join('\n'),
  );
});

test('基线必须只减不增：已迁移的文件要从基线里删掉', () => {
  // 否则基线会腐化成白名单：改完了也没人删，下次回退也没人发现。
  const stillOffenders = [];
  for (const name of KNOWN_UNMIGRATED) {
    const url = new URL(name, TESTS_DIR);
    let text;
    try {
      text = readFileSync(url, 'utf8');
    } catch {
      stillOffenders.push(`${name}（文件已不存在）`);
      continue;
    }
    if (text.includes('stripComments')) {
      stillOffenders.push(`${name}（已迁移，请从基线删除）`);
    }
  }
  assert.deepEqual(stillOffenders, [], '基线里有该删的条目：\n' + stillOffenders.join('\n'));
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
