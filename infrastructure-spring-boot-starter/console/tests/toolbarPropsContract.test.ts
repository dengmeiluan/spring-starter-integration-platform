import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 工具栏 props 契约守卫（2026-11-13）。
 *
 * 这个组件的 props 曾经是 **41 个 `any`**：页面怎么传都能编过，想改任何一项都要先读
 * 完整个 4k 行页面才能确认影响面 —— 于是谁都不敢动，这就是结构债的具体形态。
 *
 * 本守卫钉三件事：
 * 1. 契约文件存在且**没有 `any`**（`any` 会把刚冻结的类型重新打回原形）；
 * 2. 组件侧**只从契约取类型**，不得再自己声明一份接口（两份就会漂）；
 * 3. 五个标签函数与四个常用视图回调都在契约里（它们是「页面注入 vs 组件内 import」的边界）。
 */

const contract = readFileSync(
  new URL('../src/features/connections/toolbarFiltersProps.ts', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');
const toolbar = readFileSync(
  new URL('../src/features/connections/ToolbarFilters.tsx', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('契约里没有 any：冻结的类型不许被重新打回原形', () => {
  assert.doesNotMatch(contract, /:\s*any\b/, 'toolbarFiltersProps.ts 出现 any——契约立刻失效');
});

test('组件侧只从契约取类型，不再自己声明接口', () => {
  assert.match(toolbar, /import type \{ ToolbarFiltersProps \} from '\.\/toolbarFiltersProps'/);
  assert.doesNotMatch(toolbar, /export interface ToolbarFiltersProps/,
    'ToolbarFilters.tsx 又自己声明了接口——两份类型必然漂移');
});

test('边界清单完整：五个标签函数 + 四个常用视图回调 + 唯一筛选写入口', () => {
  for (const prop of [
    'connectionEnvironmentLabel',
    'connectionProductLabel',
    'connectionConnectivityLabel',
    'connectionProviderLabel',
    'connectionStatusLabel',
    'reloadSavedViews',
    'applySavedView',
    'removeSavedView',
    'confirmSaveView',
    'replaceQuery',
  ]) {
    assert.match(contract, new RegExp(`\\b${prop}\\??:`), `契约缺少 ${prop}`);
  }
});

test('两个下拉口径都是「三实参」：counts / values / labeler（与调用点一致）', () => {
  // 类型一旦与调用点不符，「冻结契约」就变成「制造一片新的红色」
  assert.match(contract, /facetSelectOptions: \(\s*counts: Record<string, number> \| undefined,\s*values: string\[\] \| undefined,\s*labeler: ConnectionLabelOf,\s*\) => ConnectionSelectOption\[\]/);
  assert.match(contract, /selectOptions: \(values: string\[\] \| undefined, labeler: ConnectionLabelOf\) => ConnectionSelectOption\[\]/);
});

test('分组按界面读序排列（人读的清单，不是字母序）', () => {
  // 只认「划段注释」形态 `// ── 分组名`：文档注释里也会提到这些词，
  // 用裸关键词找位置会因为「标签函数」先出现于前言而误判（本守卫首版就踩过）。
  const markers = [...contract.matchAll(/\/\/ ── (.+?)(?:\s*[（─]|$)/gm)].map((match) => match[1].trim());
  assert.deepEqual(
    markers,
    ['筛选状态', '关键字建议', '命令面板 / 族分段', '选项与维度计数', '常用视图', '标签函数'],
    '分组顺序应按界面读序：筛选 → 建议 → 命令面板 → 选项 → 常用视图 → 标签函数',
  );
});
