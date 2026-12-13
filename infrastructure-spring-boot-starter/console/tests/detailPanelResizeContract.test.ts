import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 抽屉子表列宽拖拽并入共享手柄（2026-11-27 遗留拖宽面收编 · 第二批）。
 *
 * 此前是「表头右缘 8px 隐形热区 + 只改本列」：没有可见手柄、没有 ←/→/Home，
 * 拖宽会把整表往左/右挤。现与列表同一语言：HeaderResizeGrip 可见手柄 +
 * beginTableColumnResize（右侧让位）+ yieldedPanelWidths（按列序让位）+ Home 复位。
 */
const readSrc = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');
const readCss = (file: string) => readFileSync(
  new URL(`../src/styles/${file}`, import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('抽屉子表使用共享表格组件与让位提交', () => {
  const source = readSrc('components/ResourceDetailPanels.tsx');
  // 2026-12-07：resize/sort/键盘/宽度记忆全部收进 ConsoleTable（唯一表格组件），
  // 抽屉子表传入 storageKey + widthKey，由引擎内建 useColumnWidths 托管写入与复位。
  assert.match(source, /import \{ ConsoleTable, type ConsoleTableColumn \} from '\.\/table\/ConsoleTable'/, '未接统一表格组件');
  assert.match(source, /storageKey=\{PANEL_COL_WIDTHS_STORAGE_KEY\}/, '宽度记忆键未注入');
  assert.match(source, /widthKey,/, '列未声明宽度记忆键');
  const kit = readSrc('components/table/ConsoleTable.tsx');
  assert.match(kit, /useColumnWidths\(storageKey \?\? `infra\.consoleTable\.\$\{tableId\}\.colWidths\.v1`\)/, '引擎未内建 useColumnWidths');
  assert.match(kit, /\(onWidthsChange \?\? owned\.setColumnWidths\)\(next\)/, '批量写入未接');
  assert.match(kit, /\(onWidthReset \?\? owned\.resetColumnWidth\)\(key\)/, '复位未接');
  assert.match(kit, /beginTableColumnResize\(/, '鼠标拖拽未走统一列宽拖拽机制');
  assert.match(kit, /beginHeaderDragResize\(/, '整格拖拽未接（截图实报「表头拖拽变选字」）');
  assert.match(kit, /event\.key === 'ArrowLeft' \|\| event\.key === 'ArrowRight'/, '键盘调宽未接入统一引擎');
  assert.match(kit, /event\.key === 'Home'[\s\S]{0,200}resetWidth\(key\)/, 'Home 未复位（清该列偏好）');
  assert.match(kit, /'data-resizable': widthKey/, 'th 未挂 data-resizable（beginTableColumnResize 的列序锚）');
  assert.doesNotMatch(source, /startPanelColumnResize/, '旧 8px 隐形热区入口未退场');
});

test('记忆 hook 提供批量写入（让位一次落两列）', () => {
  const hook = readSrc('hooks/useColumnWidths.ts');
  assert.match(hook, /const setColumnWidths = useCallback\(/, '缺批量写入');
  assert.match(hook, /colWidthsRef\.current = merged;/, '批量写入必须先更新 ref（连续拖拽不丢步）');
  assert.match(hook, /JSON\.stringify\(merged\)/, '批量写入必须落 storage');
  assert.match(hook, /return \{ colWidths, startColumnResize, resetColumnWidth, resetAllColumnWidths, nudgeColumnWidth, setColumnWidths \};/, '导出面缺 setColumnWidths');
});

test('抽屉作用域手柄几何/焦点与列表同皮肤', () => {
  // 2026-12-07：所有列表与抽屉子表统一由 .console-table 承载，样式收编进 console-table.css 单源
  const css = readCss('console-table.css');
  assert.ok(css.includes('.console-table th[data-resizable]'), '缺表头可调宽选择器');
  assert.match(
    css,
    /\.ant-col-resize-grip\s*\{[^}]*position:\s*absolute;[^}]*width:\s*12px;[^}]*cursor:\s*col-resize/,
    '手柄几何必须全站统一（右缘 12px 热区）',
  );
  assert.match(css, /\.ant-col-resize-grip:focus-visible/, '手柄缺焦点描边');
});
