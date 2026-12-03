import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 配置中心无限滚动契约（2026-11-20 W21，用户令）：「显示更多」按钮保留 +
 * 列表尾 IntersectionObserver 哨兵自动 reveal 下批（50）。三钉：
 *
 * ① 哨兵——挂滚动容器（.config-center-list）最底、ref 接观察器、
 *    aria-hidden 不进无障碍树；
 * ② 触发——rootMargin 提前量（隐式根，嵌套滚动容器裁剪自动生效）、
 *    函数式 +50、防抖合并（上膛位：一次命中只放行一批，新批落地才重新上膛）、
 *    每批重建 observer（IO 对稳定居间不重复派发，不重建会假死）、
 *    无 IntersectionObserver 环境回退按钮唯一出口；
 * ③ 到底——hiddenCount=0 哨兵随条件渲染卸载，effect 清理 disconnect。
 *
 * 步长 50/按钮保留/视图变化重置由 configCenterGroupCluster.test.ts 的
 * 「reveal 接线」契约钉住，此处不重复。
 */

const page = stripComments(
  fs.readFileSync(new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url), 'utf8'),
);

/* ── ① 哨兵 ─────────────────────────────────────────────────────────── */

test('哨兵：列表尾零高度 div，ref 接观察器，aria-hidden 不进无障碍树', () => {
  assert.match(
    page,
    /<div ref=\{listSentinelRef\} aria-hidden="true" \/>/,
    '缺哨兵元素——必须是无内容零高度 div（纯观察点，不该被屏幕阅读器读到）',
  );
  // 列表尾：哨兵是 section（.config-center-list 滚动容器）的最后一个子元素，
  // 在「显示更多」按钮之后——挂点不在尾则提前量口径失真。
  // 2026-12-01 收编统一引擎：列表容器由 section 变为引擎根（.console-table），
  // 哨兵仍是列表尾最后一个元素——断言改为「哨兵是表格块结束前的最后一段」。
  assert.ok(
    page.indexOf('<div ref={listSentinelRef} aria-hidden="true" />')
      > page.indexOf('revealPlan.hiddenCount > 0 ? <div ref={listSentinelRef}') - 200
      && page.indexOf('<div ref={listSentinelRef} aria-hidden="true" />')
        > page.indexOf("label={`显示更多（还有 ${revealPlan.hiddenCount} 条）`}"),
    '哨兵不在「显示更多」之后——挂点漂移会让「距底一屏」变成别的距离',
  );
});

test('哨兵与「显示更多」按钮共存：自动 reveal 不吞手动出口（键盘/触摸/无 IO 环境）', () => {
  assert.match(
    page,
    /显示更多（还有 \$\{revealPlan\.hiddenCount\} 条）/,
    '「显示更多」按钮被哨兵方案吞掉——按钮是键盘/触摸/无 IntersectionObserver 环境的唯一出口',
  );
});

/* ── ② 触发 ─────────────────────────────────────────────────────────── */

test('触发：IntersectionObserver 带提前量（rootMargin），命中即函数式 +50', () => {
  assert.match(
    page,
    /new IntersectionObserver\(/,
    '缺 IntersectionObserver——自动 reveal 的观察器没了',
  );
  assert.match(
    page,
    /rootMargin: '600px 0px'/,
    '哨兵必须带提前量（距底约一屏开始补批）；改回 0 会退化成「刹停才补」',
  );
  // 函数式增量：与按钮同一条 setListReveal 链，批大小同 LIST_REVEAL_STEP。
  assert.match(
    page,
    /setListReveal\(\(current\) => current \+ LIST_REVEAL_STEP\)/,
    '自动 reveal 没有走函数式 +LIST_REVEAL_STEP（步长与按钮不一致会跳批）',
  );
});

test('防抖合并：上膛位一次命中只放行一批，新批落地才重新上膛', () => {
  // 产线抖动背景：滚动中 intersection 可能快速进出（enter/leave 抖动），
  // 不设闸会一次抖动连放多批。上膛位 = reveal 后置 false，effect 重跑置 true。
  assert.match(
    page,
    /if \(entries\.some\(\(entry\) => entry\.isIntersecting\) && listSentinelArmedRef\.current\) \{/,
    '触发条件必须是「正在相交 && 已上膛」——缺上膛位则抖动一次连放多批',
  );
  assert.match(
    page,
    /listSentinelArmedRef\.current = false;/,
    '放行一批后必须退膛（防抖窗口=一个渲染批次）',
  );
  assert.match(
    page,
    /listSentinelArmedRef\.current = true;/,
    '缺重新上膛——一批之后哨兵永久哑火',
  );
});

test('每批重建 observer：effect 依赖行数/余量，IO 对稳定居间不重复派发的假死防御', () => {
  // 补批后哨兵若仍在提前量内，IO 不会再派发回调（intersection 状态没变）；
  // effect 依赖 revealPlan.rows.length 让每批重建 observer，居间态重新评估。
  const effectDeps = /\}, \[revealPlan\.hiddenCount, revealPlan\.rows\.length\]\);/.exec(page);
  assert.ok(effectDeps, '观察器 effect 必须依赖 hiddenCount + rows.length（每批重建，防假死）');
  assert.match(
    page,
    /return \(\) => observer\.disconnect\(\);/,
    'effect 清理必须 disconnect——卸载/重跑后旧观察器常驻是泄漏',
  );
});

test('降级：无 IntersectionObserver 环境不建观察器（按钮仍是唯一出口）', () => {
  assert.match(
    page,
    /typeof IntersectionObserver === 'undefined'/,
    '必须先探测 IntersectionObserver 存在——旧浏览器/jsdom 下直接 new 会抛错整页白屏',
  );
});

/* ── ③ 到底 ─────────────────────────────────────────────────────────── */

test('到底：哨兵与按钮同条件渲染，hiddenCount=0 即卸载（零常驻监听）', () => {
  // 哨兵与按钮共用 revealPlan.hiddenCount > 0 条件——到底后两者一起卸载，
  // effect 因 ref.current 为 null 提前返回，上一批的 observer 已被清理函数 disconnect。
  assert.match(
    page,
    /\{revealPlan\.hiddenCount > 0 \? <div ref=\{listSentinelRef\}/,
    '哨兵必须挂在 revealPlan.hiddenCount > 0 条件下——到底还挂着就是常驻监听',
  );
  assert.match(
    page,
    /if \(!sentinel \|\| revealPlan\.hiddenCount <= 0 \|\| typeof IntersectionObserver === 'undefined'\) \{/,
    'effect 必须对「哨兵未挂/已到底/无 IO」三态提前返回',
  );
});
