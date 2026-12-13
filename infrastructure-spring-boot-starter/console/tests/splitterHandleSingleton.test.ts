import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 分栏手柄单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 11 处手写 `role="separator"` 块（配置中心 rail、MCP rail/inspector/tools/三 split、
 * 来源契约栏、平台链接分组列、配置对比双栏 ×2）属性逐项同构。现统一
 * components/SplitterHandle：ARIA window-splitter 语义（separator/纵向/tabIndex/
 * 值域）与透传位单源；percent 指针拖与 px 鼠标拖两种机制由宿主处理器表达。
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

test('除 SplitterHandle 外不得手写 role="separator" 块（ColumnResize/DrawerResize 之外的基线为 0）', () => {
  const offenders: string[] = [];
  for (const file of walk(consoleRoot)) {
    const rel = file.replace(/\\/g, '/');
    if (rel.endsWith('SplitterHandle.tsx') || rel.endsWith('ColumnResizeHandle.tsx') || rel.endsWith('DrawerResizeHandle.tsx')) {
      continue;
    }
    const source = stripComments(readFileSync(file, 'utf8'));
    // ColumnResizeHandle / DrawerResizeHandle 是另两个已单例化的语义组件，不属本族
    if (/role="separator"/.test(source)) {
      offenders.push(rel.split('/src/')[1]);
    }
  }
  assert.deepEqual(offenders, [], `手写 separator 回潮（统一走 SplitterHandle/ColumnResizeHandle/DrawerResizeHandle）：${offenders.join(', ')}`);
});

test('SplitterHandle 语义壳：separator + 纵向 + 可聚焦 + 值域 + 事件透传', () => {
  const source = stripComments(readFileSync(new URL('../src/components/SplitterHandle.tsx', import.meta.url), 'utf8'));
  assert.match(source, /role="separator"/);
  assert.match(source, /aria-orientation="vertical"/);
  assert.match(source, /tabIndex=\{0\}/, '必须可聚焦（键盘用户要能到）');
  assert.match(source, /aria-valuemin=\{min\}/);
  assert.match(source, /aria-valuemax=\{max\}/);
  assert.match(source, /aria-valuenow=\{value\}/);
  assert.match(source, /onPointerDown=\{onPointerDown\}/, 'percent 指针拖需透传');
  assert.match(source, /onMouseDown=\{onMouseDown\}/, 'px 鼠标拖需透传');
  assert.match(source, /data-testid=\{testId\}/, 'diff 双栏的测试锚需透传');
});

test('剩余分栏宿主全部使用 SplitterHandle 且保留各自几何类', () => {
  // 2026-12-08：MCP 接入页重构为顶部单行水平工作台栏、平台链接页重构为全宽横向 ConsoleTable、
  // 服务配置页（ConfigCenterPage）彻底拆除左侧 240px 双侧栏改全宽单列，
  // mcp-rail-handle、platform-links-group-handle 与 cc-rail-handle 均随纵向死栏退役。
  const hosts: Array<[string, string[]]> = [
    ['pages/McpAccessPage.tsx', ['mcp-inspector-handle']],
    ['pages/SourcesPage.tsx', ['sources-rail-handle']],
    ['features/config-center/ConfigDiffDrawer.tsx', ['cc-diff-split-handle']],
    ['features/config-center/ConfigEditDrawer.tsx', ['cc-diff-split-handle']],
  ];
  let total = 0;
  for (const [file, classes] of hosts) {
    const source = stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'));
    const uses = (source.match(/<SplitterHandle/g) ?? []).length;
    total += uses;
    assert.ok(uses > 0, `${file}：未使用 SplitterHandle`);
    for (const cls of classes) {
      assert.ok(source.includes(`className="${cls}"`), `${file}：几何类 ${cls} 丢失`);
    }
  }
  const configCenterSource = stripComments(readFileSync(new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url), 'utf8'));
  assert.doesNotMatch(configCenterSource, /cc-rail-handle|<SplitterHandle/, 'ConfigCenterPage 已拆除左侧双侧栏，不应再使用 cc-rail-handle / SplitterHandle');
  assert.ok(total >= 6, `SplitterHandle 使用点只有 ${total}（服务配置左栏与 MCP 冗余分栏退役后应 ≥ 6）`);
});
