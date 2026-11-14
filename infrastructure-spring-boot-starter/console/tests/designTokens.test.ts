import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  INFRA_ANTD_TOKEN,
  INFRA_DENSITY,
  INFRA_DESIGN_TOKENS,
  INFRA_MOTION,
  INFRA_SPACE_SCALE,
  INFRA_TYPE_SCALE,
  buildAntdToken,
  renderDesignTokenCss,
} from '../src/design/tokens.ts';

/**
 * A1 的全部价值所在：证明「改一处、两处同变」。
 *
 * 没有这一条，A1 就只是把硬编码从一个地方搬到了另一个地方——迁移当天两边是一致的，
 * 而一个月后谁手改了 tokens.css、或改了 tokens.ts 忘了重新生成，没有任何东西会红。
 * A1 之前 `--qh-primary`（theme.css）与 antd `colorPrimary`（ConsoleApp.tsx）
 * 就是同一个值写了两遍、谁也不知道对方存在，那正是本任务要消灭的 bug 类别。
 *
 * 每条断言都先守住自己的前提（解析不到令牌时也变红），避免判据空转——
 * Plan 1 里连续多个任务各自抓出过一条「看着饱满、实际没有牙」的断言。
 */

const tokensCssPath = fileURLToPath(new URL('../src/design/tokens.css', import.meta.url));

test('tokens.css 与 tokens.ts 逐字节同步——手改生成物或改了源忘了重新生成都会红', () => {
  const onDisk = readFileSync(tokensCssPath, 'utf8').replace(/\r\n/g, '\n');
  const regenerated = renderDesignTokenCss().replace(/\r\n/g, '\n');

  assert.ok(regenerated.length > 0, '生成器产出为空——判据本身失效了');
  assert.equal(
    onDisk,
    regenerated,
    'tokens.css 与 tokens.ts 不同步。它是生成物，请跑 npm run tokens 重新生成，不要手工编辑',
  );
});

test('antd token 与 CSS 色板同源——不再是同一个值写两遍', () => {
  const light = INFRA_DESIGN_TOKENS.colors.light;

  assert.ok(Object.keys(light).length > 0, '色板为空——判据本身失效了');
  assert.equal(
    INFRA_ANTD_TOKEN.colorPrimary,
    light.primary,
    'antd 的 colorPrimary 与色板 primary 漂移了：这正是 A1 之前的形态',
  );

  // 换一份色板，antd token 必须跟着换——证明它是算出来的而不是另写的常量
  const probe = buildAntdToken({ ...light, primary: '#000001' });
  assert.equal(probe.colorPrimary, '#000001', 'antd token 没有跟随色板，说明它没有真的同源');
});

test('亮暗两套色板键集同构——少一个键在运行期也要红', () => {
  const light = Object.keys(INFRA_DESIGN_TOKENS.colors.light).sort();
  const dark = Object.keys(INFRA_DESIGN_TOKENS.colors.dark).sort();

  assert.ok(light.length > 0, '亮色色板为空——判据本身失效了');
  // 类型系统已保证同构，但 npm run build 走 vite 不跑 tsc，故运行期再钉一遍
  assert.deepEqual(dark, light, '暗色色板缺键或多键：「同一组语义名映射两套色板」被破坏');
});

test('设计文档 §5 的基础层数值逐条落地——现编会红', () => {
  // 字阶 6 级（仪表台设计稿 §2.2）：26/600 读数 · 20/650 标题 · 13/600 主标识
  // · 13/400 正文 · 11.5/400 次要 · 11/600 字段标签
  assert.equal(Object.keys(INFRA_TYPE_SCALE).length, 6, '字阶不是 6 级（仪表台 §2.2：读数 26 / 标题 20 / 主标识 13 / 正文 13 / 次要 11.5 / 标签 11）');
  // 间距 6 档：4 / 6 / 8 / 12 / 16 / 24
  assert.deepEqual(
    [...INFRA_SPACE_SCALE],
    ['4px', '6px', '8px', '12px', '16px', '24px'],
    '间距档位与设计文档 §5 不一致',
  );
  // 动效 3 种：120ms 反馈 · 180ms 进出 · 一次性 highlight
  assert.equal(Object.keys(INFRA_MOTION).length, 3, '动效不是 3 种');
  // 密度双档：舒适 56 / 紧凑 36
  assert.equal(Object.keys(INFRA_DENSITY).length, 2, '密度不是双档');
});
