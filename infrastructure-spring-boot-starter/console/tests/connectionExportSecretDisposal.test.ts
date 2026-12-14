import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 导出流程「一次执行只清一次凭据」守卫（2026-11-14，写于合并之前）。
 *
 * <h3>要保护的事实是什么</h3>
 * `executeExport` 里原来有两处作废：download 回调里的 `clearSecrets`，以及 `finally` 里的
 * `invalidateForReload`。**两处都在同一次导出里触发**（下载回调总在 finally 之前跑），
 * 所以用户可观察的行为是「清一次」——第二遍是空的。
 *
 * 但这两处**不能随手删**：
 * <ul>
 *   <li>`clearSecrets` 在**下载那一刻**清 —— 它保证「凭据文件落地后立刻从内存消失」；</li>
 *   <li>`finally` 在**任何结局**都清 —— 成功、失败、抛错。</li>
 * </ul>
 * 也就是说：只留 finally，下载与清理之间会拉开一个窗口；只留 clearSecrets，失败路径就不清了。
 * 因此合并的正确形状是**把 finally 里的清理挪到 clearSecrets，并让 finally 保证它一定跑过**，
 * 而不是简单删一处。
 *
 * 本守卫钉三件事（合并前后都必须成立）：
 * 1. 一次成功的导出**只清一次**（不重复作废）；
 * 2. 失败/抛错的导出**也清一次**（不能泄漏）；
 * 3. 清理必须发生在**下载动作之后**（文件落地 → 立刻清内存）。
 */
const page = connectionsImplementationSource().replace(/\r\n/g, '\n');

test('导出流程里作废只出现一处（重复作废是白做工，也会掩盖漏清）', () => {
  const exportBlock = /const executeExport = useCallback\(async[\s\S]*?\n  \}, \[/.exec(page);
  assert.ok(exportBlock, '找不到 executeExport');
  const body = exportBlock[0];
  // 2026-11-14：合并后 executeExport 里**不再直接**调 invalidateForReload，
  // 而是调幂等清理器 disposeExportSecrets（它内部才是那次作废）。
  // 断言从「字面调用一次」改成「同一件事只表达一次」：直接作废 0 次 + 幂等清理器 2 处调用
  // （下载那一刻一次、finally 兜底一次）——两处是**同一个幂等操作**，不是两次作废。
  assert.equal(
    (body.match(/secretActions\.invalidateForReload\(\)/g) || []).length,
    0,
    'executeExport 又直接调作废了——请走 disposeExportSecrets（幂等清理器）',
  );
  assert.equal(
    (body.match(/disposeExportSecrets\(\)/g) || []).length,
    2,
    'executeExport 里应有且仅有 2 处 disposeExportSecrets（下载时 + finally 兜底）',
  );
  // 幂等性：清理器自己必须守住「只清一次」
  assert.match(page, /const disposeExportSecrets = useCallback\(\(\) => \{\s*\n\s*if \(exportSecrets\.current\.disposed\) \{\s*\n\s*return;\s*\n\s*\}/);
  assert.match(page, /exportSecrets\.current\.disposed = true;/);
  // 每轮导出重新开口子
  assert.match(page, /exportSecrets\.current\.disposed = false;/);
});

test('清理保证在任何结局都跑过（下载回调之外还要有兜底）', () => {
  const exportBlock = /const executeExport = useCallback\(async[\s\S]*?\n  \}, \[/.exec(page)[0];
  // 要么 finally 直接清，要么 finally 调用一个「已清则跳过」的幂等清理
  assert.match(exportBlock, /\} finally \{[\s\S]{0,400}?(invalidateForReload\(\)|clearSecretForExport\(\)|disposeExportSecrets\()/,
    'finally 里没有兜底清理——失败路径会泄漏凭据');
});

test('清理发生在下载动作之后（文件落地 → 立刻清内存）', () => {
  const exportBlock = /const executeExport = useCallback\(async[\s\S]*?\n  \}, \[/.exec(page)[0];
  const downloadAt = exportBlock.indexOf('link.click()');
  const clearAt = exportBlock.search(/invalidateForReload\(\)|clearSecretForExport\(\)|disposeExportSecrets\(/);
  assert.ok(downloadAt >= 0, '找不到下载动作');
  assert.ok(clearAt > downloadAt, '清理出现在下载动作之前——文件还没落地就把凭据清了');
});
