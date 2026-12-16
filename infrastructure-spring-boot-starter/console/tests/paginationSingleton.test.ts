import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * 分页原语单例契约（2026-11-27）。
 *
 * ConsolePager（左摘要右翻页，showLessItems + 快捷跳页）已是列表分页唯一形态；
 * 连接实例子表此前仍直连 antd `<Pagination>`（small 档、showTotal 内联）。
 * 现并入 ConsolePager 并给其加 density 档（size），结构/行为仍是一套语言。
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

test('除 ConsolePager 外不得直连 antd <Pagination>', () => {
  const offenders: string[] = [];
  for (const file of walk(consoleRoot)) {
    const rel = file.replace(/\\/g, '/');
    if (rel.endsWith('components/console/tableKit.tsx')) {
      continue;
    }
    const source = stripComments(readFileSync(file, 'utf8'));
    if (/<Pagination\b/.test(source)) {
      offenders.push(rel.split('/src/')[1]);
    }
  }
  assert.deepEqual(offenders, [], `直连 Pagination 回潮（统一走 ConsolePager）：${offenders.join(', ')}`);
});

test('列表页摘要口径统一为「共 N · 第 x/y 页 · 每页 M」', () => {
  for (const file of ['features/connections/ConnectionTableRegion.tsx', 'pages/McpAccessPage.tsx', 'features/connections/ConnectionInstancesPanel.tsx']) {
    const source = file === 'pages/McpAccessPage.tsx'
      ? mcpAccessImplementationSource()
      : stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'));
    // 2026-12-01：连接表摘要改用归一后的 paged* 三元组（容错服务端缺 pageNum/pageSize），
    // 口径不变——仍是「共 N 条 · 第 x/y 页 · 每页 M 条」，窗口放宽到 340 容下归一表达式。
    // 2026-12-02：分页条并入引擎后，摘要从 JSX 属性变为 pagination 对象字段（summary:），
    // 判据只认口径文本，不再绑定 `summary={` 语法形态。
    assert.match(source, /summary[:=][\s\S]{0,340}?共 [\s\S]{0,200}?第 [\s\S]{0,120}?页[\s\S]{0,120}?每页/, `${file}：摘要缺「共 N · 第 x/y 页 · 每页 M」完整口径`);
  }
});

test('ConsolePager 提供密度档并透传', () => {
  const source = stripComments(readFileSync(new URL('../src/components/console/tableKit.tsx', import.meta.url), 'utf8'));
  assert.match(source, /size\?: 'small' \| 'middle' \| 'large';/, '缺密度档 prop');
  assert.match(source, /size=\{size\}/, '密度档没有透传给 Pagination');
});
