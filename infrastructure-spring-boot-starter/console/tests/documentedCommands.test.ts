import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **README 里提到的命令必须真实存在**（2026-11-15）。
 *
 * <h3>为什么需要</h3>
 * README 里写着 `npm run xxx`、`node scripts/yyy.mjs`。这些是**读者会直接复制执行**的。
 * 命令不存在、脚本改名、参数变了——读者只会看到「command not found」，
 * 然后怀疑整个项目是不是坏的。
 *
 * 本仓已经踩过同类问题两次：
 * - `-Dconsole-build-skip=true` 参数名写错（真实是 `console.build.skip`），被静默忽略；
 * - `cd ../` 少一层，导致 `MissingProjectException`。
 *
 * 两者都是「照着 README 做，第一步就挂」。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>README 里每个 `npm run <script>` 必须在 package.json 的 scripts 里存在；</li>
 *   <li>README 里每个 `node scripts/<file>.mjs` 必须真实存在；</li>
 *   <li>`npm run` 的提取必须用**完整名字**（含 `:`），否则会把 `design-review:sheet`
 *       截断成 `design` 造成误报——这是本守卫第一版的 bug。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const REPO = join(CONSOLE, '..', '..');

const pkg = JSON.parse(readFileSync(join(CONSOLE, 'package.json'), 'utf8'));
const scripts = new Set(Object.keys(pkg.scripts || {}));

/** 从文本里提取 `npm run <name>`。name 允许字母数字、连字符、冒号。 */
function extractNpmRun(text) {
  return [...new Set([...text.matchAll(/npm run ([a-z][a-z0-9:-]*)/gi)].map((m) => m[1]))];
}

/** 从文本里提取 `node scripts/<file>.mjs`。 */
function extractNodeScripts(text) {
  return [...new Set([...text.matchAll(/node\s+(scripts\/[a-z0-9-]+\.mjs)/gi)].map((m) => m[1]))];
}

const docs = {
  'README.md': readFileSync(join(REPO, 'README.md'), 'utf8'),
  'README_EN.md': readFileSync(join(REPO, 'README_EN.md'), 'utf8'),
  'docs/DESIGN-SYSTEM.md': readFileSync(join(REPO, 'docs', 'DESIGN-SYSTEM.md'), 'utf8'),
};

test('README 里每个 `npm run <script>` 都必须真实存在', () => {
  const offenders = [];
  for (const [name, text] of Object.entries(docs)) {
    for (const script of extractNpmRun(text)) {
      if (!scripts.has(script)) offenders.push(`${name}: npm run ${script}`);
    }
  }
  assert.deepEqual(
    offenders,
    [],
    '这些命令在文档里写了但 package.json 里没有——读者复制执行会 command not found：\n'
      + offenders.join('\n'),
  );
});

test('文档里每个 `node scripts/*.mjs` 都必须真实存在', () => {
  const offenders = [];
  for (const [name, text] of Object.entries(docs)) {
    for (const rel of extractNodeScripts(text)) {
      if (!existsSync(join(CONSOLE, rel))) offenders.push(`${name}: node ${rel}`);
    }
  }
  assert.deepEqual(
    offenders,
    [],
    '这些脚本在文档里被引用但文件不存在：\n' + offenders.join('\n'),
  );
});

test('提取逻辑必须取完整脚本名（含冒号），不能截断', () => {
  // 防本守卫自己退化：`design-review:sheet` 必须完整提取成 `design-review:sheet`
  const sample = 'npm run design-review:sheet 和 npm run preflight:ci:fast';
  const got = extractNpmRun(sample);
  assert.ok(
    got.includes('design-review:sheet'),
    '提取 `design-review:sheet` 失败（得到 ' + JSON.stringify(got) + '）——'
      + '正则若不含冒号会把名字截断成 `design` 造成误报',
  );
  assert.ok(got.includes('preflight:ci:fast'), '多级冒号的脚本名必须完整提取');
});

test('package.json 里每个 verify/design-review 脚本都必须有对应文件或命令', () => {
  // 反向检查：脚本名指向的东西不该是空壳
  const verifyScripts = [...scripts].filter((s) => /^verify:|^design-review/.test(s));
  assert.ok(verifyScripts.length >= 5, `只有 ${verifyScripts.length} 个验证脚本，可能被误删`);
  for (const s of verifyScripts) {
    const cmd = pkg.scripts[s];
    assert.ok(
      typeof cmd === 'string' && cmd.trim().length > 0,
      `脚本 ${s} 是空的`,
    );
    // 若命令里引用了 node scripts/xxx.mjs，该文件必须存在
    for (const rel of extractNodeScripts(cmd)) {
      assert.ok(
        existsSync(join(CONSOLE, rel)),
        `脚本 ${s} 引用了不存在的 ${rel}`,
      );
    }
  }
});
