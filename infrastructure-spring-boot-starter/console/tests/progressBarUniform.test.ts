import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 任务进度条统一契约（2026-11-27）。
 *
 * 全仓 5 处进度条都基于 antd <Progress>（统一原语），但尺寸档与无障碍名此前不一：
 * 刷新扫描条用默认 8px（其余 4 处 small），3 处缺 aria-label（读屏只念出进度条无上下文）。
 * 本契约：所有 <Progress> 必须 size="small" 且带 aria-label。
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

test('所有 <Progress> 统一 small 档并带无障碍名', () => {
  const offenders: string[] = [];
  for (const file of walk(consoleRoot)) {
    const rel = file.split(/[\\/]src[\\/]/)[1];
    const source = stripComments(readFileSync(file, 'utf8')).replace(/\r\n/g, '\n');
    for (const m of source.matchAll(/<Progress\b[\s\S]{0,320}?\/>/g)) {
      const block = m[0];
      const line = source.slice(0, m.index).split('\n').length;
      if (!/size="small"/.test(block)) {
        offenders.push(`${rel}:${line} 缺 size=small`);
      }
      if (!/aria-label/.test(block)) {
        offenders.push(`${rel}:${line} 缺 aria-label`);
      }
    }
  }
  assert.deepEqual(offenders, [], `进度条口径分叉：${offenders.join('；')}`);
});
