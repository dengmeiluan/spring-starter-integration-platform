import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';

/**
 * 表内查找命中底色的单源守卫（2026-12-03；2026-12-07 收归 console-table.css 唯一表样式层）。
 *
 * <p>事故现场：引擎对所有表注入 find-hit / find-hit-current 行类，但底色曾散落在
 * 连接/资源两页的 CSS 里——收编后必须统一在唯一表格样式层 `console-table.css`
 * 定义一次（--console-find-hit-bg / --console-find-hit-current-bg + .find-hit 行底），
 * 其他任何页面 CSS 不得再写裸 color-mix 或复制 .find-hit 规则。</p>
 */
const read = (file: string) => readFileSync(new URL(file, import.meta.url), 'utf8');

/** find-hit 行上声明 --row-bg、却没有引用引擎令牌的「裸色值」行。 */
const rawColorLines = (css: string) => css.split('\n').filter((line) => (
  line.includes('.find-hit') && line.includes('--row-bg') && !line.includes('var(--console-find-hit')
));

test('console-table.css 是命中底色令牌与 .find-hit 规则的唯一定义点', () => {
  const tableCss = read('../src/styles/console-table.css');
  assert.match(tableCss, /--console-find-hit-bg:\s*color-mix\(in srgb, var\(--qh-primary\) \d+%/);
  assert.match(tableCss, /--console-find-hit-current-bg:\s*color-mix\(in srgb, var\(--qh-primary\) \d+%/);
  assert.match(tableCss, /\.find-hit\s*\{\s*--row-bg:\s*var\(--console-find-hit-bg\)/);
  assert.match(tableCss, /\.find-hit-current\s*\{\s*--row-bg:\s*var\(--console-find-hit-current-bg\)/);
});

test('其他页面样式文件零复制 .find-hit 规则、零裸 color-mix 色值', () => {
  const stylesDir = new URL('../src/styles/', import.meta.url);
  for (const name of readdirSync(stylesDir)) {
    if (!name.endsWith('.css') || name === 'console-table.css') continue;
    const css = read(`../src/styles/${name}`);
    assert.equal(rawColorLines(css).length, 0, `${name} 仍有裸 color-mix 的 find-hit 行底`);
    assert.doesNotMatch(css, /\.find-hit\b/, `${name} 复制了 .find-hit 规则（应由 console-table.css 独占）`);
    assert.doesNotMatch(css, /--console-find-hit/, `${name} 重复声明或覆写了 --console-find-hit 令牌`);
  }
});

test('守卫带牙：旧写法（裸 color-mix）必须被判违规', () => {
  const legacy = '.x .ant-table-tbody > tr.ant-table-row.find-hit { --row-bg: color-mix(in srgb, var(--qh-primary) 8%, transparent); }';
  assert.equal(rawColorLines(legacy).length, 1);
});
