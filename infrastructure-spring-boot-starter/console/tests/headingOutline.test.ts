import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

/**
 * **每个页面文档必须有恰好一个 h1，且标题层级不跳级**。
 *
 * <p>2026-11-19 用 CDP 的无障碍树（`Accessibility.getFullAXTree`）实测发现：整站
 * **一个 h1 都没有**——页标题写的是 `Typography.Title level={4}`，渲染成 `<h4>`，
 * 于是读屏按标题导航时第一级就是「四级标题」，用户会以为上面还有三层没读。
 * 平台链接页更糟：h1 之后直接 h5（分组标题 `level={5}`），跳了三级。
 *
 * <p>字号一直是 CSS 显式声明的（`.page-masthead-title` 带 `!important`），所以**改级别
 * 不动视觉**——实测六页改完仍是 24px/600、1 个 h1、零跳级。
 *
 * <p>这条守卫守的是源码形态：页标题必须 `level={1}`，工作台标题必须 `level={2}`。
 * 它不能代替无障碍树那条实测判据（那是运行时事实），但能拦住回退。
 */

const SRC = new URL('../src/', import.meta.url);
const PAGES = join(SRC.pathname.replace(/^\/([A-Za-z]:)/, '$1'), 'pages');
const COMPONENTS = join(SRC.pathname.replace(/^\/([A-Za-z]:)/, '$1'), 'features', 'connections');

const read = (path) => readFileSync(path, 'utf8');

test('每个页面标题都是 h1（level={1}），不许再用 level={4}', () => {
  const files = [
    ...readdirSync(PAGES).filter((name) => name.endsWith('.tsx')).map((name) => join(PAGES, name)),
    join(COMPONENTS, 'ConnectionPageChrome.tsx'),
  ];
  const offenders = [];
  let mastheads = 0;
  for (const file of files) {
    const source = read(file);
    for (const match of source.matchAll(/<Typography\.Title level=\{(\d)\} className="page-masthead-title"/g)) {
      mastheads += 1;
      if (match[1] !== '1') offenders.push(`${file.split(/[\\/]/).pop()} → level={${match[1]}}`);
    }
  }
  assert.ok(mastheads >= 5, `只找到 ${mastheads} 处页标题，解析可能失效`);
  assert.deepEqual(offenders, [], `这些页标题不是 h1：${offenders.join(' / ')}`);
});

test('MCP 工作台标题是 h2，不是 h5', () => {
  const source = read(join(PAGES, 'McpAccessPage.tsx'));
  assert.match(source, /level=\{2\} className="mcp-stage-title"/, '工作台标题不是 h2');
  assert.ok(!/level=\{5\} className="mcp-stage-title"/.test(source), '工作台标题又退回 h5');
});

test('平台链接的分组标题是 h2，不是 h5', () => {
  const source = read(join(PAGES, 'PlatformLinksPage.tsx'));
  // R159-P1 随迁：分组标题挂了 title={group.group || '未分组'}（截断兜底），
  // 断言只认 level={2} 的语义，属性段用 [^>]* 放行（同 mcc 工作台断言的宽口径）。
  assert.match(source, /<Typography\.Title level=\{2\}[^>]*>\s*\n\s*\{group\.group/, '分组标题不是 h2');
});
