// 资源中心列漏斗（2026-11-21 W-FACET，标杆 ES 控制台 BrowserView QRT 列漏斗法则）的 spec。
//
// 覆盖：
// ① 值分布装配纯函数（计数降序 / share / barPercent 归一 / 零计数与空值剔除）；
// ② mini-bar 宽度（最长满格、下限 2% 防零宽不可见、非正计数为 0）；
// ③ 点选回写筛选的对称切换（追加保序 / 移除 / 不动入参）；
// ④ 值内搜索（value 与 label 双通道、大小写不敏感、空关键词全量）；
// ⑤ 当前页降级聚合（数组字段展平、空串剔除——「基于当前页」口径的数据面）；
// ⑥ tone → CSS 色变量映射（分类/语义 token、未知 tone 中性兜底）；
// ⑦ 组件与页面接线的源码契约锁（Esc 关闭 / aria-expanded / 键盘导航 / 「基于当前页」
//    降级标注 / mini-bar 复用 coverage 轨道类 / 四列挂载与主筛选回写单口）——
//    node:test 无浏览器环境，antd Popover 组件树按本仓惯例（configCenterDrawerContract
//    判例）锁源码文本，一律 stripComments（注释里的中文说明不算代码）。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { register } from 'node:module';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

// columnFunnelView.ts 运行时引 resourceLocatorView / connectionCapabilities 等
// vite 风格无扩展名模块——测试进程内补解析（manualCopy.test.ts 同款判例）；
// 动态 import 保证 register 先于模块图求值。
register('./helpers/ts-extension-resolver.mjs', import.meta.url);
const {
  RESOURCE_FUNNEL_TONES,
  aggregateArrayFieldDistribution,
  buildFunnelEntries,
  filterFunnelEntries,
  funnelBarWidth,
  funnelToneColorVar,
  toggleFunnelValue,
} = await import('../src/features/resource-locator/columnFunnelView.ts');
type FunnelEntry = Awaited<typeof import('../src/features/resource-locator/columnFunnelView.ts')>['FunnelEntry'];

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const funnelTsx = read('../src/features/resource-locator/ColumnFunnel.tsx');
const locatorPage = resourceLocatorImplementationSource();

/* ═══ ① 值分布装配 ═══ */

test('buildFunnelEntries：计数降序，share 按 total、barPercent 按最大值归一（最长满格）', () => {
  const entries = buildFunnelEntries(
    [
      { value: 'MYSQL', count: 120 },
      { value: 'KAFKA', count: 30 },
      { value: 'ES', count: 60 },
    ],
    (value) => `label-${value}`,
    () => 'violet',
  );
  assert.equal(entries.length, 3);
  assert.equal(entries[0].value, 'MYSQL', '计数最大的值必须排首位');
  assert.equal(entries[0].count, 120);
  assert.equal(entries[0].share, 120 / 210, 'share 分母是分布内总计数');
  assert.equal(entries[0].barPercent, 100, '最长值 mini-bar 满格');
  assert.equal(entries[1].value, 'ES');
  assert.equal(entries[1].barPercent, 50, '60/120 按最大值归一');
  assert.equal(entries[2].value, 'KAFKA');
  assert.equal(entries[2].barPercent, 25);
  assert.equal(entries[2].share, 30 / 210);
});

test('buildFunnelEntries：零计数与空值剔除；同计数按值字典序稳定排序', () => {
  const entries = buildFunnelEntries(
    [
      { value: 'B', count: 5 },
      { value: '', count: 9 },
      { value: 'A', count: 0 },
      { value: 'C', count: 5 },
    ],
    (value) => value,
    () => 'neutral',
  );
  assert.deepEqual(entries.map((entry) => entry.value), ['B', 'C']);
});

test('buildFunnelEntries：label 与 tone 逐值映射（值名与 mini-bar 色与表格单元格同口径）', () => {
  const entries = buildFunnelEntries(
    [{ value: 'TABLE', count: 1 }],
    (value) => `L(${value})`,
    (value) => `T(${value})`,
  );
  assert.equal(entries[0].label, 'L(TABLE)');
  assert.equal(entries[0].tone, 'T(TABLE)');
});

/* ═══ ② mini-bar 宽度 ═══ */

test('funnelBarWidth：非正计数或空分布为 0；下限 2% 防零宽不可见；上限 100%', () => {
  assert.equal(funnelBarWidth(0, 100), 0);
  assert.equal(funnelBarWidth(10, 0), 0);
  assert.equal(funnelBarWidth(100, 100), 100);
  assert.equal(funnelBarWidth(1, 1000), 2);
  assert.equal(funnelBarWidth(5000, 100), 100);
  assert.equal(funnelBarWidth(30, 120), 25);
});

/* ═══ ③ 点选回写筛选 ═══ */

