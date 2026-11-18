// **miscUiTests 合集**（2026-11-16 合并）
//
// 由 4 个「无文档/脚本引用」的独立测试文件合并：
//   - darkModeBanner.test.ts
//   - datetimePresentation.test.ts
//   - sessionBannerMemory.test.ts
//   - tableAlignCore.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { formatDateTime, formatRelativeTime, formatDuration } from '../src/utils/datetime.ts';
import { computeMatchedRows, firstHitCell, capMatched, isSearching } from '../src/features/table-align/searchCore.ts';
import { createAutoRefreshController } from '../src/features/table-align/autoRefreshCore.ts';
import { toCsv, toJson, toMarkdown } from '../src/features/table-align/tableExport.ts';
import { createSearchDebounceCore } from '../src/features/table-align/searchDebounce.ts';
import { aggCellText, rowCountText } from '../src/features/table-align/aggSummary.ts';
import { targetRowIndex } from '../src/features/table-align/rowNav.ts';
import { stripComments } from './helpers/sourceText.ts';

// ── 原 darkModeBanner.test.ts ────────────────────────────
{
/**
 * **深色模式横幅守卫**（2026-11-14）。
 *
 * <h3>为什么补这条</h3>
 * 实测深色模式下 `infra-slim-alert` 系列（连接页 5 处 Alert：离线条 / 来源横幅 /
 * 加载失败 / 快照横幅 / 来源健康详情）**仍是浅色底 + 深色字**，与整页深色画面割裂。
 *
 * 根因不是"忘了写样式"，而是**作用域错位**：`antd-dark-vars.css` 的暗色变量只作用于
 * `html[data-theme='dark'] [class*='css-var-']`，而这些 Alert 渲染在 ConfigProvider
 * 容器之外，拿不到翻转后的 `--ant-color-*-bg`。
 *
 * 这类问题**所有现存守卫都看不见**：源码里有暗色变量（断言通过）、有 Alert（断言通过）、
 * 构建通过——只有真的截一张深色图才看得出来。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>`infra-slim-alert` 必须有 `html[data-theme='dark']` 作用域的底色覆盖；</li>
 *   <li>覆盖值必须来自语义令牌或 color-mix 派生，**不得硬编码 hex**；</li>
 *   <li>warning / error / info 三种语气都要覆盖（少一种就会有一处漏白）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const polish = stripComments(readFileSync(join(CONSOLE, 'src', 'styles', 'polish.css'), 'utf8')).replace(/\r\n/g, '\n');

test('深色下横幅必须有作用域覆盖（否则浅色底与整页割裂）', () => {
  assert.match(
    polish,
    /html\[data-theme='dark'\] \.infra-slim-alert/,
    'infra-slim-alert 缺少 html[data-theme=dark] 作用域的覆盖——深色下会保持浅色底',
  );
});

test('警告 / 错误 / 信息三种语气都要覆盖（少一种就有一处漏白）', () => {
  for (const tone of ['warning', 'error', 'info']) {
    assert.match(
      polish,
      new RegExp(`html\\[data-theme='dark'\\][^{]*ant-alert-${tone}`),
      `深色下缺少 ${tone} 语气的横幅底色覆盖`,
    );
  }
});

test('覆盖值来自令牌或 color-mix，不得硬编码颜色', () => {
  // 抽出所有深色横幅规则块
  const blocks = [...polish.matchAll(/html\[data-theme='dark'\][^{]*\.infra-slim-alert[^{]*\{([^}]*)\}/g)]
    .map((m) => m[1]);
  assert.ok(blocks.length > 0, '找不到深色横幅规则块');
  for (const block of blocks) {
    assert.doesNotMatch(
      block,
      /#[0-9a-fA-F]{3,8}\b|rgba?\(/,
      `深色横幅规则里出现硬编码颜色（应走 var(--qh-*) 或 color-mix）：${block.trim().slice(0, 80)}`,
    );
  }
});

test('深色横幅用到的每个 var() 都在 tokens.css 里声明过', () => {
  const tokens = stripComments(readFileSync(join(CONSOLE, 'src', 'design', 'tokens.css'), 'utf8'));
  const blocks = [...polish.matchAll(/html\[data-theme='dark'\][^{]*\.infra-slim-alert[^{]*\{([^}]*)\}/g)]
    .map((m) => m[1])
    .join('\n');
  const used = [...new Set([...blocks.matchAll(/var\((--[\w-]+)\)/g)].map((m) => m[1]))];
  assert.ok(used.length > 0, '深色横幅规则没有引用任何令牌');
  const missing = used.filter((name) => !tokens.includes(`${name}:`));
  assert.deepEqual(missing, [], `这些令牌没在 tokens.css 里声明（会静默回退成透明）：${missing.join(', ')}`);
});
}

// ── 原 datetimePresentation.test.ts ──────────────────────
{
// 213 批体验审计#5/#11：相对时间与耗时进位——两页共享的唯一实现（原两页各复制
// 一份 formatDateTime、耗时裸 ms 直出）。now 注入保证断言不随时钟漂移。

const NOW = Date.parse('2026-09-09T12:00:00+08:00');

test('formatDateTime：空值与非法值如实出「-」', () => {
  assert.equal(formatDateTime(null), '-');
  assert.equal(formatDateTime(undefined), '-');
  assert.equal(formatDateTime(''), '-');
  assert.equal(formatDateTime('not-a-date'), '-');
});

test('formatDateTime：合法值输出 zh-CN 完整时间戳', () => {
  // 展示层按运行环境本地时区格式化（运维看的是本机时间）；断言同样按本地时间推导，
  // 否则 CI（UTC）下 12:34+08:00 会变成 04:34 红。
  const value = '2026-09-09T12:34:56+08:00';
  const local = new Date(value);
  const text = formatDateTime(value);
  const two = (n: number) => String(n).padStart(2, '0');
  assert.match(text, new RegExp(String(local.getFullYear())));
  assert.match(text, new RegExp(two(local.getMonth() + 1)));
  assert.match(text, new RegExp(`${two(local.getHours())}:${two(local.getMinutes())}`));
});

test('formatRelativeTime：阶梯语义（刚刚/分钟/小时/昨天/天）', () => {
  assert.equal(formatRelativeTime('2026-09-09T11:59:40+08:00', NOW), '刚刚');
  assert.equal(formatRelativeTime('2026-09-09T11:55:00+08:00', NOW), '5 分钟前');
  assert.equal(formatRelativeTime('2026-09-09T09:00:00+08:00', NOW), '3 小时前');
  assert.equal(formatRelativeTime('2026-09-08T10:00:00+08:00', NOW), '昨天');
  assert.equal(formatRelativeTime('2026-09-04T12:00:00+08:00', NOW), '5 天前');
});

test('formatRelativeTime：超一个月回退短日期，未来值回退绝对时间（不猜）', () => {
  // 短日期按本地时区出 MM/DD（UTC 下 08-01T00:00+08:00 落在 07/31）；期望值同源推导。
  const old = new Date('2026-08-01T00:00:00+08:00');
  const mmdd = `${String(old.getMonth() + 1).padStart(2, '0')}/${String(old.getDate()).padStart(2, '0')}`;
  assert.equal(formatRelativeTime('2026-08-01T00:00:00+08:00', NOW), mmdd);
  const future = formatRelativeTime('2027-01-01T00:00:00+08:00', NOW);
  assert.match(future, /^2026|^2027|\/|年/);
});

test('formatRelativeTime：空值与非法值「-」', () => {
  assert.equal(formatRelativeTime(null, NOW), '-');
  assert.equal(formatRelativeTime('garbage', NOW), '-');
});

test('formatDuration：秒以下 ms 原值，以上进位秒（万级毫秒一眼可读）', () => {
  assert.equal(formatDuration(null), '-');
  assert.equal(formatDuration(undefined), '-');
  assert.equal(formatDuration(0), '0 ms');
  assert.equal(formatDuration(840), '840 ms');
  assert.equal(formatDuration(12340), '12.34 s');
  assert.equal(formatDuration(61_000), '61.00 s');
});
}

// ── 原 sessionBannerMemory.test.ts ───────────────────────
{
// 记忆性 #10（2026-09-05）+ 权限可疑点 4 透明化（2026-09-05）契约：
// 横幅关闭记忆 sessionStorage 化（hook 存在+两页接线+独立 key+降级守卫），
// 三段能力面板的「快照时点」口径标注锚定（拿走标注=对账口径失明）。

const hookSource = stripComments(readFileSync(
  new URL('../src/hooks/useSessionDismissedBanners.ts', import.meta.url),
  'utf8',
));
const connectionsSource = stripComments(readFileSync(
  new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
  'utf8',
));
const locatorSource = stripComments(readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
));

test('session banner hook persists through sessionStorage with degraded fallback', () => {
  assert.ok(hookSource.includes('sessionStorage.getItem'));
  assert.ok(hookSource.includes('sessionStorage.setItem'));
  // node/私密模式无 storage 时不抛（静默降级组件态）
  assert.ok(hookSource.includes('catch'));
  // 持久化的是数组 JSON，且只存 string 元素（脏数据过滤）
  assert.ok(hookSource.includes('JSON.parse'));
  assert.ok(hookSource.includes('typeof value === \'string\''));
});

test('both pages wire the session-dismissed banners with distinct storage keys', () => {
  assert.ok(connectionsSource.includes('useSessionDismissedBanners('));
  assert.ok(connectionsSource.includes('infra.connections.dismissedBanners.v1'));
  assert.ok(locatorSource.includes('useSessionDismissedBanners('));
  assert.ok(locatorSource.includes('infra.locator.dismissedBanners.v1'));
  // 旧组件态实现不应残留（回退=刷新重弹，#10 失效）
  assert.ok(!connectionsSource.includes(
    'const [dismissedBanners, setDismissedBanners] = useState'));
  assert.ok(!locatorSource.includes(
    'const [dismissedBanners, setDismissedBanners] = useState'));
});

test('permission enumeration panel carries snapshot-time caveat', () => {
  assert.ok(connectionsSource.includes('能力口径：快照时点'));
  // 标注必须锚定快照时间字段（拿掉时间=口径声明退化成空话）
  assert.ok(connectionsSource.includes('selected.lastVerifiedAt'));
  assert.ok(connectionsSource.includes('与实时判定可能存在时窗差'));
});
}

// ── 原 tableAlignCore.test.ts ────────────────────────────
{
/* 二百三十八批 I2：table-align 纯核心（es useGridSearch/useAutoRefresh/导出族的对齐口径） */

const ROWS = [
  { id: 'a', name: 'banana', env: 'prd' },
  { id: 'b', name: 'apple', env: 'uat' },
  { id: 'c', name: 'pineapple', env: 'prd' },
];
const COLS = ['name', 'env'];
const getText = (row: typeof ROWS[number], col: string) => String((row as any)[col] ?? '');

test('computeMatchedRows：kw 空白返回原数组引用（不过滤）；命中保持原序', () => {
  const blank = computeMatchedRows(ROWS, COLS, getText, '   ');
  assert.equal(blank.length, 3);
  assert.deepEqual(blank, ROWS);
  const hit = computeMatchedRows(ROWS, COLS, getText, 'apple');
  assert.deepEqual(hit, [ROWS[1], ROWS[2]]); // apple + pineapple（子串命中）
});

test('多列任一命中即保留；大小写不敏感', () => {
  assert.deepEqual(computeMatchedRows(ROWS, COLS, getText, 'PRD').map(r => r.id), ['a', 'c']);
});

test('capMatched：超限截断+标记', () => {
  const many = Array.from({ length: 50 }, (_, i) => ({ id: String(i) }));
  const { rows, capped } = capMatched(many, 10);
  assert.equal(rows.length, 10);
  assert.equal(capped, true);
  assert.equal(capMatched(many.slice(0, 5), 10).capped, false);
});

test('firstHitCell：返回首个命中列；无命中 null；isSearching 口径', () => {
  assert.deepEqual(firstHitCell(ROWS[1], COLS, getText, 'apple'), { col: 'name', text: 'apple' });
  assert.equal(firstHitCell(ROWS[0], COLS, getText, 'zzz'), null);
  assert.equal(isSearching('  '), false);
  assert.equal(isSearching('an'), true);
});

test('autoRefreshController 生命周期（mock.timers）', async (t) => {
  t.mock.timers.enable({ apis: ['setInterval'] });
  let ticks = 0;
  let visible = true;
  let blocked = false;
  const ctrl = createAutoRefreshController(() => { ticks++; }, {
    ms: () => 100,
    guard: () => !blocked, // tick 再验语义：blocked=true 期间跳过本轮
    isVisible: () => visible,
  });
  ctrl.setOn(true);
  await t.mock.timers.tick(350);
  assert.equal(ticks, 3); // 100/200/300
  ctrl.setVisible(false);
  await t.mock.timers.tick(500);
  assert.equal(ticks, 3, '页面隐藏后不触发');
  ctrl.setVisible(true);
  blocked = true;
  await t.mock.timers.tick(300);
  assert.equal(ticks, 3, 'guard 拦截时不触发');
  blocked = false;
  await t.mock.timers.tick(300);
  assert.equal(ticks, 6, '解除拦截后恢复触发（400/500/600）');
  ctrl.setOn(false);
  await t.mock.timers.tick(500);
  assert.equal(ticks, 6, 'setOn(false) 后停');
});

test('autoRefreshController：ms=0 不启动；guard 全程 false 不触发（mock.timers）', (t) => {
  t.mock.timers.enable({ apis: ['setInterval'] });
  let ticks = 0;
  const c0 = createAutoRefreshController(() => { ticks++; }, { ms: () => 0 });
  c0.setOn(true);
  t.mock.timers.tick(1000);
  assert.equal(ticks, 0);
  const c1 = createAutoRefreshController(() => { ticks++; }, { ms: () => 50, guard: () => false });
  c1.setOn(true);
  t.mock.timers.tick(1000);
  assert.equal(ticks, 0, 'guard 全程拦截');
  c0.setOn(false); c1.setOn(false);
});

test('autoRefreshController：ms=0 时 setOn(true) 不启动；guard 全程 false 不触发', async () => {
  let ticks = 0;
  const c0 = createAutoRefreshController(() => { ticks++; }, { ms: () => 0 });
  c0.setOn(true);
  await new Promise(r => setTimeout(r, 200));
  assert.equal(ticks, 0);
  const c1 = createAutoRefreshController(() => { ticks++; }, { ms: () => 50, guard: () => false });
  c1.setOn(true);
  await new Promise(r => setTimeout(r, 200));
  assert.equal(ticks, 0);
  c1.setOn(false);
  c1.stop();
});

test('导出组装：CSV 转义/JSON 对象化/MD 表格', () => {
  const head = ['id', 'name'];
  assert.equal(toCsv(head, [['a', 'x"y']]), '"id","name"\n"a","x""y"');
  assert.deepEqual(JSON.parse(toJson(head, [['a', 'x"y']])), [{ id: 'a', name: 'x"y' }]);
  assert.ok(toMarkdown(head, [['a', 'b']]).includes('| a | b |'));
});

/* 二百四十四批·校准：搜索防抖核心（es useGridSearch debounceMs=150+关闭立即清） */
test('searchDebounceCore：input 延迟生效；连续键入重置计时', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const applied: string[] = [];
  const core = createSearchDebounceCore(150, (kw) => applied.push(kw));
  core.input('a');
  await t.mock.timers.tick(100);
  assert.equal(applied.length, 0, '未到 150ms 不生效');
  core.input('ap');
  await t.mock.timers.tick(100);
  assert.equal(applied.length, 0, '连续键入重置计时');
  await t.mock.timers.tick(50);
  assert.deepEqual(applied, ['ap'], '最后一次键入后 150ms 生效');
  core.dispose();
});

