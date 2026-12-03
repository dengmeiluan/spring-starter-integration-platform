import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { HIT_CAP } from '../src/features/table-align/useHitNavigation.ts';

/**
 * 命中导航单一实现契约（2026-12-02「多套相同职责组件必须合并单一组件」）。
 *
 * <p>连接中心与资源中心此前各写一份同构接线：300 行封顶 → 命中 id 集 → count
 * 收缩钳制 → 滚动定位 → Enter/Shift+Enter 前后跳。现收进
 * features/table-align/useHitNavigation 一份；本测试盯住「不再长出第二份」，
 * 且封顶常量与游标回绕语义留在单源。</p>
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('两页均使用 useHitNavigation，且不再本地写命中导航', () => {
  for (const file of ['pages/ConnectionsPage.tsx', 'pages/ResourceLocatorPage.tsx']) {
    const source = read(file);
    assert.match(source, /import \{ useHitNavigation \} from '\.\.\/features\/table-align\/useHitNavigation'/, `${file}：未 import 共享钩子`);
    assert.doesNotMatch(source, /capMatched\(searchHitRows, 300\)/, `${file}：还本地做 300 封顶`);
    assert.doesNotMatch(source, /const scrollHitRowIntoView = useCallback/, `${file}：还本地写滚动定位`);
    assert.doesNotMatch(source, /const goToHit = useCallback/, `${file}：还本地写游标跳转`);
  }
});

test('钩子是唯一消费 prevCursor/nextCursor 的页面级导航源', () => {
  const hook = read('features/table-align/useHitNavigation.ts');
  assert.match(hook, /prevCursor\(Math\.max\(hitIdx, 1\), hitCount\)/);
  assert.match(hook, /nextCursor\(hitIdx, hitCount\)/);
  // 收缩钳制：count 变小时钳到新 count（保住「还在看的那条」）
  assert.match(hook, /current > hitCount \? hitCount : current/);
  assert.equal(HIT_CAP, 300, '命中封顶口径（es 同款 300）被改');
});
