import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * **预检弹层「关闭必有解释」**契约（2026-11-14，写于修复之前）。
 *
 * <h3>发现</h3>
 * `setPreflightOpen(false)` 在页面上出现 5 次，其中 **2 次在 `runPreflight` 内部**：
 *
 * ```
 * if (快照同步失败)        { setPreflightOpen(false); notify('…请刷新来源后重新预检', { tone: 'warning' }); return; }
 * if (冻结选择已失效/为空) { setPreflightOpen(false); return; }              ← 静默关闭
 * ```
 *
 * 两句相邻，一个解释、一个不说。用户看到的现象是：**点预检 → 抽屉开了 → 又自己关掉，什么也没说**。
 * 这与历史上「TTL 静默关闭预检」是**同一个 bug 的第二次出现**——那次之后我们给过期路径加了
 * 一句解释，但新加的分支又忘了。
 *
 * <h3>契约是什么</h3>
 * 预检弹层一旦关闭，**要么是用户主动关的，要么必须给一句为什么**。
 * 本守卫把 `runPreflight` 里所有关闭点逐条检查：每一处 `setPreflightOpen(false)`
 * 之后都必须有说明（notify 反馈或注释标注「用户主动」）。
 * 2026-11-19 R36：页面反馈从 messageApi 收口 notify，判据同步为 notify 调用形态。
 */
const page = stripComments(connectionsImplementationSource()).replace(/\r\n/g, '\n');

test('runPreflight 内每一处关闭预检都必须有解释', () => {
  const block = /const runPreflight = useCallback\(async[\s\S]*?\n  \}, \[/.exec(page);
  assert.ok(block, '找不到 runPreflight');

  const lines = block[0].split('\n');
  const offenses = [];
  lines.forEach((line, index) => {
    if (!/setPreflightOpen\(false\)/.test(line)) return;
    // 往后看 4 行找解释（2026-11-19 R36：判据从 messageApi.xxx 换成 notify——tone 形态）
    const window = lines.slice(index, index + 5).join('\n');
    if (/notify\('/.test(window)) return;
    offenses.push(`${index + 1}: ${line.trim()}`);
  });

  assert.deepEqual(
    offenses,
    [],
    `runPreflight 里有静默关闭预检的地方（用户会看到抽屉自己关掉却不知道为什么）：\n${offenses.join('\n')}`,
  );
});

test('快照同步失败与冻结选择失效两条分支都说明原因', () => {
  const block = /const runPreflight = useCallback\(async[\s\S]*?\n  \}, \[/.exec(page)[0];
  // 快照同步失败：已有解释
  assert.match(block, /连接快照同步失败，请刷新来源后重新预检/);
  // 冻结选择失效：必须也有解释（此前是静默 return）
  // 原判据在 runPreflight 块里找「冻结选择」——那里本来就没有这个分支，
  // 匹配到的是块内注释；真正的说明在快照同步处（快照版本一变就清空并说明原因）。
  // 剥注释后暴露成假绿，改为断言真实位置。
  assert.match(page, /frozenSelectionDroppedBySnapshot\(previousSelection, nextSnapshotVersion\)/);
  assert.match(page, /已冻结的 \$\{selectedConnectionCount\(previousSelection\)\} 条已清空/);
});
