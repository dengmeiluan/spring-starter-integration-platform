import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import {
  CODE_WINDOW_OVERSCAN_LINES,
  calculateCodeLineWindow,
  findHitLineNumbers,
  scrollTopForLine,
} from '../src/features/config-center/virtualizedLines.ts';

/*
 * 超大配置窗口化渲染的契约锁（2026-11-20 W19）。
 *
 * 锚点：ConfigContentDrawer 原「>4000 行回退纯文本」分支——检索/命中导航/键值
 * 分色全灭。本批升级为窗口化渲染后，这里锁住四件事：窗口计算纯函数行为、
 * 检索命中行号索引、滚动同步性能范式（passive + rAF）、≤4000 行路径零改动
 * （分流常量与 structured 全量路径原样保留）。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');
const virtualized = read('../src/features/config-center/VirtualizedCodeLines.tsx');

/*
 * ── 窗口计算纯函数 ────────────────────────────────────────────────
 */

test('过扫口径：视口上下各 200 行（任务钉的 ±200）', () => {
  assert.equal(CODE_WINDOW_OVERSCAN_LINES, 200, '过扫行数被改动——窗口口径与说明文案/契约漂移');
});

test('窗口计算：视口内窗口覆盖可见区并两侧各留 200 行缓冲', () => {
  // 10000 行、行高 20、视口 600px（30 行可见）、scrollTop=4000（首见行 200）
  const view = calculateCodeLineWindow(4000, 600, 20, 10_000);
  assert.equal(view.start, 0, '首屏（scrollTop=4000 之前还有足够缓冲）窗口起点应为 0');
  // 视口 30 行 + 上下过扫 2×200 = 430 行起步
  assert.ok(view.count >= 30 + 2 * 200, `窗口行数 ${view.count} 不足「视口+上下过扫」`);
  assert.ok(view.count <= 10_000, '窗口不得超出总行数');
});

test('窗口计算：深滚时起点跟随 scrollTop，且终点不越界', () => {
  const view = calculateCodeLineWindow(200 * 20, 600, 20, 1_000);
  assert.equal(view.start, 0, 'scrollTop 恰在过扫边界内时起点仍为 0');
  const deep = calculateCodeLineWindow(9_999 * 20, 600, 20, 10_000);
  assert.ok(deep.start + deep.count <= 10_000, '深滚到尾部窗口不得越界');
  assert.ok(deep.start >= 9_999 - 200, '尾部窗口起点应贴住末行减过扫');
});

test('窗口计算：行高非法（<=0）不产生 NaN/Infinity 窗口', () => {
  const view = calculateCodeLineWindow(100, 600, 0, 5_000);
  assert.ok(Number.isFinite(view.start) && Number.isFinite(view.count), '行高 0 时窗口必须回退安全默认（87，与表格同款）');
});

/*
 * ── 检索命中行号索引 ──────────────────────────────────────────────
 */

test('命中行号：升序全量索引、大小写不敏感、覆盖窗口外行', () => {
  const lines = ['alpha=1', 'beta=2', 'GAMMA=3', 'delta=alpha', '', 'alpha=9'];
  assert.deepEqual(findHitLineNumbers(lines, 'alpha'), [0, 3, 5]);
  assert.deepEqual(findHitLineNumbers(lines, 'GAMMA'), [2]);
});

test('命中行号：空/纯空白检索词返回空（与 ≤4000 路径 needle.trim() 口径一致）', () => {
  assert.deepEqual(findHitLineNumbers(['a=b'], ''), []);
  assert.deepEqual(findHitLineNumbers(['a=b'], '   '), []);
});

test('命中行号：无命中返回空数组而非 undefined', () => {
  assert.deepEqual(findHitLineNumbers(['a=b', 'c=d'], 'zzz'), []);
});

/*
 * ── 跳转定位 ──────────────────────────────────────────────────────
 */

test('跳转定位：目标行滚到视口中部；靠前行钳 0；行高非正数防御', () => {
  // 行 100、行高 20、视口 600：100*20 - 300 = 1700
  assert.equal(scrollTopForLine(100, 20, 600), 1700);
  // 行 5、行高 20、视口 600：5*20-300 为负，钳 0
  assert.equal(scrollTopForLine(5, 20, 600), 0);
  // 行高 0（未校准的脏值）不得产生 Infinity/NaN
  assert.ok(Number.isFinite(scrollTopForLine(100, 0, 600)));
});

/*
 * ── 滚动同步性能范式（源码契约）───────────────────────────────────
 */

