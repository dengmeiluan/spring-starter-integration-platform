/*
 * 状态点单源契约（2026-12-02 收敛）：
 * 曾 3 处同构本地函数（scanBadgeDotClass / connectivityDotClass / scanDotClass）
 * 各自拼 `infra-dot[-tone]`，另有 5 处内联 <i className=…>。现：
 *  - 类名拼装只在 components/infraDot.ts（infraDotClass）；
 *  - <i> 渲染只在 components/StatusDot.tsx（StatusDot）；
 *  - 各域只保留自己的 tone→档位映射（error→err / unknown→灰），词表不同、拼装同源。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const read = (url: URL) => stripComments(readFileSync(url, 'utf8'));

const SRC = new URL('../src/', import.meta.url);
const files = readdirSync(SRC, { recursive: true })
  .map((p) => String(p).replace(/\\/g, '/'))
  .filter((p) => /\.(tsx?|jsx?)$/.test(p) && !p.endsWith('.d.ts'))
  .map((rel) => ({ rel, url: new URL(rel, SRC) }));

test('infra-dot 类名拼装只在 components/infraDot.ts 一处', () => {
  const assemblers = files.filter(({ url }) => {
    const src = read(url);
    return /`infra-dot\s+infra-dot-\$\{/.test(src);
  });
  assert.deepEqual(assemblers.map((f) => f.rel), ['components/infraDot.ts'],
    `类名拼装出现多源：${assemblers.map((f) => f.rel).join(', ')}`);
  const dot = read(new URL('../src/components/infraDot.ts', import.meta.url));
  assert.match(dot, /return modifier \? `infra-dot infra-dot-\$\{modifier\}` : 'infra-dot';/);
});

test('<i className="infra-dot"> 只在 components/StatusDot.tsx 渲染', () => {
  // 三种手写形态都要咬住（2026-12-02 负控补盲）：模板字面量 `infra-dot${…}`、
  // 共享拼装 infraDotClass(、以及字符串字面量 className="infra-dot…"——
  // 此前只认前两种，手写字符串字面量可整页逃逸。
  const raw = files.filter(({ url }) => {
    const src = read(url);
    return /<i\s+className=(?:\{[^}]*?(?:`infra-dot|infraDotClass\()|"[^"]*\binfra-dot\b)/.test(src);
  });
  assert.deepEqual(raw.map((f) => f.rel), ['components/StatusDot.tsx'],
    `状态点 <i> 渲染出现多源：${raw.map((f) => f.rel).join(', ')}`);
  const dot = read(new URL('../src/components/StatusDot.tsx', import.meta.url));
  assert.match(dot, /<i className=\{`\$\{infraDotClass\(tone\)\}\$\{spacing \? '' : ' is-tight'\}`\} aria-hidden="true" \/>/);
});

test('各域档位映射保留且已委托共享渲染（8 个宿主；MCP 状态统一走 SemanticTag）', () => {
  const hosts: Array<[string, RegExp]> = [
    ['components/SemanticTag.tsx', /<StatusDot tone=\{scanBadgeDotTone\(presentation\.tone\)\} \/>/],
    ['features/resource-locator/ResourceDistributionDrawers.tsx', /<StatusDot \/>/],
    ['features/resource-locator/ScanTimeline.tsx', /<StatusDot tone=\{dotTone\} \/>/],
    ['pages/SourcesPage.tsx', /<StatusDot tone=\{scanDotTone\(item\.scanStatus\)\} \/>/],
    ['pages/ConnectionsPage.tsx', /<StatusDot tone=\{connectivityDotTone\(record\.connectivityStatus\)\} \/>/],
    ['pages/ResourceLocatorPage.tsx', /<StatusDot tone=\{dot \|\| undefined\} \/>/],
    ['components/ResourceDetailPanels.tsx', /<StatusDot tone=\{tone\} \/>/],
    ['components/ResourceCloudLiveSection.tsx', /<StatusDot tone=\{online \? 'ok' : 'warn'\} \/>/],
  ];
  for (const [rel, pattern] of hosts) {
    const src = rel === 'pages/ConnectionsPage.tsx'
      ? connectionsImplementationSource()
      : rel === 'pages/ResourceLocatorPage.tsx'
        ? resourceLocatorImplementationSource()
        : read(new URL(`../src/${rel}`, import.meta.url));
    assert.match(src, pattern, `${rel} 状态点未走共享 StatusDot`);
    assert.doesNotMatch(src, /<i className=\{`infra-dot|<i className=\{infraDotClass/, `${rel} 仍有内联状态点渲染`);
  }
  const distDrawers = read(new URL('../src/features/resource-locator/ResourceDistributionDrawers.tsx', import.meta.url));
  assert.match(distDrawers, /<ScanStatusBadge status=\{orphan\.scanStatus\} \/>/, 'ResourceDistributionDrawers 孤儿状态未委托 ScanStatusBadge');
  const mcp = mcpAccessImplementationSource();
  assert.match(mcp, /<SemanticTag tone=\{status\.tone\}>/, 'MCP 密钥状态未统一走 SemanticTag');
});

test('不允许第二套状态点类：mcp-dot 必须绝迹（源码与样式都算）', () => {
  // 2026-12-03：.mcp-dot 与 .infra-dot 尺寸/圆角/色档逐属性相同，只在 MCP 页存活——
  // 典型「同一职责第二套实现」。收编后任何一处回潮（JSX 或 CSS）都判违规。
  const sources = files.filter(({ url }) => read(url).includes('mcp-dot'));
  assert.deepEqual(sources.map((f) => f.rel), [], `mcp-dot 回潮：${sources.map((f) => f.rel).join(', ')}`);
  const cssDir = new URL('../src/styles/', import.meta.url);
  const css = readdirSync(cssDir)
    .map((name) => readFileSync(new URL(name, cssDir), 'utf8'))
    .join('\n');
  assert.doesNotMatch(css, /\.mcp-dot\b/, '样式层又定义了 .mcp-dot');
});
