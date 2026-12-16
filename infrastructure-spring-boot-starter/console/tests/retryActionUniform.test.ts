import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 「重试」动作形态统一契约（2026-11-27）。
 *
 * 全仓 22 处「重试」里 21 处是 Alert action 里的 `<Button size="small">`，
 * 仅配置对比抽屉用 `Typography.Link`——同一动作两种权重（且链接态在
 * Alert 动作区里与相邻抽屉不一致）。现统一；本守卫防回潮：
 * ① 不得再出现 Typography.Link 版重试；② 小按钮重试是主形态。
 */
const consoleRoot = fileURLToPath(new URL('../src', import.meta.url));

function* walk(dir: string): Generator<string> {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) {
      yield* walk(full);
    } else if (/\.tsx$/.test(name)) {
      yield full;
    }
  }
}

test('不得出现 Typography.Link 版「重试」', () => {
  const offenders: string[] = [];
  for (const file of walk(consoleRoot)) {
    const source = stripComments(readFileSync(file, 'utf8')).replace(/\r\n/g, '\n');
    // 2026-11-27 修盲区：`onClick={() => ...}` 含 `>`，旧 [^>] 正则在此提前截断漏判。
    if (/Typography\.Link[\s\S]{0,200}?>\s*重试\s*</.test(source)) {
      offenders.push(file.replace(/\\/g, '/').split('/src/')[1]);
    }
  }
  assert.deepEqual(offenders, [], `链接态重试回潮（统一为小按钮）：${offenders.join(', ')}`);
});

test('Alert action 内的重试主形态是小按钮', () => {
  let smallButtons = 0;
  for (const file of walk(consoleRoot)) {
    const source = stripComments(readFileSync(file, 'utf8')).replace(/\r\n/g, '\n');
    smallButtons += (source.match(/<Button size="small" onClick=\{[^}]*\}>重试<\/Button>/g) ?? []).length;
  }
  // 2026-12-02：面板「失败+重试」收敛到 LoadFailureAlert（其重试按钮是 size="small"）。
  // 主形态判据改为「手写小按钮重试 + LoadFailureAlert 单点提供重试」两路合计；
  // 只要 LoadFailureAlert 在、且它的重试按钮是 small，主形态就仍成立。
  const lf = stripComments(readFileSync(join(consoleRoot, 'components', 'LoadFailureAlert.tsx'), 'utf8'));
  const lfProvidesSmallRetry = /<Button size="small"[\s\S]{0,160}?>\s*\{retryText\}/.test(lf);
  assert.ok(lfProvidesSmallRetry, 'LoadFailureAlert 的重试必须是 size="small" 小按钮');
  assert.ok(smallButtons >= 1 || lfProvidesSmallRetry, `小按钮重试主形态被改动（手写 ${smallButtons} 处，LoadFailureAlert 小按钮=${lfProvidesSmallRetry}）`);
});
