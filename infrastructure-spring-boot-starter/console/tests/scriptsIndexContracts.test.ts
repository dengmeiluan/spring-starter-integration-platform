import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import test from 'node:test';

const SCRIPTS = new URL('../scripts/', import.meta.url);
const READ = (name) => readFileSync(new URL(name, SCRIPTS), 'utf8');

/**
 * `scripts/README.md` 是**生成的**，守卫只需保证它与目录一致。
 *
 * <p>为什么不做成手写清单：本仓因为「清单说小了」已经修过三次（守卫清单、设计系统清单、
 * 权限串数量）。手写索引一定会漂；生成的不会——只要有人加了脚本没重跑，这条就红。
 *
 * <p>为什么允许「缺头注释」占位：33 个脚本里确实有几个没有头注释。给它们编一句说明
 * 比标出来更糟——编出来的说明看起来和真的一样，而标出来的会有人去补。
 */
test('scripts/README.md 与目录一致：每个脚本都在表里，且行数对得上', () => {
  const index = READ('README.md');
  const files = readdirSync(SCRIPTS).filter((name) => name.endsWith('.mjs')).sort();

  assert.ok(files.length >= 20, `只扫到 ${files.length} 个脚本，解析可能失效`);

  const missing = files.filter((name) => !index.includes('`' + name + '`'));
  assert.deepEqual(
    missing,
    [],
    `这些脚本没进索引（加脚本后请跑 node scripts/build-scripts-index.mjs）：${missing.join(', ')}`,
  );

  // 表里声明的总数必须等于实际（防止「说小了」）
  assert.ok(
    index.includes(`共 **${files.length}** 个脚本`),
    `脚本索引声明的总数与实际 ${files.length} 不符——重跑生成器`,
  );

  // 已删掉的脚本不许还留在表里
  const listed = [...index.matchAll(/^\| `([^`]+\.mjs)` \|/gm)].map((m) => m[1]);
  const stale = listed.filter((name) => !files.includes(name));
  assert.deepEqual(stale, [], `索引里还留着已不存在的脚本：${stale.join(', ')}`);
});

test('每个脚本的说明不是空话（缺头注释的必须如实标注）', () => {
  const index = READ('README.md');
  const rows = [...index.matchAll(/^\| `([^`]+\.mjs)` \| (.+?) \| (.+?) \|$/gm)];
  assert.ok(rows.length >= 20, `只解析到 ${rows.length} 行，解析可能失效`);
  const bad = rows
    .filter(([, , description]) => {
      const text = description.trim();
      // 要么是真说明（≥6 个字），要么是那张显式的「缺头注释」占位
      return text.length < 6 && !text.includes('缺头注释');
    })
    .map(([, name]) => name);
  assert.deepEqual(bad, [], `这些脚本的说明太短、也没标缺头注释：${bad.join(', ')}`);
});

test('scripts/README.md 里的每条命令都必须真实存在（建议不能是空头支票）', () => {
  const index = READ('README.md');
  const pkg = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8'));
  // 生成器会把不存在的命令标成「⚠ 命令不存在」；表里残留这个标记就说明有人删了 npm script
  assert.ok(!index.includes('命令不存在'), '场景表里引用了不存在的 npm script——跑 node scripts/build-scripts-index.mjs 看是哪条');

  const cited = [...index.matchAll(/npm run ([a-z:-]+)/g)].map((m) => m[1]);
  assert.ok(cited.length >= 4, `只解析到 ${cited.length} 条 npm run 命令，解析可能失效`);
  const missing = [...new Set(cited)].filter((name) => !(name in pkg.scripts));
  assert.deepEqual(missing, [], `这些被点名的命令在 package.json 里不存在：${missing.join(', ')}`);
});
