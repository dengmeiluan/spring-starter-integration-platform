import test from 'node:test';
import assert from 'node:assert/strict';

// 第六十轮（2026-09-07）：抽屉宽度视口平衡纯函数契约——保留拖宽意图与
// 主表最小可见宽的平衡；极窄视口交给渲染层 min(…,100vw) 兜底。
import { balanceWidthToViewport, VIEWPORT_MAIN_PANE_MIN } from '../src/hooks/drawerWidthBalance.ts';

test('balance clamps over-wide memory to viewport minus main pane reserve', () => {
  assert.equal(VIEWPORT_MAIN_PANE_MIN, 360);
  // 1600 视口：1600 记忆钳到 1240（主表保留 360 可见）
  assert.equal(balanceWidthToViewport(1600, 1600), 1240);
  // 1440 视口：1600 记忆钳到 1080
  assert.equal(balanceWidthToViewport(1600, 1440), 1080);
  // 未超限的宽度原样返回
  assert.equal(balanceWidthToViewport(1080, 1600), 1080);
});

test('balance degrades honestly on tiny viewports (CSS bottom line takes over)', () => {
  // 极窄视口（780 以下）：钳制无意义，原样返回交由渲染层 min(…,100vw) 兜底
  assert.equal(balanceWidthToViewport(1600, 700), 1600);
  assert.equal(balanceWidthToViewport(500, 300), 500);
});

test('balance tolerates non-finite inputs without throwing', () => {
  assert.equal(balanceWidthToViewport(Number.NaN, 1600), Number.NaN);
  assert.equal(balanceWidthToViewport(100, 0), 100);
});
