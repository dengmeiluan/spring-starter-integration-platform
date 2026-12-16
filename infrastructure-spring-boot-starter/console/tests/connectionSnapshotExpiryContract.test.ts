import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 快照过期**单点判定**守卫（2026-11-14）。
 *
 * 背景：同一段「过期了要做什么」原来写了两遍（进入页面时若已过期一遍、缓存到期定时器一遍），
 * **一字不差**。重复的代价不是行数而是**漏改**：将来多一步清理，只改一处就会变成
 * 「刚进页面过期是好的，挂着挂着过期就漏了」——这种不对称 bug 最难查。
 *
 * 本守卫钉四件事：
 * 1. 两条触发路径共用同一个 `handleExpired`；
 * 2. 定时器延迟不为负（已过期时 `Math.max(0, …)`）；
 * 3. 同一过期周期只处理一次（`expiredRef` 守卫），且新周期复位；
 * 4. 定时器在 effect 清理里取消。
 */
const hook = readFileSync(
  new URL('../src/hooks/useConnectionSnapshotExpiry.ts', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

const page = connectionsImplementationSource().replace(/\r\n/g, '\n');

test('两条触发路径共用同一个回调（合并的成果）', () => {
  assert.match(hook, /if \(!cacheExpiresAt \|\| isSecretExpired\(cacheExpiresAt\)\) \{\s*\n\s*handleExpired\(\);/);
  assert.match(hook, /window\.setTimeout\(handleExpired,/);
  // 页面只有一处过期清理（不是两遍）
  assert.equal(
    (page.match(/discardPreflightOnSnapshotExpiry\(\);/g) || []).length,
    1,
    '过期清理必须只有一处——两处就是又分叉了',
  );
});

test('定时器延迟不为负，且同一周期只处理一次', () => {
  assert.match(hook, /Math\.max\(0, expiresAtMs - Date\.now\(\)\)/);
  assert.match(hook, /if \(expiredRef\.current\) \{\s*\n\s*return;\s*\n\s*\}/);
  assert.match(hook, /expiredRef\.current = true;/);
  // 新周期复位，否则第二次到期会被静默吞掉
  assert.match(hook, /expiredRef\.current = false;/);
});

test('定时器在 effect 清理里取消（不留悬挂回调）', () => {
  assert.match(hook, /return \(\) => window\.clearTimeout\(timer\);/);
});

test('未过期时复位过期态（语义与合并前一致）', () => {
  assert.match(page, /if \(cacheExpiresAt && !isSecretExpired\(cacheExpiresAt\)\) \{\s*\n\s*setSnapshotExpired\(false\);/);
});
