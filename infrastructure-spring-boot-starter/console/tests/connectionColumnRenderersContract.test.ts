import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 健康即沉默契约守卫。
 *
 * 链路两环（2026-11-16 补建——本文件曾长期缺失，guardsBite 的对应用例一直在空转：
 * 改写目标不存在时子进程报错退出被误判为「守卫失败」，破坏永远「成功」。guardsBite
 * 已加守卫文件存在性断言堵住该空洞，本文件把真正该守的契约补上）：
 *
 * 1. 判定单源：connectionHealthRowPresentation 里 HEALTHY（或无异常码）行 silent=true——
 *    健康判定只此一处，别处不得另立；
 * 2. 渲染沉默：健康列 render 拿到 silent 行**先于任何 JSX** 直接 return null——
 *    主行零状态元素，谁给健康行加 Tag/文字谁就破坏「色带只携带异常信息」；
 * 3. 双锁反形态：silent 分支不得 return JSX（return null 是契约本体，不是可占位的细节）。
 */
const view = readFileSync(
  new URL('../src/features/connections/connectionsView.ts', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

const renderers = readFileSync(
  new URL('../src/features/connections/connectionColumnRenderers.tsx', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('健康判定单源：HEALTHY（或无异常码）行 silent=true', () => {
  assert.match(
    view,
    /const healthy = record\.healthState\s*\n\s*\? record\.healthState === 'HEALTHY'\s*\n\s*: !record\.reasonCode;\s*\n\s*if \(healthy\) \{\s*\n\s*return \{ silent: true, tone: 'warning', text: '', action: null \};/,
    'connectionHealthRowPresentation 的 silent 判定变形——健康行的「沉默」语义失守',
  );
});

test('渲染沉默：silent 行在任何 JSX 之前 return null', () => {
  const render = /render: \(_: string \| null, record\) => \{[\s\S]*?\n      \},\n    \},\n    credential: \{/.exec(renderers);
  assert.ok(render, '健康列 render 函数锚点失效（列定义结构变了），需同步本守卫');
  assert.match(
    render[0],
    /const row = connectionHealthRowPresentation\(record\);(?:\s*\n|[ \t]*\/\/[^\n]*\n)*[ \t]*if \(row\.silent\) return null;/,
    'silent 早退必须紧跟 presentation 取值（中间只许注释）——插代码就可能把 null 变成别的东西',
  );
});

test('双锁：silent 分支不得渲染 JSX（null 是契约本体）', () => {
  assert.doesNotMatch(
    renderers,
    /if \(row\.silent\) return </,
    'silent 分支渲染了 JSX——健康行出现了状态元素，「健康即沉默」被破坏',
  );
  // 整个渲染链只此一处 silent 早退（多处 = 又分叉了）
  assert.equal(
    (renderers.match(/if \(row\.silent\) return null;/g) || []).length,
    1,
    'silent 早退必须只有一处',
  );
});
