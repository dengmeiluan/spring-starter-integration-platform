import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { CONNECTION_DEFAULT_PAGE_SIZE, withPageSizeParam } from '../src/features/connections/connectionPager.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';

/**
 * 页长 URL 参数单源契约（2026-12-02）。
 * 页面与区域壳此前各写一份，默认页长 100 vs 20 漂移——本测试钉住唯一实现。
 */
const read = (file: string) => (file === 'pages/ConnectionsPage.tsx'
  ? connectionsImplementationSource()
  : stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')))
  .replace(/\r\n/g, '\n');

test('页面与区域壳都用 single-source withPageSizeParam', () => {
  const page = connectionsImplementationSource();
  assert.match(page, /import \{ withPageSizeParam \} from '[^']*connectionPager'/);
  assert.match(page, /import \{ CONNECTION_DEFAULT_PAGE_SIZE \} from '[^']*connectionPager'/);
  assert.doesNotMatch(page, /const withPageSizeParam = \(search/, '页面还本地定义 withPageSizeParam');
  assert.doesNotMatch(page, /const CONNECTION_DEFAULT_PAGE_SIZE = 100;/, '页面还本地定义默认页长');
  const region = read('features/connections/ConnectionTableRegion.tsx');
  assert.match(region, /import \{ withPageSizeParam \} from '\.\/connectionPager'/);
  assert.doesNotMatch(region, /function withPageSizeParam\(search/, '区域壳还本地定义 withPageSizeParam');
  assert.doesNotMatch(region, /if \(size === 20\)/, '区域壳还留着 20 的漂移口径');
});

test('withPageSizeParam：默认页长不写，非默认写 size，保留原参数', () => {
  assert.equal(CONNECTION_DEFAULT_PAGE_SIZE, 100);
  assert.equal(withPageSizeParam('a=1&b=2', 100), 'a=1&b=2');
  assert.equal(withPageSizeParam('a=1', 50), 'a=1&size=50');
  assert.equal(withPageSizeParam('', 20), 'size=20');
  assert.equal(withPageSizeParam('size=50&a=1', 20), 'size=20&a=1');
});
