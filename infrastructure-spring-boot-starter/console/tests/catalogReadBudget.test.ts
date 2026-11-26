import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

/*
 * 2026-11-26 首屏读预算契约：控制台 6 个「首屏/下一步」读调用必须带 2.6s 上限。
 * 依据：健康态实测 133–300ms（最坏 2.13s）；共享 PG 被挤住时服务端 5s 才失败，
 * 页面 7.3s 才出错误条（审计 FULL-STACK-AUDIT §6）。上限只加在读路径——
 * 写/长任务仍是 15s / 180s 两档，不能被顺手套上。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const source = readFileSync(join(HERE, '..', 'src', 'api', 'infrastructure.ts'), 'utf8');

const windowAfter = (anchor: string, size = 400): string => {
  const at = source.indexOf(anchor);
  assert.ok(at >= 0, `锚点不存在：${anchor}`);
  return source.slice(at, at + size);
};

test('首屏读预算：常量 2600ms 且只落在读路径', () => {
  assert.match(source, /export const CATALOG_READ_TIMEOUT_MS = 2600;/);
  assert.match(source, /const CATALOG_READ_CONFIG = \{ timeout: CATALOG_READ_TIMEOUT_MS \} as const;/);
});

test('首屏读预算：6 个调用点逐个带预算（缺一个就是一处 15s 转圈）', () => {
  const sites: Array<[string, string]> = [
    ['options', "'/infrastructure/resource-locator/options'"],
    ['search', "'/infrastructure/resource-locator/search'"],
    ['catalog-stats', "'/infrastructure/resource-locator/catalog-stats'"],
    ['sources', "'/infrastructure/resource-locator/sources'"],
    ['connections(list)', "request.post<unknown, InfrastructureConnectionListVO>('/infrastructure/connections', params"],
    ['connections(page)', "request.post<unknown, InfrastructureConnectionListVO>('/infrastructure/connections', query"],
  ];
  for (const [name, anchor] of sites) {
    assert.ok(windowAfter(anchor).includes('...CATALOG_READ_CONFIG'), `${name} 缺 2.6s 读预算`);
  }
});

test('首屏读预算：长任务/写路径不得被套上（负控）', () => {
  const stale = windowAfter("export function refreshStaleSources", 900);
  assert.ok(!stale.includes('CATALOG_READ_CONFIG'),
    '刷新陈旧来源会触发真实重扫，不得套首屏 2.6s 预算');
  const single = windowAfter("export function refreshInfrastructureResourceSingle", 600);
  assert.ok(!single.includes('CATALOG_READ_CONFIG'),
    '单资源刷新同样会触达中间件，不得套首屏 2.6s 预算');
});