test('滚动监听必须是 passive + rAF 合帧，卸载时清理（对齐仓内三处先例）', () => {
  assert.match(virtualized, /\{ passive: true \}/, 'scroll 监听必须 passive（否则滚动帧被阻塞）');
  const raf = (virtualized.match(/requestAnimationFrame\(/g) ?? []).length;
  assert.ok(raf >= 2, '窗口同步与行高校准都必须在 rAF 内做（挂载帧不强制同步布局）');
  assert.match(virtualized, /cancelAnimationFrame/, '必须 cancel 掉未执行的帧（防卸载后 setState）');
  assert.match(virtualized, /removeEventListener\('scroll'/, '卸载必须摘除 scroll 监听');
});

test('窗口外行以占位 div 撑滚动高度，且不进无障碍树', () => {
  assert.match(virtualized, /aria-hidden="true"/, '占位 div 必须 aria-hidden（屏幕阅读器不该读到空白块）');
  assert.match(virtualized, /height: startPad|startPad > 0/, '上占位高度必须由窗口起点×行高撑出');
});

test('行高校准必须走 getBoundingClientRect 实测（不是只靠估算常量）', () => {
  assert.match(virtualized, /getBoundingClientRect\(\)\.height/, '行高必须实测校准——估算值随字体令牌漂移');
});

/*
 * ── 抽屉分流与 ≤4000 路径零改动（源码契约）────────────────────────
 */

test('分流常量防回归：STRUCTURED_LINE_LIMIT 仍是 4000，且窗口化只发生在超限分支', () => {
  assert.match(drawer, /STRUCTURED_LINE_LIMIT = 4000/, '上限被改动——窗口化阈值是任务钉死的口径');
  assert.match(drawer, /overLimit = contentLines\.length > STRUCTURED_LINE_LIMIT/, '分流必须以总行数对 4000 判定');
  assert.match(drawer, /\{overLimit \? \(/, '超限分支必须在 JSX 里先行分流');
  assert.match(drawer, /: structured\(displayed\.content, displayed\.format, wrapLines, needle, expandedValues, toggleValue\)/, '非超限分支必须原样调用 structured（六参签名不变）');
});

test('≤4000 路径零改动：structured 内的检索过滤与全量 map 保持原形', () => {
  assert.match(
    drawer,
    /lines\.filter\(\(line\) => line\.toLowerCase\(\)\.includes\(lowerNeedle\)\)/,
    '≤4000 路径的「只渲染命中行」过滤必须保留——窗口化路径不做过滤（保行号）',
  );
  assert.match(
    drawer,
    /return visible\.map\(\(line, index\) => renderConfigLine\(line, `cc-\$\{index\}`, ctx\)\)/,
    '≤4000 路径必须仍是 visible 全量 map（key=可见序号，与历史行为一致）',
  );
});

test('窗口化路径复用同一单行渲染（分色继续工作）且 key 用原始行号', () => {
  assert.match(
    drawer,
    /renderLine=\{\(line, lineNumber\) => renderConfigLine\(line, `cc-\$\{lineNumber\}`, lineCtx\)\}/,
    '窗口化必须复用 renderConfigLine（键/值分色、JSON 四态对超大配置照常）',
  );
});

test('检索跳转：窗口化模式发 scrollRequest（目标行可能在窗口外，scrollIntoView 够不着）', () => {
  assert.match(drawer, /if \(overLimit\) \{/, 'goHit 与命中计数都必须有 overLimit 先行分支');
  assert.match(drawer, /setScrollRequest\(\{ line: hitLineNumbers\[next\], seq:/, '跳转必须发带行号的 scrollRequest（seq 自增让同行连按也触发）');
  assert.match(drawer, /setHitTotal\(hitLineNumbers\.length\)/, '窗口化模式命中总数必须来自行号索引（DOM mark 只有窗口内的，计数会漏）');
});

test('软换行在超大配置下停用（行高不均会让占位与跳转失真）', () => {
  assert.match(drawer, /wrapLines && !overLimit \? ' is-wrapped' : ''/, 'is-wrapped 类必须对超限配置停用');
});

test('超限说明行从「分色失效」改为「窗口化 + 跳转」的诚实口径', () => {
  assert.doesNotMatch(drawer, /键\/值分色与行内检索不再生效/, '旧的「回退纯文本」话术必须删除——分色与检索现在都活着');
  assert.match(drawer, /已启用窗口化渲染/, '说明行必须告知窗口化口径');
});
