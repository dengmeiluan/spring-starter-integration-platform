import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 列渲染器的**界面契约**守卫（2026-11-13 自 4k 行页面下沉时随实现搬走的）。
 *
 * 这三条不是样式偏好，每一条都对应一次用户实测事故，搬走时必须原样保住：
 *
 * 1. **健康即沉默**：HEALTHY 行渲染 `null`。主行一旦给健康行加状态元素，
 *    「一眼看出哪条要人管」就失效了——满屏绿色徽标等于没有信号。
 * 2. **行内动作阻断冒泡**：行点击开抽屉；复制/验证钮不 `stopPropagation` 会
 *    「点一下就跳到抽屉」（用户实测原话）。
 * 3. **不可用要说明原因**：客户端配置复制不可用时，Tooltip 必须挂在 guard `<span>` 上
 *    （disabled 按钮不派发鼠标事件），且 hint 必须可聚焦——键盘用户也要能看到原因。
 */
const raw = readFileSync(
  new URL('../src/features/connections/connectionColumnRenderers.tsx', import.meta.url),
  'utf8',
);
const source = raw.replace(/\r\n/g, '\n');

test('健康即沉默：silent 行直接返回 null，不渲染任何状态元素', () => {
  assert.match(source, /if \(row\.silent\) return null;/);
  // 顺序约束：silent 判定必须在 quiet 判定之前——反了就先渲染出弱化徽标了
  const silentAt = source.indexOf('if (row.silent) return null;');
  const quietAt = source.indexOf('if (row.quiet)');
  assert.ok(silentAt >= 0 && quietAt > silentAt, 'silent 判断必须在 quiet 之前');
});

test('行内动作必须阻断冒泡（否则点一下就跳抽屉）', () => {
  const handlers = [...source.matchAll(/onClick=\{\(event\) => \{([\s\S]{0,200}?)\}\}/g)];
  assert.ok(handlers.length >= 3, `行内点击处理器只有 ${handlers.length} 处，可能被改写成无冒泡阻断`);
  for (const handler of handlers) {
    assert.match(handler[1], /event\.stopPropagation\(\)/, '存在未阻断冒泡的行内动作');
  }
});

test('复制不可用时的原因必须可到达：guard span + 可聚焦 hint', () => {
  assert.match(source, /className="connection-quick-action-guard"/);
  assert.match(source, /tabIndex=\{copyDisabled \? 0 : -1\}/);
  assert.match(source, /className="connection-quick-action-hint"/);
  assert.match(source, /tabIndex=\{0\}/);
  // 不可用原因来自记录的 reasonCode，不是一句泛泛的「不可用」
  assert.match(source, /connectionClientConfigBlockedReason\(record\)/);
});

test('写死的文案不许出现未包装的 error.message（错误一律走统一口径）', () => {
  assert.doesNotMatch(source, /error\.message/);
});

test('模块不持有状态：不得出现 useState / useEffect（它只负责「怎么画一格」）', () => {
  assert.doesNotMatch(source, /\buseState\(/);
  assert.doesNotMatch(source, /\buseEffect\(/);
  assert.doesNotMatch(source, /\bfetch\(/);
});