test('toggleFunnelValue：未选追加到尾部保持既有序，已选移除，返回新数组不动入参', () => {
  assert.deepEqual(toggleFunnelValue([], 'MYSQL'), ['MYSQL']);
  const before = ['MYSQL', 'KAFKA'];
  const after = toggleFunnelValue(before, 'ES');
  assert.deepEqual(after, ['MYSQL', 'KAFKA', 'ES'], '追加不重排既有选中序');
  assert.deepEqual(toggleFunnelValue(after, 'MYSQL'), ['KAFKA', 'ES']);
  assert.deepEqual(before, ['MYSQL', 'KAFKA'], '入参数组不得被原地修改');
});

/* ═══ ④ 值内搜索 ═══ */

const searchEntries: FunnelEntry[] = [
  { value: 'STRUCTURE_DRIFT', label: '结构漂移', count: 3, share: 0.3, barPercent: 60, tone: 'warning' },
  { value: 'CONSISTENT', label: '结构一致', count: 7, share: 0.7, barPercent: 100, tone: 'success' },
];

test('filterFunnelEntries：value 通道大小写不敏感命中', () => {
  assert.deepEqual(
    filterFunnelEntries(searchEntries, 'drift').map((entry) => entry.value),
    ['STRUCTURE_DRIFT'],
  );
});

test('filterFunnelEntries：label 通道命中中文标签（记得文案不记得枚举值也能筛）', () => {
  assert.deepEqual(
    filterFunnelEntries(searchEntries, '一致').map((entry) => entry.value),
    ['CONSISTENT'],
  );
});

test('filterFunnelEntries：空关键词返回全量副本；无命中返回空', () => {
  assert.equal(filterFunnelEntries(searchEntries, '   ').length, 2);
  assert.deepEqual(filterFunnelEntries(searchEntries, 'zzz'), []);
  const all = filterFunnelEntries(searchEntries, '');
  assert.notEqual(all, searchEntries, '空关键词也返回副本，防外部原地排序污染');
});

/* ═══ ⑤ 当前页降级聚合 ═══ */

test('aggregateArrayFieldDistribution：数组字段展平计数，空值/空串剔除（「基于当前页」口径）', () => {
  const rows = [
    { environments: ['prod', 'uat'] },
    { environments: ['prod'] },
    { environments: [] },
    { environments: undefined },
    { environments: ['  '] },
    { environments: ['qa', 'prod'] },
  ];
  const counts = aggregateArrayFieldDistribution(rows, (row) => row.environments);
  const byValue = new Map(counts.map((row) => [row.value, row.count] as const));
  assert.equal(byValue.get('prod'), 3);
  assert.equal(byValue.get('uat'), 1);
  assert.equal(byValue.get('qa'), 1);
  assert.equal(counts.filter((row) => !row.value.trim()).length, 0, '空白串不得成为分布键');
});

/* ═══ ⑥ tone → CSS 色变量 ═══ */

test('RESOURCE_FUNNEL_TONES.environment：生产=warning 琥珀独占，其余走分类色 cyan', () => {
  assert.equal(RESOURCE_FUNNEL_TONES.environment('prod'), 'warning');
  assert.equal(RESOURCE_FUNNEL_TONES.environment('uat'), 'cyan');
});

test('funnelToneColorVar：语义/分类 token 映射，未知 tone 兜底中性灰（mini-bar 永不裸写色值）', () => {
  assert.equal(funnelToneColorVar('success'), 'var(--qh-success)');
  assert.equal(funnelToneColorVar('warning'), 'var(--qh-warning)');
  assert.equal(funnelToneColorVar('violet'), 'var(--infra-violet)');
  assert.equal(funnelToneColorVar('cyan'), 'var(--infra-cyan)');
  assert.equal(funnelToneColorVar('purple'), 'var(--infra-purple)');
  assert.equal(funnelToneColorVar('whatever-unknown'), 'var(--qh-text-secondary)');
});

/* ═══ ⑦ 组件与页面接线契约锁（源码文本，stripComments 后） ═══ */

test('契约①：漏斗钮键盘可达——aria-expanded 受控、Esc 显式关闭（不赌 antd Popover 默认行为）', () => {
  assert.match(funnelTsx, /aria-expanded=\{open\}/, '漏斗钮必须暴露展开态');
  assert.match(funnelTsx, /aria-haspopup/, '弹层语义必须可达性声明');
  assert.match(
    funnelTsx,
    /event\.key === 'Escape'[\s\S]{0,80}setOpen\(false\)/,
    'Esc 必须显式 setOpen(false) 关闭面板',
  );
});

test('契约②：面板键盘导航——↑/↓ 环移高亮项、Enter/Space 切换选中', () => {
  assert.match(funnelTsx, /'ArrowDown' \|\| event\.key === 'ArrowUp'/, '缺少上下键导航');
  assert.match(
    funnelTsx,
    /event\.key === 'Enter' \|\| event\.key === ' '/,
    '缺少 Enter/Space 点选即筛',
  );
  assert.match(funnelTsx, /onToggle\(entry\.value\)/, '键盘选中必须与鼠标点选走同一回写口');
});

