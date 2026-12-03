/*
 * 抽屉子表标识列（2026-12-02 截图实报）：
 * 订阅 Group 表 5 行都显示 onshore-broker-quotat…——首列被省略号裁成同一前缀，
 * 无法区分是哪一组。判据：
 *  - 首列给足宽（200）且不挂 ellipsis；其余列仍单行省略；
 *  - 首列文本经 SoftBreakText 在 [._-] 处插 <wbr>，由引擎 .cell-wrap 允许换行；
 *  - 检索阈值与资源字段表/实时卡子表同源（TABLE_SEARCH_MIN_ROWS），不再各写 20。
 * 两处子表（ChildTable / LiveChildTable）都必须按同一语言渲染标识列。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const panels = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const live = readFileSync(
  new URL('../src/components/ResourceCloudLiveSection.tsx', import.meta.url),
  'utf8',
);

test('ChildTable 首列标识：足宽、非省略、软断行 + cell-wrap', () => {
  assert.match(panels, /width: columnIndex === 0 \? 200 : 120/, '首列未给足宽（其余列保持 120）');
  assert.match(panels, /ellipsis: columnIndex !== 0/, '首列仍挂 ellipsis（长名会被裁成同一前缀）');
  assert.match(panels, /columnIndex === 0 \? \(\s*<span className="cell-wrap">/, '首列没走 .cell-wrap 换行通道');
  assert.match(panels, /<SoftBreakText text=\{text\} \/>/, '首列没按 [._-] 软断行');
});

test('ChildTable 检索阈值与实时卡子表同源（TABLE_SEARCH_MIN_ROWS）', () => {
  assert.match(panels, /rows\.length >= TABLE_SEARCH_MIN_ROWS/, '字段表检索阈值仍写死数字');
  assert.match(live, /rows\.length >= TABLE_SEARCH_MIN_ROWS/, '实时卡子表检索阈值未走同一常量');
});

test('LiveChildTable 首列同样软断行（与 ChildTable 同一语言）', () => {
  assert.match(live, /ellipsis: index !== 0/, '实时卡子表首列仍挂 ellipsis');
  assert.match(live, /width: index === 0 \? 200 : c\.align === 'right' \? 100 : 120/, '实时卡子表首列宽度被改动');
  assert.match(live, /<SoftBreakText text=\{text\} \/>/, '实时卡子表首列没走软断行');
});
