// connectionWindowing（W22 性能根治，2026-11-20；2026-12-07 收编进 ConsoleTable + useTableWindow）：
// 连接表窗口化自治的 spec。
//
// 覆盖四组：
// ① 阈值开关边界（≤80 直渲 / >80 窗口化 / 空表负数安全）；
// ② 窗口↔占位↔切片的组合语义（含「窗口未初始化回退直渲」的首帧行为）；
// ③ 查找跳转补偿链（R29 协议：data-find-row + windowState.base 还原 + 引擎滑窗）；
// ④ 渲染行为源码断言（小表直渲、滑移不重渲整页、wrapper 身份恒定）。
//
// 源码断言一律 stripComments（helpers/sourceText 判例：注释里的中文说明不算代码）。
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import { calculateWindowSpacers } from '../src/features/windowedTable.ts';

const readSource = (p: string) => stripComments(
  readFileSync(new URL(p, import.meta.url), 'utf8'),
);
const tableSource = readSource('../src/features/connections/ConnectionsTable.tsx');
const pageSource = readSource('../src/pages/ConnectionsPage.tsx');
const consoleTableSource = readSource('../src/components/table/ConsoleTable.tsx');
const tableWindowSource = readSource('../src/components/table/useTableWindow.ts');
const tableSearchSource = readSource('../src/components/table/useTableSearch.ts');

// ── ① 阈值开关边界 ──────────────────────────────────────────────────────────

test('阈值常量与开关边界：≤80 直渲、81 起窗口化、空表/负数安全', () => {
  const minMatch = /export const TABLE_WINDOWING_MIN_ROWS = (\d+);/.exec(tableWindowSource);
  assert.ok(minMatch, 'useTableWindow 必须导出 TABLE_WINDOWING_MIN_ROWS 阈值常量');
  const threshold = Number(minMatch[1]);
  assert.equal(threshold, 80, '阈值契约变更须随任务评审同步本断言');
  assert.match(
    tableWindowSource,
    /const active = enabled && total > TABLE_WINDOWING_MIN_ROWS;/,
    '开关判定必须是 enabled && total > TABLE_WINDOWING_MIN_ROWS',
  );
  const shouldWindow = (total: number) => total > threshold;
  assert.equal(shouldWindow(0), false, '空表不开窗口化');
  assert.equal(shouldWindow(1), false, '单行不开');
  assert.equal(shouldWindow(80), false, '80 行（含）不开——小表零成本路径');
  assert.equal(shouldWindow(81), true, '81 行起窗口化');
  assert.equal(shouldWindow(326), true, '产线实测规模（326 条）在窗口化区');
  assert.equal(shouldWindow(-1), false, '负数安全（防御性，理论不出现）');
  assert.match(tableSource, /virtual=\{\{ estimatedRowHeight: 87 \}\}/, 'ConnectionsTable 应开启 ConsoleTable 窗口化');
});

// ── ② 窗口↔占位组合语义 ─────────────────────────────────────────────────────

test('窗口化开启时的占位高度：上下占位 = 窗外行数 × 实测行高（滚动条真实比例）', () => {
  // 窗口 [20,30) 共 100 行、行高 87（产线实测口径）：顶 20×87、底 70×87
  const spacers = calculateWindowSpacers(20, 10, 87, 100);
  assert.equal(spacers.top, 20 * 87);
  assert.equal(spacers.bottom, 70 * 87);
  // 行高异常（0）时纯函数兜底 87，不产出 NaN 占位
  const fallback = calculateWindowSpacers(5, 5, 0, 50);
  assert.ok(Number.isFinite(fallback.top) && Number.isFinite(fallback.bottom));
});

test('窗口未初始化（count=0）→ 占位为零：挂载首帧等价直渲，不闪空表', () => {
  // 空表（total=0）纯函数零占位；非空表的 count=0 由 useTableWindow 门控短路
  assert.deepEqual(calculateWindowSpacers(0, 0, 87, 0), { top: 0, bottom: 0 });
  const flat = tableWindowSource.replace(/\s+/g, ' ');
  assert.match(
    flat,
    /const windowed = active && renderWindow\.count > 0;/,
    '切片与占位必须以窗口有效为门，否则首帧空表/小表白切',
  );
  assert.match(
    flat,
    /windowed \? rows\.slice\(renderWindow\.start, renderWindow\.start \+ renderWindow\.count\) : rows/,
    '未初始化或关闭窗口化时原引用直通',
  );
});

// ── ③ 查找跳转补偿链（R29 协议收编进 ConsoleTable + useTableSearch）──────────

test('行挂 data-find-row=全量序：windowState.base 还原切片偏移（直渲时恒 0）', () => {
  const flatWindow = tableWindowSource.replace(/\s+/g, ' ');
  const flatTable = consoleTableSource.replace(/\s+/g, ' ');
  assert.match(flatWindow, /base: windowed \? renderWindow\.start : 0,/);
  assert.match(flatTable, /const fullIndex = pageOffset \+ windowState\.base \+ \(index \?\? 0\);/);
  assert.match(flatTable, /'data-find-row': String\(fullIndex\)/);
  assert.match(flatTable, /searchState\.rowState\(row, fullIndex\)/);
});

