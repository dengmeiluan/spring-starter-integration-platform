import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// 第四十七轮（2026-09-07）：面板子表列宽拖拽+记忆契约——用户问「表格是否可以
// 调节」。主表范式移植：右缘 8px 热区、拖拽直改 colgroup 零重渲、松手写
// state+storage、双击表头清该列记忆；widthKey 同类型面板共享（与资源无关）。
import {
  clampPanelColWidth,
  panelWidthKey,
  parsePanelColWidths,
  PANEL_COL_WIDTHS_STORAGE_KEY,
} from '../src/features/resource-locator/panelTableView.ts';

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('width key is per panel+section+column with clamped range', () => {
  assert.equal(panelWidthKey('KAFKA_TOPIC', 'groups', 0), 'KAFKA_TOPIC|groups|0');
  assert.equal(clampPanelColWidth(10), 60);
  assert.equal(clampPanelColWidth(99999), 800);
  assert.equal(clampPanelColWidth(210.7), 211);
});

test('stored widths are validated (dirty values silently dropped)', () => {
  const good = parsePanelColWidths(JSON.stringify({
    'KAFKA_TOPIC|groups|0': 210,
    'KAFKA_TOPIC|groups|1': 20,
    'bad|x|2': 'not-a-number',
  }));
  assert.deepEqual(good, { 'KAFKA_TOPIC|groups|0': 210 });
  assert.deepEqual(parsePanelColWidths('not-json'), {});
  assert.deepEqual(parsePanelColWidths(null), {});
  assert.equal(PANEL_COL_WIDTHS_STORAGE_KEY, 'infra.panel.colWidths.v1');
});

test('child table wires resize handles on both branches with controlled width', () => {
  const src = normalized(rendererSource);
  // 48 轮起 hook 泛化到 hooks/useColumnWidths.ts（storageKey 参数化），面板传专用 key
  assert.ok(src.includes("useColumnWidths(PANEL_COL_WIDTHS_STORAGE_KEY)"));
  assert.ok(src.includes('PANEL_COL_WIDTHS_STORAGE_KEY'));
  // 热区判定在泛化 hook 内（右缘 8px，其余放行 sorter）
  const hookSource = readFileSync(
    new URL('../src/hooks/useColumnWidths.ts', import.meta.url),
    'utf8',
  );
  const normalizedHook = normalized(hookSource);
  assert.ok(normalizedHook.includes('if (event.clientX < rect.right - 8) { return; }'));
  // 拖拽中直改 th 宽（子表无 colgroup，ellipsis→fixed 布局下 th 宽=列宽），松手 setColWidths+storage（受控闭环）
  assert.ok(normalizedHook.includes("th.style.width = `${clampPanelColWidth(startWidth + (move.clientX - startX))}px`;"));
  assert.ok(normalizedHook.includes('setColWidths(next);'));
  // 双击表头清该列记忆
  assert.ok(src.includes('onDoubleClick: () => resetPanelColumnWidth?.(widthKey)'));
  // 两分支（跳转列+普通列）都带 width 受控+resize 手柄
  assert.equal(src.split('width: colWidths?.[widthKey],').length - 1, 2);
  assert.equal(src.split('onHeaderCell: () => resizeHeaderProps,').length - 1, 2);
});

test('resize handle css sits on panel th without breaking sticky head', () => {
  assert.ok(cssSource.includes('th[data-panel-resizable]::after'));
  assert.ok(cssSource.includes('cursor: col-resize;'));
  assert.ok(cssSource.includes('border-right-color: var(--qh-primary);'));
  // sticky 表头规则仍在前（43 轮质感层不得回退）
  assert.ok(cssSource.indexOf('position: sticky;') > 0);
});

test('round 48: definition/index tables reuse the same resize paradigm', () => {
  const locatorPage = readFileSync(
    new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
    'utf8',
  );
  const normalizedPage = normalized(locatorPage);
  // 泛化 hook 独立命名空间（字段表/索引表与面板子表互不串记忆）
  assert.ok(normalizedPage.includes("useColumnWidths('infra.locator.defColWidths.v1')"));
  // 字段表 6 列 + 索引表 3 列全部挂手柄
  const defKeys = ['def|name', 'def|type', 'def|nullable', 'def|comment', 'def|defaultValue', 'def|actions'];
  defKeys.forEach((key) => {
    assert.ok(normalizedPage.includes(`defResizeProps('${key}')`), key);
    assert.ok(normalizedPage.includes(`defColWidths['${key}'] ?? `), key);
  });
  const idxKeys = ['idx|name', 'idx|type', 'idx|columns'];
  idxKeys.forEach((key) => {
    assert.ok(normalizedPage.includes(`defResizeProps('${key}')`), key);
  });
  // 记忆值优先，默认宽保留（width 覆盖形态）
  assert.ok(normalizedPage.includes("width: defColWidths['def|name'] ?? 200"));
});
