import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **语义色必须与自研色板同源**（2026-11-14）。
 *
 * <h3>踩到的坑</h3>
 * antd 令牌此前只下发了 `colorPrimary` / `colorBgContainer` / `colorBgElevated` 三个，
 * **没有下发 `colorSuccess` / `colorWarning` / `colorError` / `colorInfo`**。
 * 于是 `<Tag>` 的成功态用的是 **antd 默认亮绿 `rgb(82, 196, 26)`**（背景 `rgb(246,255,237)`）——
 * 与本仓墨绿体系（`#177a4b`）完全不是一个调子。在一屏克制的墨绿里跳出一块荧光绿，
 * 是最刺眼的「不像一个产品」的来源。
 *
 * 实测方法：遍历 DOM 所有元素，统计 `color === 'rgb(82, 196, 26)'` 的节点数。
 * 修前有，修后 **0 处**。这类问题**截图里能看出来但很难指着说**，
 * 所以用「遍历 DOM 找 antd 默认色」的方式量，比眼睛可靠。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>`buildAntdToken` 必须下发四个语义色，且取自自研色板（不是硬编码）；</li>
 *   <li>消费点必须把这四个透传给 antd；</li>
 *   <li>antd 的默认亮绿 / 亮红不得出现在自研色板里。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const tokens = readFileSync(join(CONSOLE, 'src', 'design', 'tokens.ts'), 'utf8');

test('buildAntdToken 必须下发四个语义色，且取自自研色板', () => {
  // 取自 palette，而不是硬编码——同一组语义名两个体系必须同源
  for (const key of ['colorSuccess', 'colorWarning', 'colorError', 'colorInfo']) {
    assert.match(
      tokens,
      new RegExp(`${key}:\\s*palette\\.`),
      `${key} 没有从自研色板取值——antd 会退回默认亮绿/亮红，与墨绿体系割裂`,
    );
  }
});

test('消费点把这四个语义色透传给 antd', () => {
  const block = /export const INFRA_ANTD_TOKEN_TOKEN[\s\S]*?\};/.exec(tokens);
  assert.ok(block, '找不到 INFRA_ANTD_TOKEN_TOKEN 定义');
  for (const key of ['colorSuccess', 'colorWarning', 'colorError', 'colorInfo']) {
    assert.match(
      block[0],
      new RegExp(`${key}:`),
      `INFRA_ANTD_TOKEN_TOKEN 没有透传 ${key}——写了令牌但消费点没给，等于没做`,
    );
  }
});

test('自研色板不得使用 antd 的默认亮绿 / 亮红', () => {
  // antd 默认：success rgb(82,196,26) = #52c41a；error rgb(255,77,79) = #ff4d4f
  for (const forbidden of ['#52c41a', '#ff4d4f', '#1890ff']) {
    assert.ok(
      !tokens.toLowerCase().includes(forbidden),
      `自研色板里出现了 antd 默认色 ${forbidden}——那会让两套体系混在一起`,
    );
  }
});

test('语义色在亮暗两套色板里都有定义（否则暗色下会退回默认）', () => {
  // LIGHT_COLORS 与 DARK_COLORS 都要有 success/warning/error/info
  for (const name of ['success', 'warning', 'error', 'info']) {
    const occurrences = [...tokens.matchAll(new RegExp(`'${name}':`, 'g'))].length;
    assert.ok(
      occurrences >= 2,
      `语义色 ${name} 在色板里只出现 ${occurrences} 次（亮暗各需一次，否则暗色下退回 antd 默认）`,
    );
  }
});
