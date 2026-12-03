import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 表内查找命中底色的单源守卫（2026-12-03）。
 *
 * <p>事故现场：引擎对所有表注入 find-hit / find-hit-current 行类，但底色只写在
 * 连接/资源两页的 CSS 里——config-center 收编引擎后类还在、样式没了，Ctrl+F
 * 命中行只有游标没有视觉反馈；MCP 审计/来源/管线三页同样从未有过底色。</p>
 *
 * <p>判据：色值只在 polish.css 定义一次（--console-find-hit-bg /
 * --console-find-hit-current-bg）；任何页面 CSS 的 find-hit 行只能引用令牌，
 * 不得再写裸 color-mix 色值。</p>
 */
const read = (file: string) => readFileSync(new URL(file, import.meta.url), 'utf8');

/** find-hit 行上声明 --row-bg、却没有引用引擎令牌的「裸色值」行。 */
const rawColorLines = (css: string) => css.split('\n').filter((line) => (
  line.includes('.find-hit') && line.includes('--row-bg') && !line.includes('var(--console-find-hit')
));

test('引擎令牌是命中底色的唯一定义点', () => {
  const polish = read('../src/styles/polish.css');
  assert.match(polish, /--console-find-hit-bg:\s*color-mix\(in srgb, var\(--qh-primary\) 8%/);
  assert.match(polish, /--console-find-hit-current-bg:\s*color-mix\(in srgb, var\(--qh-primary\) 18%/);
});

test('窗口化两表只引用令牌，不再自带色值', () => {
  for (const file of ['../src/styles/connections.css', '../src/styles/resource-locator.css']) {
    const css = read(file);
    assert.equal(rawColorLines(css).length, 0, `${file} 仍有裸 color-mix 的 find-hit 行底`);
    const hitLines = css.split('\n').filter((line) => line.includes('.find-hit') && line.includes('--row-bg'));
    assert.ok(hitLines.length >= 2, `${file} 找不到 find-hit/find-hit-current 行底声明`);
  }
});

test('守卫带牙：旧写法（裸 color-mix）必须被判违规', () => {
  const legacy = '.x .ant-table-tbody > tr.ant-table-row.find-hit { --row-bg: color-mix(in srgb, var(--qh-primary) 8%, transparent); }';
  assert.equal(rawColorLines(legacy).length, 1);
});
