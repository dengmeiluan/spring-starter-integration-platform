// connectionWindowing（W22 性能根治，2026-11-20）：连接表窗口化自治的 spec。
//
// 覆盖四组：
// ① 阈值开关纯函数边界（≤80 直渲 / >80 窗口化 / 空表负数安全）；
// ② 窗口↔占位↔切片的组合语义（含「窗口未初始化回退直渲」的首帧行为）；
// ③ 查找跳转补偿链（R29 协议：data-find-row + rowIndexBase 还原 + 区域壳滑窗）；
// ④ 渲染行为源码断言（小表直渲、滑移不重渲整页、wrapper 身份恒定）。
//
// 源码断言一律 stripComments（helpers/sourceText 判例：注释里的中文说明不算代码）。
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import {
  CONNECTION_WINDOWING_MIN_ROWS,
  shouldWindowTable,
} from '../src/features/connections/connectionWindowing.ts';
import { calculateWindowSpacers } from '../src/features/windowedTable.ts';

const readSource = (p: string) => stripComments(
  readFileSync(new URL(p, import.meta.url), 'utf8'),
);
const tableSource = readSource('../src/features/connections/ConnectionsTable.tsx');
const regionSource = readSource('../src/features/connections/ConnectionTableRegion.tsx');
const pageSource = readSource('../src/pages/ConnectionsPage.tsx');

// ── ① 阈值开关纯函数边界 ────────────────────────────────────────────────────

test('阈值常量与开关边界：≤80 直渲、81 起窗口化、空表/负数安全', () => {
  assert.equal(CONNECTION_WINDOWING_MIN_ROWS, 80, '阈值契约变更须随任务评审同步本断言');
  assert.equal(shouldWindowTable(0), false, '空表不开窗口化');
  assert.equal(shouldWindowTable(1), false, '单行不开');
  assert.equal(shouldWindowTable(80), false, '80 行（含）不开——小表零成本路径');
  assert.equal(shouldWindowTable(81), true, '81 行起窗口化');
  assert.equal(shouldWindowTable(326), true, '产线实测规模（326 条）在窗口化区');
  assert.equal(shouldWindowTable(-1), false, '负数安全（防御性，理论不出现）');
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
  // 空表（total=0）纯函数零占位；非空表的 count=0 由组件侧门控短路（下方源码断言）
  assert.deepEqual(calculateWindowSpacers(0, 0, 87, 0), { top: 0, bottom: 0 });
  // 源码侧：切片与占位都以「windowingEnabled && renderWindow.count > 0」为门，
  // 未初始化时 dataSource 原引用直通（antd dataSource 同引用，零 reconcile）
  const flat = tableSource.replace(/\s+/g, ' ');
  assert.match(
    flat,
    /windowingEnabled && renderWindow\.count > 0 \? dataSource\.slice\(renderWindow\.start, renderWindow\.start \+ renderWindow\.count\) : dataSource/,
    '切片必须以窗口有效为门，否则首帧空表/小表白切',
  );
});

// ── ③ 查找跳转补偿链（R29 协议在连接表的接线）──────────────────────────────

test('行挂 data-find-row=全量序：rowIndexBase 还原切片偏移（直渲时恒 0）', () => {
  const flat = tableSource.replace(/\s+/g, ' ');
  // 还原基准：窗口化开启且有效时用窗口起点，否则 0——序号错位只发生在
  // 「窗口化曾开启后数据缩量回落直渲」这条路径，基准必须随之归零
  assert.match(
    flat,
    /const rowIndexBase = windowingEnabled && renderWindow\.count > 0 \? renderWindow\.start : 0;/,
  );
  assert.match(flat, /\.\.\.hitRowDataAttr\(rowIndexBase \+ \(index \?\? 0\)\)/);
  assert.match(flat, /findRowState\?\.\(rowIndexBase \+ index\)/);
});

test('区域壳 onCursorOutOfView 滑窗补偿：命中行在窗外时直推 scrollTop', () => {
  const flat = regionSource.replace(/\s+/g, ' ');
  assert.match(flat, /onCursorOutOfView: \(rowIndex\) =>/);
  assert.match(
    flat,
    /scroller\.scrollTop = Math\.max\(0, rowH \* rowIndex - scroller\.clientHeight \/ 2\)/,
    '窗外命中行按行高直推 scrollTop（资源中心先例同款），滚动监听随后滑窗渲染该行',
  );
  // rows 是全量可见集（不预切片）：命中计数覆盖整页所见集，窗外行可命中
  assert.match(flat, /rows: table\.dataSource/);
});

// ── ④ 渲染行为源码断言 ──────────────────────────────────────────────────────

test('小表直渲：滚动监听不挂（total 传 0）、阈值门控在场', () => {
  const flat = tableSource.replace(/\s+/g, ' ');
  assert.match(flat, /const windowingEnabled = shouldWindowTable\(dataSource\.length\);/);
  // 阈值关闭时 hook 拿 total=0 → 不 querySelector、不挂 scroll listener
  assert.match(flat, /total: windowingEnabled \? dataSource\.length : 0,/);
});

test('结构性收敛守卫：renderWindow 状态不得回流页面（滑移只重渲表格子树）', () => {
  assert.doesNotMatch(
    pageSource,
    /renderWindow|WindowedRenderView|useTableWindowSync/,
    'renderWindow 住在 ConnectionsTable；页面持有即滑移重渲整页（2026-11-18 判例根因）',
  );
  // 页面喂全量可见集（切片在表内）；表组件持有窗口状态
  assert.match(pageSource, /dataSource=\{visibleSource\}/);
  assert.match(tableSource, /useState<WindowedRenderView>/);
});

test('占位 wrapper 身份恒定（deps 全空）+ 走共享测量行工具：防 tbody 重挂丢焦点', () => {
  // 2026-11-19 实测判例：wrapper 依赖含 spacers → 每次滑移新函数身份 →
  // antd 视作换组件 → 整表 tbody 重挂载 → activeElement 退化 <body>
  // 2026-12-02：wrapper 装配收进 features/windowedTableTbody（两表共用），
  // 「身份恒定」机制断言改读该文件；表组件必须消费共享 hook。
  const flat = tableSource.replace(/\s+/g, ' ');
  assert.match(flat, /useWindowedTbodyComponents<InfrastructureConnectionVO>\(/, '表组件未接共享装配');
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
  const flat = tableSource.replace(/\s+/g, ' ');
  // 锚点机制（2026-11-19 实测：窗口重算卸载聚焦行 → activeElement 退化 body）
  assert.match(flat, /anchorIndex: navAnchorIndex,/);
  assert.match(flat, /ensureWindowIncludes|anchorIndex: navAnchorIndex/);
  // 窗外目标行：直推 scrollTop 滑窗 + pendingFocus 在重渲后落焦
  assert.match(flat, /pendingFocusKeyRef\.current = targetKey;/);
  assert.match(flat, /scroller\.scrollTop = Math\.max\(0, rowH \* target - scroller\.clientHeight \/ 2\);/);
  // 2026-12-02 行键盘分派单源：方向键动作经 rowNavKeyOf 转算法键后仍走窗口化导航
  // （handleRowNavigate + pendingFocus），不得改回本地 DOM 焦点移动。
  assert.match(flat, /handleRowNavigate\(record, rowNavKeyOf\(action\) as RowNavKey\)/);
});
