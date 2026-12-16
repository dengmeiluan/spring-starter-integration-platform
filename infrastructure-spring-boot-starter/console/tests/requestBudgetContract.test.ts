import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { test } from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 请求预算契约（2026-11-23 v3.3，用户明令「页面所有请求同样可取消 + 3 分钟掐断」）。
 *
 * <p>钉住三件事，任何一件被静默改回都会红：
 * <ol>
 *   <li>交互读 15s、长任务 180s 两个常量必须存在且值正确；</li>
 *   <li>axios 默认超时必须吃交互预算常量（不能又写回裸数字）；</li>
 *   <li>导出这类长任务必须用长任务预算（60s 会静默掐断大批量导出）。</li>
 * </ol>
 */
// 读源码 + 中文断言必须剥注释（CONTRIBUTING §8 第六条）：否则「注释里写着目标文案」
// 就能让断言假绿，而代码里根本没有那段逻辑。
const requestSource = stripComments(readFileSync(new URL('../src/api/request.ts', import.meta.url), 'utf8'));
const infraSource = stripComments(readFileSync(new URL('../src/api/infrastructure.ts', import.meta.url), 'utf8'));

test('交互读预算 = 15s，长任务预算 = 180s（与 MCP 硬上限同口径）', () => {
  assert.match(requestSource, /export const INTERACTIVE_TIMEOUT_MS = 15_000;/,
    '交互读预算必须 15000ms');
  assert.match(requestSource, /export const LONG_TASK_TIMEOUT_MS = 180_000;/,
    '长任务预算必须 180000ms（3 分钟，与 MCP capabilities.cancellation.hardCeilingMs 同值）');
});

test('axios 默认超时吃常量，不得裸写数字', () => {
  assert.match(requestSource, /timeout:\s*INTERACTIVE_TIMEOUT_MS/,
    'axios 默认超时必须引用 INTERACTIVE_TIMEOUT_MS');
  assert.doesNotMatch(requestSource, /timeout:\s*15000\b/,
    '不得裸写 15000——预算必须单源');
});

test('导出用长任务预算（60s 会静默掐断大批量导出）', () => {
  assert.match(infraSource, /timeout:\s*LONG_TASK_TIMEOUT_MS/,
    '导出必须用 LONG_TASK_TIMEOUT_MS');
  assert.doesNotMatch(infraSource, /timeout:\s*60000\b/,
    '不得再写 60000（历史踩点：大批量导出被静默掐断）');
});

/*
 * 2026-11-25：上一条只扫了 infrastructure.ts，于是配置中心 15 处 `timeout: 60_000`
 * 长期没人管——批量发布/删除/回滚/内容检索/历史 diff 都是真长任务，60s 一到就
 * 「失败」而没有「超时」语义。这里把范围扩到整个 src/，任何裸数字超时都当回潮。
 */
test('全 src 不得再裸写数字超时（预算必须单源）', () => {
  const offenders: string[] = [];
  const walk = (dir: URL) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const child = new URL(entry.name + (entry.isDirectory() ? '/' : ''), dir);
      if (entry.isDirectory()) {
        if (entry.name === 'node_modules' || entry.name === 'tests') continue;
        walk(child);
        continue;
      }
      if (!/\.(ts|tsx)$/.test(entry.name) || entry.name.endsWith('.d.ts')) continue;
      if (entry.name.startsWith('request.')) continue; // 常量定义处
      const source = stripComments(readFileSync(child, 'utf8'));
      const hit = /timeout:\s*\d[\d_]*/.exec(source);
      if (hit) offenders.push(`${entry.name}: ${hit[0]}`);
    }
  };
  walk(new URL('../src/', import.meta.url));
  assert.deepEqual(offenders, [], `裸数字超时必须换成 INTERACTIVE_TIMEOUT_MS / LONG_TASK_TIMEOUT_MS：${offenders}`);
});

test('配置中心长任务（批量/检索/历史/引用）吃长任务预算', () => {
  const configCenterSource = stripComments(readFileSync(new URL('../src/api/configCenter.ts', import.meta.url), 'utf8'));
  assert.match(configCenterSource, /LONG_TASK_TIMEOUT_MS/, 'configCenter 必须引用长任务预算常量');
  assert.doesNotMatch(configCenterSource, /timeout:\s*60_000/, '不得再写 60_000');
});

test('超时必须与「已取消」「网络异常」区分（用户要知道该等还是该改）', () => {
  assert.match(requestSource, /ECONNABORTED/, '必须识别 axios 超时码 ECONNABORTED');
  assert.match(requestSource, /ERR_CANCELED/, '必须识别取消码 ERR_CANCELED');
  assert.match(requestSource, /操作超时/, '超时文案必须明确说「超时」');
});