test('契约③：mini-bar 复用 coverage 胶囊轨道类，色走 funnelToneColorVar（token 级联换肤）', () => {
  assert.match(funnelTsx, /infra-heading-coverage-track/, '轨道几何必须复用既有类，不另造一套');
  assert.match(funnelTsx, /infra-heading-coverage-fill/, '填充复用既有类');
  assert.match(funnelTsx, /funnelToneColorVar\(entry\.tone\)/, '填充色必须走 tone→token 映射');
});

test('契约④：值内搜索框与 DOM 锚点类名（测试/调试的 querySelector 入口）', () => {
  assert.match(funnelTsx, /infra-column-funnel-search/, '搜索框类名锚点缺失');
  // 2026-12-03 收编 InlineSearch：aria-label 由组件的 ariaLabel 属性落到输入框（含必填类型）。
  assert.match(funnelTsx, /ariaLabel=\{`\$\{label\} 值内搜索`\}/, '搜索框必须有 aria-label');
  assert.match(funnelTsx, /infra-column-funnel-list/, '值列表类名锚点缺失');
  assert.match(funnelTsx, /infra-column-funnel-trigger/, '漏斗钮类名锚点缺失');
});

test('契约⑤：诚实口径——「基于当前页」降级标注必须在面板明示', () => {
  assert.match(funnelTsx, /基于当前页/, '降级口径标注缺失（不得冒充全量）');
  assert.match(funnelTsx, /全量口径 · catalog-stats/, '全量口径也应标注来源');
});

test('契约⑥：点选与 chip 移除同走 onToggle 单口；列头事件不外溢（不误触列宽拖拽）', () => {
  assert.match(funnelTsx, /onClose=\{\(event\) => \{[\s\S]{0,120}onToggle\(value\)/, 'chip 移除必须回写主筛选');
  assert.match(funnelTsx, /onMouseDown=\{\(event\) => event\.stopPropagation\(\)\}/, '漏斗钮必须阻断列宽拖拽误触');
});

test('契约⑦：页面四列挂载 + 回写主筛选用既有字段（updateFilter 单口，不另立筛选状态）', () => {
  assert.match(locatorPage, /attachColumnFunnels\(columns, funnelPanels\)/, '漏斗装配必须套在列工厂产物上');
  for (const [dataIndex, queryKey] of [
    ['resourceType', 'resourceTypes'],
    ['productType', 'productTypes'],
    ['environments', 'environments'],
    ['structureStatus', 'structureStatuses'],
  ] as const) {
    assert.ok(locatorPage.includes(`${dataIndex}: {`), `漏斗面板缺少 ${dataIndex} 列挂载`);
    assert.match(
      locatorPage,
      new RegExp(`toggleFunnelValue\\(query\\.${queryKey}`),
      `${dataIndex} 列点选必须回写 query.${queryKey}`,
    );
    assert.match(
      locatorPage,
      new RegExp(`updateFilter\\('${queryKey}'`),
      `${dataIndex} 列回写必须走 updateFilter('${queryKey}') 主筛选单口`,
    );
  }
});

/* 契约⑧随迁（2026-11-21 波7 K5）：环境列由「恒当前页」升级为「有全量则全量+标注，
   否则当前页」——后端 catalog-stats 新增 environmentCounts 字段（全量环境维聚合）后
   环境列切 catalog-stats 口径；旧后端该字段缺席（undefined）或该维聚合失败（null）
   时维持当前页聚合。判据依赖后端字段而非前端硬编码——「缺席=undefined/null」的
   诚实降级语义与三列 stats 缺席降级完全同构（resourceDistribution.test.ts 契约①
   另有环境列判据的正反向锁，此处保留页面装配层视角）。 */
test('契约⑧：数据源决策落地——REST catalog-stats 四列优先（环境列依赖 environmentCounts），缺席降级当前页', () => {
  assert.match(locatorPage, /catalogStats\?\.typeCounts\?\.length/, '资源类型分布必须优先 REST stats');
  assert.match(locatorPage, /catalogStats\?\.productTypeCounts\?\.length/, '产品分布必须优先 REST stats');
  assert.match(locatorPage, /catalogStats\?\.structureCounts\?\.length/, '结构状态分布必须优先 REST stats');
  assert.match(
    locatorPage,
    /const environmentRows = catalogStats\?\.environmentCounts\?\.length/,
    '环境列必须优先消费 environmentCounts 全量分布（在场即切 catalog-stats 口径）',
  );
  assert.match(
    locatorPage,
    /: \{ rows: pageRows\(\(row\) => row\.environments \?\? \[\]\), scope: 'current-page' as const \}/,
    'environmentCounts 缺席/null 必须回退当前页聚合并标 current-page（不得冒充全量）',
  );
  assert.match(locatorPage, /aggregateArrayFieldDistribution\(records/, '降级聚合必须消费当前已加载行');
});
