import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * **「谁在什么时候作废已揭示凭据」契约**（2026-11-22 写于解耦之前，行为零改动）。
 *
 * <h3>为什么先写这条</h3>
 * 诊断发现：`secretActions` 是页面最大的耦合中心（入度 9），而被当成**通用解绑器**使用——
 * `refreshList` / `changeFilter` / `closeDrawer` / `selectConnection` 四个方法实现**完全相同**
 * （都是 `invalidate`），差别只在**调用方想表达什么**。
 *
 * 要解耦就得改这些调用点，而改之前必须先钉住**现在到底是什么行为**。本文件把这个行为
 * 逐条写死：谁、在什么时机、作废到哪个粒度。将来无论把作废动作搬到哪个 hook 里，
 * **这张表不许变**——变了就是行为变更，需要单独评审。
 */
const page = connectionsImplementationSource().replace(/\r\n/g, '\n');

const factory = readFileSync(
  new URL('../src/features/connections/connectionSecretActions.ts', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

/** 页面上每一次作废调用，连同它所在的上下文（用行号附近的注释/函数名做锚）。 */
function invalidations() {
  const lines = page.split('\n');
  const hits = [];
  // 2026-11-14：调用点已从「底层方法名」改成「具名动词」（说的是为什么清，不是清一下）。
  // 动词与底层方法的对应见 hooks/useConnectionSecretActions.ts 的表。
  const verbs = 'invalidateForSnapshotExpiry|invalidateForReload|invalidateForFilterChange|'
    + 'invalidateForSelectionChange|invalidateAll';
  const pattern = new RegExp(`secretActions\\.(${verbs})\\(`);
  for (let i = 0; i < lines.length; i += 1) {
    const match = pattern.exec(lines[i]);
    if (match) hits.push({ index: i + 1, method: match[1], line: lines[i].trim() });
  }
  return hits;
}

test('作废粒度表：五个动词各自被谁调用（少了 = 泄漏凭据；多了 = 乱清）', () => {
  const hits = invalidations();
  const byVerb = {};
  for (const hit of hits) byVerb[hit.method] = (byVerb[hit.method] || 0) + 1;

  // 这张表是**现状的精确快照**。任何一项变化都必须解释「为什么该变」。
  // invalidateForSnapshotExpiry ×1：两条触发路径（进入即过期 / 挂着的定时器到期）
  //   已合并到 useConnectionSnapshotExpiry 的单一 onExpired。
  // invalidateForReload ×5：
  //   列表重载 / 任务终态 / 长任务启动前 / 取消任务 / 幂等清理器 disposeExportSecrets
  //   ——导出那两处（下载回调 + finally 兜底）已合并成幂等清理器，故调用点少一处，
  //   **清理次数没变**（一次执行仍清一次，由 disposed 标记保证）。
  // invalidateForFilterChange ×1 / invalidateForSelectionChange ×1 / invalidateAll ×1
  assert.deepEqual(
    byVerb,
    {
      invalidateForSnapshotExpiry: 1,
      invalidateForReload: 5,
      invalidateForFilterChange: 1,
      invalidateForSelectionChange: 1,
      invalidateAll: 1,
    },
    `作废调用点数量变了：${JSON.stringify(byVerb)}——这等于改了「什么时机丢凭据」的行为`,
  );
});

test('四个方法在当前实现里等价（都是 invalidate），所以解耦可以逐步进行', () => {
  for (const method of ['selectConnection', 'refreshList', 'changeFilter', 'closeDrawer']) {
    const block = new RegExp(`${method}\\([^)]*\\) \\{\\s*\\n\\s*invalidate\\([^)]*\\);\\s*\\n\\s*\\}`).exec(factory);
    assert.ok(block, `${method} 的实现不再是「只调 invalidate」——解耦假设不再成立，需重新评估`);
  }
});

test('作废必然连带取消计时器并清空已揭示集合（不得只清一半）', () => {
  assert.match(factory, /const invalidate = \(nextConnectionId: string \| null\) => \{\s*\n\s*generation \+= 1;\s*\n\s*selectedConnectionId = nextConnectionId;\s*\n\s*cancelAllTimers\(\);\s*\n\s*if \(mounted\) \{\s*\n\s*dependencies\.updateRevealed\(\(\) => \(\{\}\)\);/);
});

test('卸载也是作废：generation 递增 + 清选中 + 取消全部计时器', () => {
  assert.match(factory, /unmount\(\) \{\s*\n\s*mounted = false;\s*\n\s*generation \+= 1;\s*\n\s*selectedConnectionId = null;\s*\n\s*cancelAllTimers\(\);/);
});

test('单字段隐藏只丢那一个字段（不得顺手全清）', () => {
  assert.match(factory, /hide\(field: string\) \{\s*\n\s*discardRevealed\(field\);/);
  // discardRevealed 只删 current[field]，不整体重置
  assert.match(factory, /const discardRevealed = \(field: string\) => \{/);
  assert.match(factory, /delete next\[field\]/);
});
