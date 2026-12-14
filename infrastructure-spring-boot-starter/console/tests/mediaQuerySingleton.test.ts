/*
 * 断点订阅单源契约（2026-12-02）：
 * Connections（≤600）/ Sources（≥1181）/ ResourceLocator（≤640）曾各写一份
 * useState + matchMedia + addEventListener 的手工订阅。机制同构、仅查询串不同；
 * 且 ResourceLocator 那份只在 useMemo 里读一次 matches，**跨断点列集不刷新**。
 * 现统一走 hooks/useMediaQuery：matchMedia 只允许出现在该文件里。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';

const SRC = new URL('../src/', import.meta.url);
const read = (url: URL) => stripComments(readFileSync(url, 'utf8'));
const files = readdirSync(SRC, { recursive: true })
  .map((p) => String(p).replace(/\\/g, '/'))
  .filter((p) => /\.(tsx?|jsx?)$/.test(p) && !p.endsWith('.d.ts'))
  .map((rel) => ({ rel, url: new URL(rel, SRC) }));

test('matchMedia 只在 hooks/useMediaQuery.ts 出现', () => {
  const users = files.filter(({ url }) => read(url).includes('matchMedia('));
  assert.deepEqual(users.map((f) => f.rel), ['hooks/useMediaQuery.ts'],
    `matchMedia 出现多源：${users.map((f) => f.rel).join(', ')}`);
  const hook = read(new URL('../src/hooks/useMediaQuery.ts', import.meta.url));
  assert.match(hook, /export function useMediaQuery\(query: string\): boolean/);
  assert.match(hook, /addEventListener\('change'/, '未订阅断点变化（跨断点不刷新）');
  assert.match(hook, /removeEventListener\('change'/, '卸载未解绑监听（泄漏）');
  assert.match(hook, /\}, \[query\]\);/, 'query 变化未重新订阅');
});

test('三页断点判据都走共享钩子，不再内联手写', () => {
  const hosts: Array<[string, RegExp]> = [
    ['pages/ConnectionsPage.tsx', /const compactLayout = useMediaQuery\('\(max-width: 600px\)'\);/],
    ['pages/ResourceLocatorPage.tsx', /const compactViewport = useMediaQuery\('\(max-width: 640px\)'\);/],
    ['pages/SourcesPage.tsx', /const wideLayout = useMediaQuery\('\(min-width: 1181px\)'\);/],
  ];
  for (const [rel, pattern] of hosts) {
    const src = rel === 'pages/ConnectionsPage.tsx'
      ? connectionsImplementationSource()
      : rel === 'pages/ResourceLocatorPage.tsx'
        ? resourceLocatorImplementationSource()
        : read(new URL(`../src/${rel}`, import.meta.url));
    assert.match(src, pattern, `${rel} 断点判据未走 useMediaQuery`);
    assert.doesNotMatch(src, /matchMedia\(/, `${rel} 仍在手写 matchMedia 订阅`);
  }
});

test('资源目录 compact 判据随断点变化重算（mem 依赖含它）', () => {
  const src = resourceLocatorImplementationSource();
  assert.match(src, /compact: compactViewport,/, '列装配仍读一次性 matches');
  assert.match(src, /\[compactViewport, copySafeIdentifier/, 'useMemo 依赖缺 compactViewport（跨断点列集不刷新）');
});
