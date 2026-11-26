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
  assert.ok(smallButtons >= 5, `小按钮重试只剩 ${smallButtons} 处——主形态被改动`);
});
