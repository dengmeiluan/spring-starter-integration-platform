import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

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
    // 2026-12-02：页头骨架收编到 components/PageMasthead（唯一渲染点，内部固定 h1）。
    // 页面改用 <PageMasthead /> 后不再有内联标题，也算达标——但要保证它没有仍手写
    // 非 h1 的 page-masthead-title。两路都数进 mastheads。
    if (/<PageMasthead[\s>]/.test(source)) {
      mastheads += 1;
    }
    for (const match of source.matchAll(/<Typography\.Title level=\{(\d)\} className="page-masthead-title"/g)) {
      mastheads += 1;
      if (match[1] !== '1') offenders.push(`${file.split(/[\\/]/).pop()} → level={${match[1]}}`);
    }
  }
  // 唯一渲染点自己必须是 h1。
  const primitive = read(join(SRC.pathname.replace(/^\/([A-Za-z]:)/, '$1'), 'components', 'PageMasthead.tsx'));
  assert.match(primitive, /<Typography\.Title level=\{1\} className="page-masthead-title"/, 'PageMasthead 没有产出 h1');
  assert.doesNotMatch(primitive, /level=\{4\}/, 'PageMasthead 退回 level={4}');
  assert.ok(mastheads >= 5, `只找到 ${mastheads} 处页标题，解析可能失效`);
  assert.deepEqual(offenders, [], `这些页标题不是 h1：${offenders.join(' / ')}`);
});

test('MCP 工作台标题是 h2，不是 h5', () => {
  const source = mcpAccessImplementationSource();
  assert.match(source, /level=\{2\} className="mcp-stage-title"/, '工作台标题不是 h2');
  assert.ok(!/level=\{5\} className="mcp-stage-title"/.test(source), '工作台标题又退回 h5');
});

test('平台链接页无 h5 跳级标题（已重构为横向列头 ConsoleTable + 顶部分组胶囊条）', () => {
  const source = read(join(PAGES, 'PlatformLinksPage.tsx'));
  assert.doesNotMatch(source, /<Typography\.Title level=\{5\}/, '平台链接页不得回退到 h5 跳级标题');
  assert.match(source, /<ConsoleTable<InfrastructurePlatformLinkVO>/, '平台链接页应走横向列头 ConsoleTable');
});

test('页头骨架（page-masthead-main / title-row / subtitle）只在 PageMasthead 一处渲染', () => {
  // 六个页面此前各自手写同一套骨架；收编后任何 .tsx 都不得再手拼。
  const root = join(SRC.pathname.replace(/^\/([A-Za-z]:)/, '$1'));
  const offenders: string[] = [];
  const walk = (dir: string) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name);
      if (entry.isDirectory()) { walk(full); continue; }
      if (!entry.name.endsWith('.tsx')) continue;
      if (full.split('\\').join('/').endsWith('/components/PageMasthead.tsx')) continue;
      if (/className="page-masthead-main"/.test(read(full))) {
        offenders.push(full.replace(/.*[\\/]src[\\/]/, 'src/').split('\\').join('/'));
      }
    }
  };
  walk(root);
  assert.deepEqual(offenders, [], `这些文件又手写了页头骨架：${offenders.join(', ')}——请用 components/PageMasthead`);
});
