import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';

/**
 * 命中导航单一实现契约（2026-12-02 首次收编；2026-12-07 并入唯一表内检索钩子 useTableSearch）。
 *
 * <p>连接中心与资源中心此前各写一份命中游标与滚动定位，后并入 useHitNavigation；
 * 2026-12-07 随唯一表格引擎 ConsoleTable 进一步收归 `components/table/useTableSearch.ts`
 * 独占，统一消费 `utils/table-core/hitCursor.ts` 的 `prevCursor`/`nextCursor`/`clampCursor`。
 * 本测试盯住「页面不再各自实现命中导航」「全站只有 useTableSearch 一处消费游标算法」。</p>
 */
const SRC = new URL('../src/', import.meta.url);
const read = (file: string) => (file === 'pages/ConnectionsPage.tsx'
  ? connectionsImplementationSource()
  : file === 'pages/ResourceLocatorPage.tsx'
    ? resourceLocatorImplementationSource()
    : stripComments(readFileSync(new URL(file, SRC), 'utf8')))
  .replace(/\r\n/g, '\n');

test('两页均走 ConsoleTable 内置检索导航，不再本地写命中导航', () => {
  for (const file of ['pages/ConnectionsPage.tsx', 'pages/ResourceLocatorPage.tsx']) {
    const source = read(file);
    assert.doesNotMatch(source, /capMatched\(/, `${file}：还本地做命中封顶`);
    assert.doesNotMatch(source, /const scrollHitRowIntoView = useCallback/, `${file}：还本地写滚动定位`);
    assert.doesNotMatch(source, /const goToHit = useCallback/, `${file}：还本地写游标跳转`);
    assert.doesNotMatch(source, /\b(prevCursor|nextCursor|clampCursor)\(/, `${file}：还在页面侧直接调游标算法`);
  }
  assert.match(read('features/connections/ConnectionsTable.tsx'), /<ConsoleTable<InfrastructureConnectionVO>/);
  assert.match(resourceLocatorImplementationSource(), /<ConsoleTable<InfrastructureResourceGroupVO>/);
});

test('useTableSearch 是全站唯一消费 prevCursor/nextCursor/clampCursor 的导航源', () => {
  const hook = read('components/table/useTableSearch.ts');
  assert.match(hook, /prevCursor\(Math\.max\(current, 1\), hitCount\)/);
  assert.match(hook, /nextCursor\(current, hitCount\)/);
  assert.match(hook, /clampCursor\(current, hitCount\)/);

  const consumers = readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx?$/.test(p) && p !== 'utils/table-core/hitCursor.ts')
    .filter((rel) => /\b(prevCursor|nextCursor|clampCursor)\(/.test(read(rel)));
  assert.deepEqual(
    consumers,
    ['components/table/useTableSearch.ts'],
    `hitCursor 游标算法只允许由 useTableSearch 独占消费：${consumers.join(', ')}`,
  );
});
