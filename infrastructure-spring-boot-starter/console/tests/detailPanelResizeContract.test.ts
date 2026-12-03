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
  // 2026-12-01：resize/sort/键盘全部收进 ConsoleTable（唯一表格组件），宿主只注入受控宽度。
  assert.match(source, /import \{ ConsoleTable, type ConsoleTableColumn \} from '\.\/table\/ConsoleTable'/, '未接统一表格组件');
  assert.match(source, /widths=\{colWidths\}/, '受控宽度未注入');
  assert.match(source, /onWidthsChange=\{setColumnWidths\}/, '批量写入未接');
  assert.match(source, /onWidthReset=\{resetPanelColumnWidth\}/, '复位未接');
  assert.match(source, /widthKey,/, '列未声明宽度记忆键');
  const kit = readSrc('components/table/ConsoleTable.tsx');
  assert.match(kit, /beginTableColumnResize\(/, '鼠标拖拽未走统一右侧让位机制');
  assert.match(kit, /beginHeaderDragResize\(/, '整格拖拽未接（截图实报「表头拖拽变选字」）');
  assert.match(kit, /yieldedPanelWidths\(/, '键盘调宽未走按列序让位');
  assert.match(kit, /event\.key === 'Home'[\s\S]{0,200}resetWidth\(key\)/, 'Home 未复位（清该列偏好）');
  assert.match(kit, /'data-resizable': widthKey/, 'th 未挂 data-resizable（beginTableColumnResize 的列序锚）');
  assert.doesNotMatch(source, /startPanelColumnResize/, '旧 8px 隐形热区入口未退场');
});

test('记忆 hook 提供批量写入（让位一次落两列）', () => {
  const hook = readSrc('hooks/useColumnWidths.ts');
  assert.match(hook, /const setColumnWidths = useCallback\(/, '缺批量写入');
  assert.match(hook, /colWidthsRef\.current = merged;/, '批量写入必须先更新 ref（连续拖拽不丢步）');
  assert.match(hook, /JSON\.stringify\(merged\)/, '批量写入必须落 storage');
  assert.match(hook, /return \{ colWidths, startColumnResize, resetColumnWidth, nudgeColumnWidth, setColumnWidths \};/, '导出面缺 setColumnWidths');
});

test('抽屉作用域手柄几何/焦点与列表同皮肤', () => {
  const css = readCss('wechat-flat.css');
  for (const needle of [
    'body .infrastructure-drawer .ant-drawer-body .ant-col-resize-grip',
    'body .infra-resource-drawer .ant-drawer-body .ant-col-resize-grip',
  ]) {
    assert.ok(css.includes(needle), `缺抽屉手柄几何选择器：${needle}`);
  }
  assert.match(
    css,
    /\.ant-col-resize-grip[^{]*\{[^}]*position: absolute;[^}]*width: 10px;[^}]*cursor: col-resize/,
    '手柄几何必须与列表一致（右缘 10px 热区）',
  );
  assert.match(css, /\.ant-col-resize-grip:focus-visible/, '手柄缺焦点描边');
});
