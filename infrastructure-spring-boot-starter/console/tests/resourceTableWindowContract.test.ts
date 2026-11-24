import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 资源表首窗不得为 0（2026-11-24 实测缺陷的行为锁）。
 *
 * <p><b>缺陷形态</b>：窗口化渲染的初始状态是 `{ start: 0, count: 0 }`，等「滚动/尺寸」
 * 同步 effect 回填。但那个 effect 依赖 `records.length` 只触发一次 rAF；一旦那次 rAF
 * 被清理（`measuredRowHeight` 变化会先 cleanup）或 scroller 在那一刻查不到，窗口就
 * **永久停在 0 行**——页面表现为「页脚 1-15/15 条，表体却是空态」，而且**滚一下也不会
 * 恢复**（没有行就没有滚动事件再来触发同步）。实测复现与修复：首窗给保守上限后
 * 同一次采样从 0 行变 15 行。
 *
 * <p>所以这里钉死两件事：① 初始窗口 count 必须 > 0；② 同步 effect 仍在（且仍以
 * records.length 为触发条件）——删掉它同样会让窗口失去收敛能力。
 */
const page = stripComments(
  readFileSync(new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url), 'utf8'),
);

test('窗口化初始渲染窗口必须非空（空窗会死锁成空表）', () => {
  const match = page.match(
    /useState<WindowedRenderView>\(\s*\{\s*start:\s*0,\s*count:\s*(\d+)\s*\}\s*\)/,
  );
  assert.ok(match, '找不到 renderWindow 的初始状态声明（可能被改写了形状）');
  const count = Number(match[1]);
  assert.ok(count > 0,
    `首窗 count=${count}——为 0 时一旦同步 effect 未生效，表格会永久空白（页脚仍显示总数）`);
  assert.ok(count >= 20, `首窗 count=${count} 偏小，首屏可能露白；建议 ≥20`);
});

test('窗口同步 effect 仍在，且由 records.length 驱动', () => {
  // 没有这条 effect，窗口永远不会从首窗收敛到真实滚动位置
  const at = page.indexOf('setRenderWindow((prev) => {');
  assert.ok(at > 0, '找不到 setRenderWindow 的同步回调');
  // 前后两段分别断言：容器查找在回调之前，依赖数组在回调之后（间隔 >600 字符），
  // 用单一取样窗口会漏掉其中一段（首版就这么误红过一次）。
  const before = page.slice(Math.max(0, at - 1600), at);
  assert.match(before, /querySelector<HTMLElement>\('\.infra-resource-table \.ant-table-body'\)/,
    '同步 effect 不再查 .infra-resource-table .ant-table-body（滚动容器改了就失效）');
  assert.ok(page.indexOf('}, [records.length, measuredRowHeight]);', at) > 0,
    '同步 effect 的依赖必须含 records.length（数据到达时收敛）');
});