test('searchDebounceCore：reset 挂起作废+立即生效空词；dispose 不触发', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const applied: string[] = [];
  const core = createSearchDebounceCore(150, (kw) => applied.push(kw));
  core.input('abc');
  core.reset();
  assert.deepEqual(applied, [''], '关闭立即清，不等防抖');
  await t.mock.timers.tick(200);
  assert.equal(applied.length, 1, '挂起计时已作废');
  core.input('x');
  core.dispose();
  await t.mock.timers.tick(200);
  assert.equal(applied.length, 1, 'dispose 后挂起不触发');
});

/* 二百四十四批（I3 尾巴）：聚合条文本口径（summarize 消费方） */
test('aggCellText：数值列 Σ/均/极差；非数值列 null；distinct 单值不展示', () => {
  assert.equal(
    aggCellText('numeric', [1, 2, 3, 100]),
    `Σ ${100 + 6} · 均 26.5 · 1~100`,
  );
  assert.equal(aggCellText('numeric', ['a', null, undefined]), null, '无数值格不给聚合（isFinite 铁律）');
  assert.equal(aggCellText('numeric', [5]), 'Σ 5 · 均 5 · 5~5');
  assert.equal(aggCellText('distinct', ['MYSQL', 'MYSQL', 'ES']), '2 种');
  assert.equal(aggCellText('distinct', ['MYSQL', 'MYSQL']), null, '单一取值零噪音');
  assert.match(rowCountText(12345), /12,345 行/);
});

/* 二百四十四批（键盘语义对位）：行导航目标行号——钳位即停不回绕（es 同口径） */
test('targetRowIndex：↑↓ 邻移、Home/End 端点、边界 null、空表/非法 current null', () => {
  const total = 5;
  assert.equal(targetRowIndex(2, total, 'ArrowDown'), 3);
  assert.equal(targetRowIndex(2, total, 'ArrowUp'), 1);
  assert.equal(targetRowIndex(4, total, 'ArrowDown'), null, '到尾即停');
  assert.equal(targetRowIndex(0, total, 'ArrowUp'), null, '到头即停');
  assert.equal(targetRowIndex(2, total, 'Home'), 0);
  assert.equal(targetRowIndex(0, total, 'Home'), null, '已在首行不重复定位');
  assert.equal(targetRowIndex(2, total, 'End'), 4);
  assert.equal(targetRowIndex(4, total, 'End'), null);
  assert.equal(targetRowIndex(0, 0, 'ArrowDown'), null, '空表');
  assert.equal(targetRowIndex(-1, total, 'ArrowDown'), null, '非法 current');
});
}
