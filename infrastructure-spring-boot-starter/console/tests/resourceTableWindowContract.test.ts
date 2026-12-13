import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 资源表首窗不得为 0（2026-11-24 实测缺陷的行为锁）。
 *
 * <p><b>缺陷形态</b>：窗口化渲染的初始状态是 `{ start: 0, count: 0 }`，等「滚动/尺寸」
 * 同步 effect 回填。但那个 effect 依赖 `records.length` 只触发一次 rAF；一旦那次 rAF
 * 被清理（`measuredRowHeight` 变化会先 cleanup）或 scroller 在那一刻查不到，窗口就
 * **永久停在 0 行**——页面表现为「页脚 1-15/15 条，表体却是空态」，而且**滚一下也不会
 * 恢复**（没有行就没有滚动事件再来触发同步）。实测复现与修复：首窗给保守上限后
 * 同一次采样从 0 行变 15 行。
 *
 * <p>所以这里钉死两件事：① 初始窗口 count 必须 > 0；② 同步 effect 仍在（且仍以
 * records.length 为触发条件）——删掉它同样会让窗口失去收敛能力。
 */
const page = stripComments(
  readFileSync(new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url), 'utf8'),
);
const windowHook = stripComments(
  readFileSync(new URL('../src/components/table/useTableWindow.ts', import.meta.url), 'utf8'),
);
const syncHook = stripComments(
  readFileSync(new URL('../src/hooks/useTableWindowSync.ts', import.meta.url), 'utf8'),
);
const consoleTable = stripComments(
  readFileSync(new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8'),
);

test('窗口化初始渲染窗口必须非空（空窗会死锁成空表）', () => {
  // 2026-12-07：窗口化收编进 ConsoleTable + useTableWindow 单源；资源表经 virtual prop 接入。
  assert.match(page, /<ConsoleTable<InfrastructureResourceGroupVO>[\s\S]{0,1600}?virtual=\{\{ estimatedRowHeight: 65 \}\}/,
    '资源表未启用 ConsoleTable 内置窗口化');
  const match = windowHook.match(
    /const INITIAL_WINDOW:\s*WindowedRenderView\s*=\s*\{\s*start:\s*0,\s*count:\s*(\d+)\s*\};/,
  );
  assert.ok(match, '找不到 useTableWindow 的 INITIAL_WINDOW 常量声明');
  const count = Number(match[1]);
  assert.ok(count > 0,
    `首窗 count=${count}——为 0 时一旦同步 effect 未生效，表格会永久空白（页脚仍显示总数）`);
  assert.ok(count >= 20, `首窗 count=${count} 偏小，首屏可能露白；建议 ≥20`);
  assert.match(windowHook, /useState<WindowedRenderView>\(INITIAL_WINDOW\)/,
    'renderWindow 初始态必须绑定非空 INITIAL_WINDOW');
});

test('窗口同步 effect 仍在，且由数据总行数驱动收敛', () => {
  // 没有这条 effect，窗口永远不会从首窗收敛到真实滚动位置
  assert.match(consoleTable, /useTableWindow<Row>\(\{\s*enabled: Boolean\(virtual\),\s*total: pageRows\.length,/,
    'ConsoleTable 未把数据行数接入 useTableWindow');
  assert.match(windowHook, /const SCROLLER_SELECTOR = '\.ant-table-body, \.ant-table-content';/,
    'useTableWindow 滚动容器选择器缺失（需覆盖 .ant-table-body 与 .ant-table-content）');
  assert.match(windowHook, /useTableWindowSync\(\{[\s\S]{0,200}?scrollerSelector: SCROLLER_SELECTOR,\s*total: active \? total : 0,[\s\S]{0,120}?setRenderWindow,/,
    'useTableWindow 未将 total 与 setRenderWindow 接入 useTableWindowSync');
  assert.match(syncHook, /region\?\.querySelector<HTMLElement>\(scrollerSelector\)/,
    'useTableWindowSync 未在容器内查找滚动体');
  assert.match(syncHook, /setRenderWindow\(\(\) => next\);/,
    'useTableWindowSync 缺 setRenderWindow 同步回调');
  assert.match(syncHook, /\}, \[regionRef, scrollerSelector, total, rowHeight, setRenderWindow, anchorIndex\]\);/,
    'useTableWindowSync 依赖数组必须含 total 与 rowHeight（数据到达时收敛）');
});

/*
 * 2026-11-24 用户实报「表格的伸缩位置和方向反人类」→ 2026-12-07 统一收敛到唯一表格层
 * （ConsoleTable + console-table.css）：可见手柄 .ant-col-resize-grip（12px 命中区 + 2px 竖线 +
 * hover/focus 主色）+ 右缘 8px 判定阈值 + 连接表/资源表两页共同托管。
 */
test('列宽手柄样式单源收敛（console-table.css）且两主表走 ConsoleTable', () => {
  const tableCss = readFileSync(new URL('../src/styles/console-table.css', import.meta.url), 'utf8');
  const gripRule = tableCss.match(/\.ant-col-resize-grip\s*\{[^}]*\}/);
  assert.ok(gripRule, 'console-table.css 缺 .ant-col-resize-grip 规则');
  assert.match(gripRule[0], /width:\s*12px/, '手柄命中区应宽敞可抓（12px，不得退回细窄不可见边）');
  assert.match(gripRule[0], /cursor:\s*col-resize/, '手柄需明确列宽缩放光标');
  assert.match(tableCss, /\.ant-col-resize-grip::after\s*\{[^}]*width:\s*2px/, '手柄应有常显指示中线');

  const resizeUtil = readFileSync(new URL('../src/utils/tableColumnResize.ts', import.meta.url), 'utf8');
  assert.match(resizeUtil, /event\.clientX < rect\.right - 8/,
    '右缘判定阈值必须是 8px（与手柄几何配套）');

  assert.match(consoleTable, /beginTableColumnResize\(/, '统一引擎未接右侧让位拖拽');
  const connectionsTable = readFileSync(
    new URL('../src/features/connections/ConnectionsTable.tsx', import.meta.url), 'utf8');
  const connectionsPage = readFileSync(
    new URL('../src/pages/ConnectionsPage.tsx', import.meta.url), 'utf8');
  for (const [name, src] of [['连接表', connectionsTable], ['资源表', page]]) {
    assert.match(src, /<ConsoleTable</, `${name} 未走统一 ConsoleTable`);
    assert.match(src, /onWidthsChange=/, `${name} 未把列宽提交回偏好`);
  }
  assert.match(connectionsPage, /onWidthsChange=\{applyColumnWidths\}/, '连接页未把引擎提交接回偏好');
});

/*
 * 2026-11-24 暗色下抽屉键值区防发白 → 2026-12-07 彻底用共享 KeyValueList（语义令牌 --infra-*）
 * 取代 antd Descriptions，同时保留 polish.css 内暗色输入控件兜底（零硬编码十六进制色）。
 */
test('暗色抽屉键值区与输入控件走语义令牌且零硬编码色值', () => {
  const tableCss = readFileSync(new URL('../src/styles/console-table.css', import.meta.url), 'utf8');
  const kvIdx = tableCss.indexOf('.infra-kv-list {');
  assert.ok(kvIdx > 0, 'console-table.css 缺共享 KeyValueList 样式');
  const kvBlock = tableCss.slice(kvIdx, tableCss.indexOf('.infra-readout-band--compact'));
  assert.match(kvBlock, /color:\s*var\(--infra-text-tertiary\)/, 'KV 标签应走语义令牌');
  assert.match(kvBlock, /color:\s*var\(--infra-text\)/, 'KV 值应走语义令牌');
  assert.doesNotMatch(kvBlock, /#[0-9a-fA-F]{3,8}\b/, 'KV 样式不得硬编码十六进制色值');

  const polish = readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8');
  const darkIdx = polish.indexOf("html[data-theme='dark'] .infra-detail-kv .ant-input");
  assert.ok(darkIdx > 0, 'polish.css 缺暗色 .infra-detail-kv 输入控件兜底');
  const block = polish.slice(darkIdx);
  assert.match(block, /background:\s*var\(--qh-muted-bg\)/,
    '输入框兜底必须走语义令牌（--qh-muted-bg），不得硬编码色值');
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, '暗色兜底不得硬编码十六进制色值');
});
