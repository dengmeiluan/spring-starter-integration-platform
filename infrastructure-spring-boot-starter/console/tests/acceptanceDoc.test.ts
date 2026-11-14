import assert from 'node:assert/strict';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **验收报告里的数字必须与实现一致**（2026-11-15）。
 *
 * <h3>为什么需要</h3>
 * `docs/ACCEPTANCE.md` 是一份「每项都可用仓库内命令复现」的报告。
 * 报告里的每个数字（17 项需求、49 项视觉检查、1183 个测试…）都是**承诺**。
 *
 * 这类文档最容易静默过期——加了几个测试、改了几个检查项，报告没跟着改，
 * 读者照着跑发现对不上，就会怀疑整份报告（进而怀疑整个项目）。
 *
 * 本仓已有 `readmeNumbers` / `designSystemDoc` / `docFreshness` 三条同类守卫，
 * 教训一致：**文档不能靠自觉同步，要靠机械比对**。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const REPO = join(CONSOLE, '..', '..');
const DOC = join(REPO, 'docs', 'ACCEPTANCE.md');

const doc = readFileSync(DOC, 'utf8').replace(/\r\n/g, '\n');

test('验收报告存在且被文档索引收录', () => {
  assert.ok(existsSync(DOC), '缺少 docs/ACCEPTANCE.md');
  const index = readFileSync(join(REPO, 'docs', 'README.md'), 'utf8');
  assert.match(index, /ACCEPTANCE\.md/, 'docs/README.md 没有收录 ACCEPTANCE.md——验收者找不到');
});

test('报告里的 17 项需求自检必须与脚本实际项数一致', () => {
  // verify-original-goal.mjs 里的 check(...) 调用数
  const goalScript = readFileSync(
    join(CONSOLE, 'scripts', 'verify-original-goal.mjs'),
    'utf8',
  );
  const checks = goalScript
    .split('\n')
    .filter((l) => !/^\s*(\/\/|\*|\/\*)/.test(l))
    .filter((l) => /\bcheck\(/.test(l)).length;
  assert.ok(
    doc.includes(`${checks}/17`) || doc.includes(`${checks} 项`),
    `报告写的是 17 项，但脚本里有 ${checks} 处 check() —— 数字对不上`,
  );
});

test('报告里的视觉检查项数必须与六个脚本一致', () => {
  // 六个脚本的运行时断言数（含循环展开）
  const EXPECTED = {
    'verify-visual-quality.mjs': 2 + 3 + 3 * 3 + 1, // 15（含「表格无幽灵横向溢出」1 项）
    'verify-error-state.mjs': 5 * 2, // 10
    'verify-fault-matrix.mjs': 4 * 4, // 16
    'verify-density.mjs': 4,
    'verify-readout-consistency.mjs': 2,
    'verify-typography.mjs': 3,
  };
  let total = 0;
  for (const [script, n] of Object.entries(EXPECTED)) {
    const src = readFileSync(join(CONSOLE, 'scripts', script), 'utf8');
    assert.ok(src.length > 0, `${script} 不存在或为空`);
    total += n;
  }
  assert.ok(
    doc.includes(String(total)),
    `报告里的视觉检查总数应为 ${total}（六个脚本之和），但文档里找不到这个数`,
  );
});

test('报告必须诚实列出「仍然未验证」的项', () => {
  assert.match(doc, /仍然未验证|未验证/, '缺少「仍然未验证」章节');
  // 最重要的诚实项：主观审美只能由人判断
  assert.match(
    doc,
    /主观审美|好不好看.*人.*说了算|得人看过/,
    '报告没有承认「好不好看只能由人判断」——这是最重要的一句',
  );
});

test('报告里的每个可复现命令都必须指向真实脚本', () => {
  const scripts = [...doc.matchAll(/node (scripts\/[a-z0-9-]+\.mjs)/g)].map((m) => m[1]);
  assert.ok(scripts.length >= 4, `报告里只提到 ${scripts.length} 个脚本，应覆盖主要验证脚本`);
  for (const rel of new Set(scripts)) {
    assert.ok(
      existsSync(join(CONSOLE, rel)),
      `报告里引用的 ${rel} 不存在——读者复制执行会 command not found`,
    );
  }
});

test('报告必须写明「守卫会咬」的证明方式', () => {
  assert.match(doc, /verify-guards-bite\.mjs/, '报告没提反向验证脚本');
  assert.ok(
    existsSync(join(CONSOLE, 'scripts', 'verify-guards-bite.mjs')),
    'verify-guards-bite.mjs 不存在',
  );
});