test('查找游标 onCursorOutOfView 滑窗补偿：命中行在窗外时直推 scrollTop', () => {
  const flatTable = consoleTableSource.replace(/\s+/g, ' ');
  const flatWindow = tableWindowSource.replace(/\s+/g, ' ');
  const flatSearch = tableSearchSource.replace(/\s+/g, ' ');
  assert.match(flatSearch, /if \(displayIndex >= 0\) onCursorOutOfView\?\.\(displayIndex\);/);
  assert.match(flatTable, /onCursorOutOfView: \(displayIndex\) => scrollToIndexRef\.current\(displayIndex\)/);
  assert.match(flatTable, /windowState\.anchor\(inPage\); windowState\.scrollToIndex\(inPage\);/);
  assert.match(
    flatWindow,
    /scroller\.scrollTop = Math\.max\(0, rowHeight \* index - scroller\.clientHeight \/ 2\);/,
    '窗外命中行按行高直推 scrollTop，滚动监听随后滑窗渲染该行',
  );
  // rows 是全量可见集（不预切片）：命中计数覆盖整页所见集，窗外行可命中
  assert.match(flatTable, /rows: sortedData,/);
});

// ── ④ 渲染行为源码断言 ──────────────────────────────────────────────────────

test('小表直渲：滚动监听不挂（total 传 0）、阈值门控在场', () => {
  const flat = tableWindowSource.replace(/\s+/g, ' ');
  assert.match(flat, /const active = enabled && total > TABLE_WINDOWING_MIN_ROWS;/);
  // 阈值关闭时 hook 拿 total=0 → 不 querySelector、不挂 scroll listener
  assert.match(flat, /total: active \? total : 0,/);
});

test('结构性收敛守卫：renderWindow 状态不得回流页面（滑移只重渲表格子树）', () => {
  assert.doesNotMatch(
    pageSource,
    /renderWindow|WindowedRenderView|useTableWindowSync/,
    'renderWindow 住在 useTableWindow/ConsoleTable；页面持有即滑移重渲整页（2026-11-18 判例根因）',
  );
  // 页面直接喂全量当页数据（过滤与窗口切片均在 ConsoleTable 内）；窗口状态收进 useTableWindow
  assert.match(pageSource, /dataSource=\{records\}/);
  assert.match(tableWindowSource, /useState<WindowedRenderView>/);
});

test('占位 wrapper 身份恒定（deps 全空）+ 走共享测量行工具：防 tbody 重挂丢焦点', () => {
  // 2026-11-19 实测判例：wrapper 依赖含 spacers → 每次滑移新函数身份 →
  // antd 视作换组件 → 整表 tbody 重挂载 → activeElement 退化 <body>
  // 2026-12-07：useTableWindow 统一消费 features/windowedTableTbody。
  const flat = tableWindowSource.replace(/\s+/g, ' ');
  assert.match(flat, /useWindowedTbodyComponents<Row>\(/, 'useTableWindow 未接共享装配');
  const tbody = stripComments(readFileSync(new URL('../src/features/windowedTableTbody.tsx', import.meta.url), 'utf8')).replace(/\s+/g, ' ');
  const seg = /const windowTbodyComponents = useMemo|return useMemo<TableProps<Row>\['components'\]>\(\(\) => \(\{[\s\S]{0,2400}?\}\), \[\]\);/.exec(tbody);
  assert.ok(seg, '找不到共享装配的 useMemo([]) 声明——deps 必须为空数组');
  assert.ok(
    !/\}\), \[[^\]]+\]\);/.test(tbody),
    'wrapper 的 useMemo deps 必须为空（依赖进 wrapper 会让 antd 重挂 tbody）',
  );
  // spacers/列宽签名经 ref 镜像进 wrapper（数值随重渲更新、身份不动）
  assert.match(tbody, /const windowSpacersRef = useRef\(windowSpacers\);/);
  assert.match(tbody, /const signatureRef = useRef\(declaredWidthSignature\);/);
  assert.match(tbody, /mapMeasureRowKey\(children, signatureRef\.current\)/);
});

test('键盘行导航随窗口下沉：导航锚点保窗口必含焦点行（Home/End 不丢焦）', () => {
  const flatTable = consoleTableSource.replace(/\s+/g, ' ');
  const flatWindow = tableWindowSource.replace(/\s+/g, ' ');
  // 锚点机制（2026-11-19 实测：窗口重算卸载聚焦行 → activeElement 退化 body）
  assert.match(flatWindow, /anchorIndex,/);
  assert.match(flatTable, /windowState\.anchor\(target\);/);
  // 窗外目标行：直推 scrollTop 滑窗 + pendingFocusKey 在重渲后落焦
  assert.match(flatTable, /pendingFocusKey\.current = targetKey;/);
  assert.match(flatTable, /windowState\.scrollToIndex\(target\);/);
  // 行键盘分派单源：方向键动作经 rowNavKeyOf 转算法键后走窗口化导航
  assert.match(flatTable, /const navKey = action \? rowNavKeyOf\(action\) : null;/);
  assert.match(flatTable, /targetRowIndex\(/);
});
